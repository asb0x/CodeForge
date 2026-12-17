package io.codeforge.android.core.runtime

import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.CodeLanguage
import io.codeforge.android.core.storage.ProjectFileRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tier 1 local execution engine. Executes only binaries shipped in the APK's native library
 * directory (`lib<name>_exec.so`), stages SAF projects to a temp working directory, enforces a
 * 5 MB output cap, and supports configurable timeout + forced termination.
 */
@Singleton
class NativeExecRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtimeManager: DynamicRuntimeManager,
    private val fileRepository: ProjectFileRepository,
    private val dispatchers: CodeForgeDispatchers,
) : CodeRunner {

    override val id: String = "tier1_native"

    override fun supports(language: CodeLanguage): Boolean = RuntimeKind.forLanguage(language) != null

    override fun isAvailable(): Boolean = true

    override fun run(request: RunRequest): Flow<RunEvent> = channelFlow {
        val kind = RuntimeKind.forLanguage(request.language)
        if (kind == null) {
            send(RunEvent.Failure("Unsupported language for native execution: ${request.language.displayName}"))
            return@channelFlow
        }
        val executable = runtimeManager.resolveExecutable(kind)
        if (executable == null) {
            send(
                RunEvent.Failure(
                    "${kind.displayName} runtime (${kind.binaryName}) is not installed in nativeLibraryDir. " +
                        "Install the runtime module or switch to Termux in Settings.",
                ),
            )
            return@channelFlow
        }

        val stagingDir = File(context.cacheDir, "run_staging/${System.currentTimeMillis()}").apply { mkdirs() }
        val tmpDir = File(context.cacheDir, "tmp").apply { mkdirs() }

        val targetFile: File
        val root = request.projectRoot
        if (root != null) {
            if (root.isSafTree) {
                send(RunEvent.Info("Staging SAF project to temporary working directory..."))
            }
            val stageRes = fileRepository.stageProjectToDirectory(root, stagingDir)
            if (stageRes is AppResult.Error) {
                send(RunEvent.Failure("Failed to stage project: ${stageRes.message}", stageRes.cause))
                return@channelFlow
            }
            targetFile = File(stagingDir, request.relativePath.ifBlank { request.fileName })
        } else {
            val content = (fileRepository.readTextFile(request.fileUriString) as? AppResult.Success)?.value.orEmpty()
            targetFile = File(stagingDir, request.fileName).apply {
                parentFile?.mkdirs()
                writeText(content, Charsets.UTF_8)
            }
        }

        if (!targetFile.exists()) {
            send(RunEvent.Failure("Target file not found in staged workspace: ${targetFile.name}"))
            return@channelFlow
        }

        val tccEnv = if (kind == RuntimeKind.C) ensureTccSupportExtracted() else null
        val args = buildCommandArgs(
            executablePath = executable.absolutePath,
            kind = kind,
            targetFile = targetFile,
            tccIncludeDir = tccEnv?.first,
            tccLibDir = tccEnv?.second,
        )
        val processBuilder = ProcessBuilder(args).apply {
            directory(stagingDir)
            redirectErrorStream(false)
            environment().apply {
                clear()
                put("HOME", stagingDir.absolutePath)
                put("TMPDIR", tmpDir.absolutePath)
                put("PATH", "")
                put("TERM", "xterm-256color")
            }
        }

        val startedAt = System.nanoTime()
        val process = runCatching { processBuilder.start() }.getOrElse { err ->
            send(RunEvent.Failure("Failed to launch ${kind.displayName}: ${err.message}", err))
            return@channelFlow
        }

        val totalBytes = java.util.concurrent.atomic.AtomicLong(0L)
        val truncated = java.util.concurrent.atomic.AtomicBoolean(false)
        val maxOutputBytes = MAX_OUTPUT_BYTES

        val events = Channel<RunEvent>(capacity = 64)
        val forwarder = launch {
            for (ev in events) {
                send(ev)
            }
        }

        val stdinJob = launch(dispatchers.io) {
            val stdin = process.outputStream.bufferedWriter()
            val incoming = request.stdinChannel
            if (incoming == null) {
                runCatching { stdin.close() }
            } else {
                runCatching {
                    for (line in incoming) {
                        if (!process.isAlive) break
                        stdin.write(line)
                        stdin.newLine()
                        stdin.flush()
                    }
                }
            }
        }

        coroutineScope {
            val stdoutJob = async(dispatchers.io) {
                pumpStream(process.inputStream, isErr = false, totalBytes, truncated, maxOutputBytes, events)
            }
            val stderrJob = async(dispatchers.io) {
                pumpStream(process.errorStream, isErr = true, totalBytes, truncated, maxOutputBytes, events)
            }

            val timeoutMs = request.timeoutSeconds.coerceIn(5, 300) * 1000L
            val completedExit = withTimeoutOrNull(timeoutMs) {
                while (isActive && process.isAlive) {
                    delay(40)
                }
                process.exitValue()
            }

            if (completedExit == null) {
                terminateProcessGracefully(process)
                events.trySend(
                    RunEvent.Stderr("\n[CodeForge] Process timed out after ${request.timeoutSeconds}s and was terminated.\n".toByteArray()),
                )
            }

            stdoutJob.await()
            stderrJob.await()
            stdinJob.cancel()
            events.close()
            forwarder.join()

            val elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
            val exitCode = completedExit ?: -1
            send(RunEvent.Exit(code = exitCode, durationMs = elapsedMs, stagedDir = stagingDir))
        }
    }.flowOn(dispatchers.io)

    private suspend fun pumpStream(
        stream: InputStream,
        isErr: Boolean,
        totalBytes: java.util.concurrent.atomic.AtomicLong,
        truncated: java.util.concurrent.atomic.AtomicBoolean,
        maxBytes: Long,
        events: Channel<RunEvent>,
    ) {
        val buf = ByteArray(4096)
        runCatching {
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                val prev = totalBytes.getAndAdd(read.toLong())
                if (prev >= maxBytes) {
                    if (truncated.compareAndSet(false, true)) {
                        events.send(
                            RunEvent.Stderr("\n[CodeForge] Output exceeded 5 MB limit and was truncated.\n".toByteArray()),
                        )
                    }
                    continue
                }
                val sliceLen = minOf(read.toLong(), maxBytes - prev).toInt()
                val copy = buf.copyOf(sliceLen)
                events.send(if (isErr) RunEvent.Stderr(copy) else RunEvent.Stdout(copy))
            }
        }
    }

    private fun ensureTccSupportExtracted(): Pair<File, File> {
        val incDir = File(context.filesDir, "tcc_include_v2").apply { mkdirs() }
        val incSentinel = File(incDir, "stdatomic.h")
        if (!incSentinel.exists()) {
            for (name in context.assets.list("tcc_include").orEmpty()) {
                context.assets.open("tcc_include/$name").use { input ->
                    File(incDir, name).outputStream().use { out -> input.copyTo(out) }
                }
            }
        }

        val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" } ?: "arm64-v8a"
        val libDir = File(context.filesDir, "tcc_lib_v2/$abi").apply { mkdirs() }
        val libSentinel = File(libDir, "libc.so")
        if (!libSentinel.exists()) {
            for (name in context.assets.list("tcc_lib/$abi").orEmpty()) {
                context.assets.open("tcc_lib/$abi/$name").use { input ->
                    File(libDir, name).outputStream().use { out -> input.copyTo(out) }
                }
            }
        }
        return incDir to libDir
    }

    companion object {
        const val MAX_OUTPUT_BYTES = 5L * 1024L * 1024L

        fun buildCommandArgs(
            executablePath: String,
            kind: RuntimeKind,
            targetFile: File,
            tccIncludeDir: File? = null,
            tccLibDir: File? = null,
        ): List<String> = when (kind) {
            RuntimeKind.C -> buildList {
                add(executablePath)
                if (tccIncludeDir != null) {
                    add("-nostdinc")
                    add("-I${tccIncludeDir.absolutePath}")
                }
                if (tccLibDir != null) {
                    add("-B${tccLibDir.absolutePath}")
                    add("-L${tccLibDir.absolutePath}")
                }
                add("-run")
                add(targetFile.absolutePath)
            }
            RuntimeKind.PYTHON,
            RuntimeKind.JAVASCRIPT,
            RuntimeKind.LUA,
            -> listOf(executablePath, targetFile.absolutePath)
        }

        suspend fun terminateProcessGracefully(process: Process) {
            process.destroy()
            val deadline = System.currentTimeMillis() + 2_000L
            while (process.isAlive && System.currentTimeMillis() < deadline) {
                delay(50)
            }
            if (process.isAlive) {
                process.destroyForcibly()
            }
        }

        fun detectStagedChanges(originalSnapshot: Map<String, String>, stagedDir: File): List<StagedFileChange> {
            val out = mutableListOf<StagedFileChange>()
            stagedDir.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(stagedDir).path.replace(File.separatorChar, '/')
                val hash = sha256(f.readBytes())
                val prev = originalSnapshot[rel]
                if (prev == null || prev != hash) {
                    out += StagedFileChange(relativePath = rel, stagedFile = f, isNew = prev == null)
                }
            }
            return out
        }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
