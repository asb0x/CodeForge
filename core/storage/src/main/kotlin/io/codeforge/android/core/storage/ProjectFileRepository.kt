package io.codeforge.android.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.LruCache
import androidx.core.net.toFile
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified project file repository over SAF [DocumentFile] trees and app-private local projects.
 * Directory listings are backed by an in-memory [LruCache] invalidated explicitly on mutations.
 */
@Singleton
class ProjectFileRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val directoryCache = LruCache<String, List<ProjectNode>>(256)

    fun invalidateCache(parentUriString: String? = null) {
        if (parentUriString == null) {
            directoryCache.evictAll()
        } else {
            directoryCache.remove(parentUriString)
        }
    }

    suspend fun openSafTree(treeUri: Uri): AppResult<ProjectRoot> = withContext(dispatchers.io) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val doc = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("Unable to resolve SAF tree URI: $treeUri")
            invalidateCache()
            ProjectRoot(
                rootUriString = treeUri.toString(),
                name = doc.name ?: "Project",
                isSafTree = true,
                localPath = null,
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(it.message ?: "Failed to open folder", it) },
        )
    }

    suspend fun createSampleProject(name: String = "hello-codeforge"): AppResult<ProjectRoot> =
        withContext(dispatchers.io) {
            runCatching {
                val rootDir = File(context.filesDir, "projects/$name").apply { mkdirs() }
                val srcDir = File(rootDir, "src").apply { mkdirs() }
                writeIfMissing(
                    File(srcDir, "main.py"),
                    """
                    # CodeForge Sample — Python
                    def greet(target: str) -> str:
                        return f"Hello from {target}!"

                    if __name__ == "__main__":
                        for idx in range(3):
                            print(f"[{idx}] {greet('CodeForge')}")
                    """.trimIndent() + "\n",
                )
                writeIfMissing(
                    File(srcDir, "hello.c"),
                    """
                    #include <stdio.h>

                    int main(void) {
                        printf("Hello from TinyCC in CodeForge!\n");
                        return 0;
                    }
                    """.trimIndent() + "\n",
                )
                writeIfMissing(
                    File(srcDir, "app.js"),
                    """
                    const items = ["QuickJS", "CodeForge", "Offline IDE"];
                    console.log(items.join(" -> "));
                    """.trimIndent() + "\n",
                )
                writeIfMissing(
                    File(srcDir, "init.lua"),
                    """
                    local function fib(n)
                      if n < 2 then return n end
                      return fib(n - 1) + fib(n - 2)
                    end
                    print("fib(10) =", fib(10))
                    """.trimIndent() + "\n",
                )
                writeIfMissing(
                    File(rootDir, "index.html"),
                    """
                    <!DOCTYPE html>
                    <html lang="en">
                    <head>
                      <meta charset="UTF-8" />
                      <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                      <title>CodeForge Preview</title>
                      <style>
                        body { font-family: sans-serif; background: #1E1E2E; color: #CDD6F4; padding: 24px; }
                        h1 { color: #89B4FA; }
                      </style>
                    </head>
                    <body>
                      <h1>CodeForge Web Preview</h1>
                      <p>Edit index.html and save to see live reload.</p>
                    </body>
                    </html>
                    """.trimIndent() + "\n",
                )
                invalidateCache()
                ProjectRoot(
                    rootUriString = Uri.fromFile(rootDir).toString(),
                    name = rootDir.name,
                    isSafTree = false,
                    localPath = rootDir.absolutePath,
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(it.message ?: "Failed to create sample project", it) },
            )
        }

    suspend fun resolveExistingProject(uriString: String): AppResult<ProjectRoot> =
        withContext(dispatchers.io) {
            runCatching {
                val uri = Uri.parse(uriString)
                if (uri.scheme == "file") {
                    val file = uri.toFile()
                    check(file.exists() && file.isDirectory) { "Project directory missing" }
                    ProjectRoot(
                        rootUriString = uriString,
                        name = file.name,
                        isSafTree = false,
                        localPath = file.absolutePath,
                    )
                } else {
                    val doc = DocumentFile.fromTreeUri(context, uri)
                    check(doc != null && doc.exists() && doc.isDirectory) { "SAF directory unavailable" }
                    ProjectRoot(
                        rootUriString = uriString,
                        name = doc.name ?: "Project",
                        isSafTree = true,
                        localPath = null,
                    )
                }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(it.message ?: "Unable to resolve project", it) },
            )
        }

    suspend fun listChildren(
        parentUriString: String,
        parentRelativePath: String = "",
        forceRefresh: Boolean = false,
    ): AppResult<List<ProjectNode>> = withContext(dispatchers.io) {
        if (!forceRefresh) {
            directoryCache.get(parentUriString)?.let { return@withContext AppResult.Success(it) }
        }
        runCatching {
            val uri = Uri.parse(parentUriString)
            val nodes = if (uri.scheme == "file") {
                val dir = uri.toFile()
                dir.listFiles().orEmpty()
                    .filter { !it.name.startsWith(".git") || it.isDirectory }
                    .map { child ->
                        val rel = joinRel(parentRelativePath, child.name)
                        ProjectNode(
                            uriString = Uri.fromFile(child).toString(),
                            name = child.name,
                            relativePath = rel,
                            isDirectory = child.isDirectory,
                            sizeBytes = if (child.isFile) child.length() else 0L,
                            lastModifiedMillis = child.lastModified(),
                            parentUriString = parentUriString,
                        )
                    }
            } else {
                val doc = resolveDocument(uri) ?: error("Invalid SAF directory: $parentUriString")
                doc.listFiles().mapNotNull { child ->
                    val name = child.name ?: return@mapNotNull null
                    val rel = joinRel(parentRelativePath, name)
                    ProjectNode(
                        uriString = child.uri.toString(),
                        name = name,
                        relativePath = rel,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isFile) child.length() else 0L,
                        lastModifiedMillis = child.lastModified(),
                        parentUriString = parentUriString,
                    )
                }
            }.sortedWith(compareBy<ProjectNode> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

            directoryCache.put(parentUriString, nodes)
            nodes
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(it.message ?: "Failed to list directory", it) },
        )
    }

    suspend fun readTextFile(fileUriString: String, maxBytes: Int = 8 * 1024 * 1024): AppResult<String> =
        withContext(dispatchers.io) {
            runCatching {
                val uri = Uri.parse(fileUriString)
                if (uri.scheme == "file") {
                    val f = uri.toFile()
                    check(f.length() <= maxBytes) { "File exceeds ${maxBytes / (1024 * 1024)} MB limit" }
                    f.readText(Charsets.UTF_8)
                } else {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = readBoundedBytes(stream, maxBytes)
                        bytes.toString(Charsets.UTF_8)
                    } ?: error("Cannot open input stream for $fileUriString")
                }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(it.message ?: "Failed to read file", it) },
            )
        }

    suspend fun readBytes(fileUriString: String): AppResult<ByteArray> = withContext(dispatchers.io) {
        runCatching {
            val uri = Uri.parse(fileUriString)
            if (uri.scheme == "file") {
                uri.toFile().readBytes()
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Cannot open stream for $fileUriString")
            }
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(it.message ?: "Failed to read bytes", it) },
        )
    }

    suspend fun writeTextFile(fileUriString: String, content: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatching {
                val uri = Uri.parse(fileUriString)
                if (uri.scheme == "file") {
                    uri.toFile().writeText(content, Charsets.UTF_8)
                } else {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                        stream.write(content.toByteArray(Charsets.UTF_8))
                        stream.flush()
                    } ?: error("Cannot open output stream for $fileUriString")
                }
                Unit
            }.fold(
                onSuccess = { AppResult.Success(Unit) },
                onFailure = { AppResult.Error(it.message ?: "Failed to save file", it) },
            )
        }

    suspend fun createFile(
        parentUriString: String,
        parentRelativePath: String,
        name: String,
    ): AppResult<ProjectNode> = withContext(dispatchers.io) {
        runCatching {
            val clean = name.trim()
            require(clean.isNotEmpty() && '/' !in clean) { "Invalid file name" }
            val uri = Uri.parse(parentUriString)
            val created = if (uri.scheme == "file") {
                val target = File(uri.toFile(), clean)
                check(!target.exists()) { "$clean already exists" }
                check(target.createNewFile()) { "Failed to create $clean" }
                ProjectNode(
                    uriString = Uri.fromFile(target).toString(),
                    name = clean,
                    relativePath = joinRel(parentRelativePath, clean),
                    isDirectory = false,
                    sizeBytes = 0L,
                    lastModifiedMillis = target.lastModified(),
                    parentUriString = parentUriString,
                )
            } else {
                val parentDoc = resolveDocument(uri) ?: error("Parent folder unavailable")
                check(parentDoc.findFile(clean) == null) { "$clean already exists" }
                val child = parentDoc.createFile("application/octet-stream", clean)
                    ?: error("SAF createFile failed")
                ProjectNode(
                    uriString = child.uri.toString(),
                    name = child.name ?: clean,
                    relativePath = joinRel(parentRelativePath, child.name ?: clean),
                    isDirectory = false,
                    sizeBytes = 0L,
                    lastModifiedMillis = child.lastModified(),
                    parentUriString = parentUriString,
                )
            }
            invalidateCache(parentUriString)
            created
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(it.message ?: "Create file failed", it) },
        )
    }

    suspend fun createDirectory(
        parentUriString: String,
        parentRelativePath: String,
        name: String,
    ): AppResult<ProjectNode> = withContext(dispatchers.io) {
        runCatching {
            val clean = name.trim()
            require(clean.isNotEmpty() && '/' !in clean) { "Invalid folder name" }
            val uri = Uri.parse(parentUriString)
            val created = if (uri.scheme == "file") {
                val target = File(uri.toFile(), clean)
                check(!target.exists()) { "$clean already exists" }
                check(target.mkdirs()) { "Failed to create folder $clean" }
                ProjectNode(
                    uriString = Uri.fromFile(target).toString(),
                    name = clean,
                    relativePath = joinRel(parentRelativePath, clean),
                    isDirectory = true,
                    sizeBytes = 0L,
                    lastModifiedMillis = target.lastModified(),
                    parentUriString = parentUriString,
                )
            } else {
                val parentDoc = resolveDocument(uri) ?: error("Parent folder unavailable")
                check(parentDoc.findFile(clean) == null) { "$clean already exists" }
                val child = parentDoc.createDirectory(clean) ?: error("SAF createDirectory failed")
                ProjectNode(
                    uriString = child.uri.toString(),
                    name = child.name ?: clean,
                    relativePath = joinRel(parentRelativePath, child.name ?: clean),
                    isDirectory = true,
                    sizeBytes = 0L,
                    lastModifiedMillis = child.lastModified(),
                    parentUriString = parentUriString,
                )
            }
            invalidateCache(parentUriString)
            created
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(it.message ?: "Create folder failed", it) },
        )
    }

    suspend fun renameNode(
        node: ProjectNode,
        newName: String,
    ): AppResult<ProjectNode> = withContext(dispatchers.io) {
        runCatching {
            val clean = newName.trim()
            require(clean.isNotEmpty() && '/' !in clean) { "Invalid name" }
            val uri = Uri.parse(node.uriString)
            val updated = if (uri.scheme == "file") {
                val src = uri.toFile()
                val dst = File(src.parentFile, clean)
                check(!dst.exists()) { "$clean already exists" }
                check(src.renameTo(dst)) { "Rename failed" }
                node.copy(
                    uriString = Uri.fromFile(dst).toString(),
                    name = clean,
                    relativePath = replaceLastSegment(node.relativePath, clean),
                    lastModifiedMillis = dst.lastModified(),
                )
            } else {
                val doc = resolveDocument(uri) ?: error("Document unavailable")
                check(doc.renameTo(clean)) { "SAF renameTo failed" }
                node.copy(
                    uriString = doc.uri.toString(),
                    name = doc.name ?: clean,
                    relativePath = replaceLastSegment(node.relativePath, doc.name ?: clean),
                    lastModifiedMillis = doc.lastModified(),
                )
            }
            invalidateCache(node.parentUriString)
            updated
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(it.message ?: "Rename failed", it) },
        )
    }

    suspend fun deleteNode(node: ProjectNode): AppResult<Unit> = withContext(dispatchers.io) {
        runCatching {
            val uri = Uri.parse(node.uriString)
            if (uri.scheme == "file") {
                val target = uri.toFile()
                check(if (target.isDirectory) target.deleteRecursively() else target.delete()) {
                    "Delete failed"
                }
            } else {
                val doc = resolveDocument(uri) ?: error("Document unavailable")
                check(doc.delete()) { "SAF delete failed" }
            }
            invalidateCache(node.parentUriString)
            invalidateCache(node.uriString)
            Unit
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(it.message ?: "Delete failed", it) },
        )
    }

    /**
     * Copies a SAF or local project tree into [stagingDir] so native CLI runtimes and JGit can
     * operate on real POSIX paths.
     */
    suspend fun stageProjectToDirectory(root: ProjectRoot, stagingDir: File): AppResult<Int> =
        withContext(dispatchers.io) {
            runCatching {
                stagingDir.mkdirs()
                var count = 0
                if (!root.isSafTree && root.localPath != null) {
                    val src = File(root.localPath)
                    src.walkTopDown().forEach { f ->
                        val rel = f.relativeTo(src).path
                        if (rel.isEmpty()) return@forEach
                        val dst = File(stagingDir, rel)
                        if (f.isDirectory) {
                            dst.mkdirs()
                        } else {
                            dst.parentFile?.mkdirs()
                            f.copyTo(dst, overwrite = true)
                            count++
                        }
                    }
                } else {
                    suspend fun copyTree(parentUri: String, relPrefix: String, destParent: File) {
                        val children = (listChildren(parentUri, relPrefix, forceRefresh = true)
                            as? AppResult.Success)?.value.orEmpty()
                        for (child in children) {
                            if (child.isDirectory) {
                                val sub = File(destParent, child.name).apply { mkdirs() }
                                copyTree(child.uriString, child.relativePath, sub)
                            } else {
                                val bytes = (readBytes(child.uriString) as? AppResult.Success)?.value ?: continue
                                File(destParent, child.name).writeBytes(bytes)
                                count++
                            }
                        }
                    }
                    copyTree(root.rootUriString, "", stagingDir)
                }
                count
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(it.message ?: "Staging failed", it) },
            )
        }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            check(total <= maxBytes) { "File exceeds ${maxBytes / (1024 * 1024)} MB limit" }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun resolveDocument(uri: Uri): DocumentFile? =
        DocumentFile.fromTreeUri(context, uri) ?: DocumentFile.fromSingleUri(context, uri)

    private fun writeIfMissing(file: File, text: String) {
        if (!file.exists()) file.writeText(text, Charsets.UTF_8)
    }

    private fun joinRel(parent: String, name: String): String =
        if (parent.isEmpty()) name else "$parent/$name"

    private fun replaceLastSegment(rel: String, newName: String): String {
        val idx = rel.lastIndexOf('/')
        return if (idx < 0) newName else "${rel.substring(0, idx)}/$newName"
    }
}
