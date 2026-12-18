package io.codeforge.android.core.aiactions.agent

import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.model.AiToolDefinition
import io.codeforge.android.core.ai.security.CommandEvaluation
import io.codeforge.android.core.ai.security.CommandSafetyPolicy
import io.codeforge.android.core.ai.security.CommandSpec
import io.codeforge.android.core.ai.security.PathSafetyGuard
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.ai.security.PromptGuard
import io.codeforge.android.core.ai.security.SecretScanner
import io.codeforge.android.core.ai.security.SensitiveFileFilter
import io.codeforge.android.core.ai.security.ToolCallValidator
import io.codeforge.android.core.aiactions.diff.FilePatchProposal
import io.codeforge.android.core.aiactions.diff.UnifiedDiffEngine
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.retrieval.ContextRetriever
import io.codeforge.android.core.git.GitRepository
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AgentToolOutcome {
    data class Observation(val toolName: String, val output: String) : AgentToolOutcome
    data class NeedsPatchApproval(val proposal: FilePatchProposal) : AgentToolOutcome
    data class NeedsCommandApproval(val approval: PendingCommandApproval) : AgentToolOutcome
}

/**
 * Schema-validated, security-gated tool executor for the S7 Agent.
 * - `propose_edit` NEVER writes to disk; it yields [AgentToolOutcome.NeedsPatchApproval].
 * - `run_command` enforces [CommandSafetyPolicy] via argument arrays (never shell strings).
 * - All file reads/listings pass [PathSafetyGuard], [SensitiveFileFilter], [SecretScanner], and [PromptGuard].
 */
@Singleton
class AgentToolExecutor @Inject constructor(
    private val fileRepository: ProjectFileRepository,
    private val contextRetriever: ContextRetriever,
    private val gitRepository: GitRepository,
    private val dispatchers: CodeForgeDispatchers,
) {
    val toolDefinitions: List<AiToolDefinition> = listOf(
        AiToolDefinition(
            name = "search_code",
            description = "Search indexed project symbols and code snippets",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put("required", buildJsonArray { add(JsonPrimitive("query")) })
                put("properties", buildJsonObject { put("query", buildJsonObject { put("type", "string") }) })
            },
        ),
        AiToolDefinition(
            name = "read_file",
            description = "Read a project file safely within the project root",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put("required", buildJsonArray { add(JsonPrimitive("path")) })
                put(
                    "properties",
                    buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("start_line", buildJsonObject { put("type", "integer") })
                        put("end_line", buildJsonObject { put("type", "integer") })
                    },
                )
            },
        ),
        AiToolDefinition(
            name = "list_dir",
            description = "List files and directories inside a project directory",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject { put("path", buildJsonObject { put("type", "string") }) })
            },
        ),
        AiToolDefinition(
            name = "propose_edit",
            description = "Propose a unified diff edit to an existing project file for user approval",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put("required", buildJsonArray {
                    add(JsonPrimitive("path"))
                    add(JsonPrimitive("replacement_content"))
                })
                put(
                    "properties",
                    buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("replacement_content", buildJsonObject { put("type", "string") })
                        put("summary", buildJsonObject { put("type", "string") })
                    },
                )
            },
        ),
        AiToolDefinition(
            name = "run_command",
            description = "Run a build/test/lint command using executable and argument array",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put("required", buildJsonArray { add(JsonPrimitive("executable")) })
                put(
                    "properties",
                    buildJsonObject {
                        put("executable", buildJsonObject { put("type", "string") })
                        put(
                            "args",
                            buildJsonObject {
                                put("type", "array")
                                put("items", buildJsonObject { put("type", "string") })
                            },
                        )
                    },
                )
            },
        ),
        AiToolDefinition(
            name = "git_diff",
            description = "Inspect current Git working tree diff",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject { put("path", buildJsonObject { put("type", "string") }) })
            },
        ),
    )

    suspend fun executeTool(
        rawCall: AiToolCall,
        projectRoot: ProjectRoot?,
        appFilesDir: File,
        privacyRules: ProjectPrivacyRules,
        redactSecrets: Boolean,
    ): AgentToolOutcome {
        val localRoot = projectRoot?.localPath?.let { File(it) }
        val validated = when (val v = ToolCallValidator.validate(rawCall, toolDefinitions, localRoot)) {
            is AppResult.Success -> v.value
            is AppResult.Error -> return AgentToolOutcome.Observation(rawCall.name, "Tool validation rejected: ${v.message}")
        }

        return when (validated.name) {
            "search_code" -> handleSearchCode(validated, projectRoot, redactSecrets)
            "read_file" -> handleReadFile(validated, projectRoot, privacyRules, redactSecrets)
            "list_dir" -> handleListDir(validated, projectRoot, privacyRules)
            "propose_edit" -> handleProposeEdit(validated, projectRoot, privacyRules)
            "run_command" -> handleRunCommand(validated, localRoot)
            "git_diff" -> handleGitDiff(validated, projectRoot, appFilesDir, redactSecrets)
            else -> AgentToolOutcome.Observation(validated.name, "Unknown tool '${validated.name}'")
        }
    }

    suspend fun runApprovedCommand(spec: CommandSpec, workingDir: File?): String = withContext(dispatchers.io) {
        val pb = ProcessBuilder(listOf(spec.executable) + spec.args).apply {
            if (workingDir != null && workingDir.isDirectory) directory(workingDir)
            redirectErrorStream(true)
        }
        val process = runCatching { pb.start() }.getOrElse { err ->
            return@withContext "Command launch failed: ${err.message}"
        }
        val output = withTimeoutOrNull(60_000L) {
            val text = process.inputStream.bufferedReader().use { it.readText() }
            val code = process.waitFor()
            "exit=$code\n${text.take(8000)}"
        }
        if (output == null) {
            process.destroyForcibly()
            return@withContext "Command timed out after 60s"
        }
        PromptGuard.wrapUntrusted("command_output", spec.toDisplayString(), SecretScanner.scanAndRedact(output).redactedText)
    }

    private suspend fun handleSearchCode(
        call: AiToolCall,
        root: ProjectRoot?,
        redactSecrets: Boolean,
    ): AgentToolOutcome {
        if (root == null) return AgentToolOutcome.Observation(call.name, "No open project")
        val query = call.argumentsJson["query"]?.jsonPrimitive?.content.orEmpty()
        val packed = contextRetriever.retrieveAndPack(
            projectKey = root.rootUriString,
            query = query,
            maxContextTokens = 4096,
            outputReserveTokens = 1024,
            redactSecrets = redactSecrets,
        )
        val out = packed.formattedPromptContext.ifBlank { "No matching code chunks found for '$query'." }
        return AgentToolOutcome.Observation(call.name, out)
    }

    private suspend fun handleReadFile(
        call: AiToolCall,
        root: ProjectRoot?,
        privacyRules: ProjectPrivacyRules,
        redactSecrets: Boolean,
    ): AgentToolOutcome {
        if (root == null) return AgentToolOutcome.Observation(call.name, "No open project")
        val rel = call.argumentsJson["path"]?.jsonPrimitive?.content.orEmpty().trimStart('/')
        if (!SensitiveFileFilter.evaluate(rel, projectRules = privacyRules).allowed) {
            return AgentToolOutcome.Observation(call.name, "Access denied by SensitiveFileFilter for '$rel'")
        }
        val uriStr = resolveUriForRelativePath(root, rel)
            ?: return AgentToolOutcome.Observation(call.name, "File not found inside project: '$rel'")
        val text = when (val res = fileRepository.readTextFile(uriStr, maxBytes = 256 * 1024)) {
            is AppResult.Success -> res.value
            is AppResult.Error -> return AgentToolOutcome.Observation(call.name, "Read failed: ${res.message}")
        }
        val start = (call.argumentsJson["start_line"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1)
        val lines = text.lines()
        val end = (call.argumentsJson["end_line"]?.jsonPrimitive?.intOrNull ?: lines.size).coerceIn(start, lines.size.coerceAtLeast(start))
        val slice = if (lines.isEmpty()) "" else lines.subList(start - 1, end).joinToString("\n")
        val safe = if (redactSecrets) SecretScanner.scanAndRedact(slice).redactedText else slice
        return AgentToolOutcome.Observation(call.name, PromptGuard.wrapUntrusted("file", "$rel:$start-$end", safe))
    }

    private suspend fun handleListDir(
        call: AiToolCall,
        root: ProjectRoot?,
        privacyRules: ProjectPrivacyRules,
    ): AgentToolOutcome {
        if (root == null) return AgentToolOutcome.Observation(call.name, "No open project")
        val rel = call.argumentsJson["path"]?.jsonPrimitive?.content.orEmpty().trim('/').trim()
        val targetUri = if (rel.isEmpty()) {
            root.rootUriString
        } else {
            resolveUriForRelativePath(root, rel)
                ?: return AgentToolOutcome.Observation(call.name, "Directory not found: '$rel'")
        }
        val children = (fileRepository.listChildren(targetUri, rel) as? AppResult.Success)?.value
            ?: return AgentToolOutcome.Observation(call.name, "Unable to list directory '$rel'")
        val listing = children
            .filter { it.isDirectory || SensitiveFileFilter.evaluate(it.relativePath, projectRules = privacyRules).allowed }
            .joinToString("\n") { node ->
                if (node.isDirectory) "${node.relativePath}/" else "${node.relativePath} (${node.sizeBytes} B)"
            }
        return AgentToolOutcome.Observation(call.name, PromptGuard.wrapUntrusted("dir_listing", rel.ifEmpty { "/" }, listing))
    }

    private suspend fun handleProposeEdit(
        call: AiToolCall,
        root: ProjectRoot?,
        privacyRules: ProjectPrivacyRules,
    ): AgentToolOutcome {
        if (root == null) return AgentToolOutcome.Observation(call.name, "No open project")
        val rel = call.argumentsJson["path"]?.jsonPrimitive?.content.orEmpty().trimStart('/')
        if (!SensitiveFileFilter.evaluate(rel, projectRules = privacyRules).allowed) {
            return AgentToolOutcome.Observation(call.name, "Refused edit to sensitive file '$rel'")
        }
        val uriStr = resolveUriForRelativePath(root, rel)
            ?: return AgentToolOutcome.Observation(call.name, "Target file not found: '$rel'")
        val original = (fileRepository.readTextFile(uriStr) as? AppResult.Success)?.value
            ?: return AgentToolOutcome.Observation(call.name, "Unable to read '$rel'")
        val replacement = call.argumentsJson["replacement_content"]?.jsonPrimitive?.content.orEmpty()
        val summary = call.argumentsJson["summary"]?.jsonPrimitive?.content.orEmpty()

        val proposal = UnifiedDiffEngine.createProposal(
            fileUriString = uriStr,
            relativePath = rel,
            originalContent = original,
            proposedContent = replacement,
            summary = summary,
        )
        if (proposal.hunks.isEmpty()) {
            return AgentToolOutcome.Observation(call.name, "No changes detected in proposed edit for '$rel'")
        }
        return AgentToolOutcome.NeedsPatchApproval(proposal)
    }

    private suspend fun handleRunCommand(call: AiToolCall, localRoot: File?): AgentToolOutcome {
        val exe = call.argumentsJson["executable"]?.jsonPrimitive?.content.orEmpty()
        val args = (call.argumentsJson["args"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()
        val spec = CommandSpec(exe, args)
        return when (val eval = CommandSafetyPolicy.evaluate(spec, localRoot)) {
            is CommandEvaluation.Rejected -> AgentToolOutcome.Observation(call.name, "Command rejected by policy: ${eval.reason}")
            is CommandEvaluation.RequiresApproval -> AgentToolOutcome.NeedsCommandApproval(
                PendingCommandApproval(
                    spec = eval.spec,
                    exactCommand = eval.exactCommand,
                    isDestructive = eval.isDestructive,
                    reasons = eval.reasons,
                ),
            )
            is CommandEvaluation.Allowed -> AgentToolOutcome.Observation(call.name, runApprovedCommand(eval.spec, localRoot))
        }
    }

    private suspend fun handleGitDiff(
        call: AiToolCall,
        root: ProjectRoot?,
        appFilesDir: File,
        redactSecrets: Boolean,
    ): AgentToolOutcome {
        if (root == null) return AgentToolOutcome.Observation(call.name, "No open project")
        val path = call.argumentsJson["path"]?.jsonPrimitive?.content
        val dir = gitRepository.resolveWorkingDir(root, appFilesDir)
        return when (val res = gitRepository.diff(dir, path)) {
            is AppResult.Success -> {
                val safe = if (redactSecrets) SecretScanner.scanAndRedact(res.value).redactedText else res.value
                AgentToolOutcome.Observation(
                    call.name,
                    PromptGuard.wrapUntrusted("git_diff", path ?: "repo", safe.ifBlank { "(clean working tree)" }),
                )
            }
            is AppResult.Error -> AgentToolOutcome.Observation(call.name, "git_diff error: ${res.message}")
        }
    }

    private suspend fun resolveUriForRelativePath(root: ProjectRoot, relPath: String): String? {
        val local = root.localPath
        if (local != null) {
            val resolved = PathSafetyGuard.resolveInsideRoot(File(local), relPath)
            if (resolved is AppResult.Success && resolved.value.exists()) {
                return "file://${resolved.value.absolutePath}"
            }
            return null
        }
        // Traverse SAF hierarchy segment by segment
        val segments = relPath.split('/').filter { it.isNotEmpty() }
        var currentUri = root.rootUriString
        var prefix = ""
        for ((idx, seg) in segments.withIndex()) {
            val children = (fileRepository.listChildren(currentUri, prefix) as? AppResult.Success)?.value.orEmpty()
            val match = children.firstOrNull { it.name == seg } ?: return null
            if (idx == segments.lastIndex) return match.uriString
            if (!match.isDirectory) return null
            currentUri = match.uriString
            prefix = match.relativePath
        }
        return null
    }
}
