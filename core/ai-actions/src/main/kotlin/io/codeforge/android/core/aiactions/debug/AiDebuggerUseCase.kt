package io.codeforge.android.core.aiactions.debug

import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiMessage
import io.codeforge.android.core.ai.model.AiPrivacyBadge
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiUsage
import io.codeforge.android.core.ai.provider.AiProviderFactory
import io.codeforge.android.core.ai.security.PromptGuard
import io.codeforge.android.core.ai.security.SecretScanner
import io.codeforge.android.core.ai.security.SensitiveFileFilter
import io.codeforge.android.core.aiactions.chat.ChatHistoryStore
import io.codeforge.android.core.aiactions.chat.ChatMessageItem
import io.codeforge.android.core.aiactions.chat.ChatSession
import io.codeforge.android.core.aiactions.chat.ChatTurnUpdate
import io.codeforge.android.core.aiactions.diff.UnifiedDiffEngine
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.model.IncludedContextFile
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectNode
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S6 Debugger use-case: parses terminal/compiler error traces, gathers matching source files,
 * requests a minimal fix from the active AI provider, and emits a [FilePatchProposal] for S5 approval.
 */
@Singleton
class AiDebuggerUseCase @Inject constructor(
    private val providerFactory: AiProviderFactory,
    private val fileRepository: ProjectFileRepository,
    private val historyStore: ChatHistoryStore,
    private val dispatchers: CodeForgeDispatchers,
) {
    fun diagnoseAndProposeFix(
        session: ChatSession,
        rawTerminalOutput: String,
        projectRoot: ProjectRoot?,
        activeTab: EditorTabState?,
        allProjectFiles: List<ProjectNode>,
        providerConfig: AiProviderConfig,
        redactSecrets: Boolean = true,
    ): Flow<ChatTurnUpdate> = flow {
        val parsed = TraceAndErrorParser.parse(rawTerminalOutput)
        val targetInfo = resolveTargetFile(parsed, projectRoot, activeTab, allProjectFiles)

        val now = System.currentTimeMillis()
        val userMsg = ChatMessageItem(
            id = UUID.randomUUID().toString(),
            sessionId = session.id,
            role = AiRole.USER,
            content = "Debug & fix error: ${parsed.errorSummary}",
            createdAtMillis = now,
        )
        historyStore.upsertSession(session.copy(updatedAtMillis = now))
        historyStore.upsertMessage(userMsg)

        val safeLog = if (redactSecrets) SecretScanner.scanAndRedact(parsed.rawExcerpt).redactedText else parsed.rawExcerpt
        val safeSource = targetInfo?.let { (_, _, text) ->
            if (redactSecrets) SecretScanner.scanAndRedact(text).redactedText else text
        }

        val prompt = buildString {
            append("Analyze this compiler/runtime failure, explain the root cause concisely, and then provide ")
            append("the complete corrected content for the target file inside ONE fenced code block.\n\n")
            append("Error output:\n")
            append(PromptGuard.wrapUntrusted("terminal_output", "runtime", safeLog))
            if (targetInfo != null && safeSource != null) {
                append("\n\nTarget file (${targetInfo.second}):\n")
                append(PromptGuard.wrapUntrusted("source_file", targetInfo.second, safeSource))
            }
        }

        val provider = providerFactory.create(providerConfig)
        val badge = providerConfig.privacyBadge()
        val assistantId = UUID.randomUUID().toString()
        val included = if (targetInfo != null) {
            listOf(
                IncludedContextFile(
                    filePath = targetInfo.second,
                    fileUriString = targetInfo.first,
                    lineRanges = listOf(1..targetInfo.third.lines().size.coerceAtLeast(1)),
                    estimatedTokens = (targetInfo.third.length / 4).coerceAtLeast(1),
                    matchReason = "stack trace target",
                ),
            )
        } else {
            emptyList()
        }

        var current = ChatMessageItem(
            id = assistantId,
            sessionId = session.id,
            role = AiRole.ASSISTANT,
            content = "",
            badgeLabel = when (badge) {
                is AiPrivacyBadge.Cloud -> "CLOUD · ${badge.providerName}"
                is AiPrivacyBadge.Local -> badge.label
            },
            isCloud = badge is AiPrivacyBadge.Cloud,
            modelId = providerConfig.defaultModelId,
            includedFiles = included,
            isStreaming = true,
            createdAtMillis = now + 1,
        )
        emit(ChatTurnUpdate.Streaming(current))

        val textBuf = StringBuilder()
        var usage: AiUsage? = null
        var errMsg: String? = null

        provider.chat(
            AiRequest(
                messages = listOf(
                    AiMessage(AiRole.SYSTEM, "You are CodeForge Debugger AI.\n${PromptGuard.UNTRUSTED_DATA_POLICY}"),
                    AiMessage(AiRole.USER, prompt),
                ),
                modelId = providerConfig.defaultModelId,
                stream = true,
            ),
        ).collect { ev ->
            when (ev) {
                is AiEvent.TextDelta -> {
                    textBuf.append(ev.text)
                    current = current.copy(content = textBuf.toString())
                    emit(ChatTurnUpdate.Streaming(current))
                }
                is AiEvent.Usage -> usage = ev.usage
                is AiEvent.Error -> errMsg = ev.error.message
                else -> Unit
            }
        }

        val answer = textBuf.toString()
        val proposal = if (errMsg == null && targetInfo != null && "```" in answer) {
            val fixedCode = UnifiedDiffEngine.extractCodeBlock(answer)
            UnifiedDiffEngine.createProposal(
                fileUriString = targetInfo.first,
                relativePath = targetInfo.second,
                originalContent = targetInfo.third,
                proposedContent = fixedCode,
                summary = "Fix: ${parsed.errorSummary}",
            ).takeIf { it.hunks.isNotEmpty() }
        } else {
            null
        }

        val finished = current.copy(
            content = answer,
            usage = usage,
            patchProposal = proposal,
            isStreaming = false,
            errorMessage = errMsg,
        )
        historyStore.upsertMessage(finished)
        emit(ChatTurnUpdate.Completed(finished))
    }.flowOn(dispatchers.io)

    private suspend fun resolveTargetFile(
        parsed: ParsedDiagnosticTrace,
        projectRoot: ProjectRoot?,
        activeTab: EditorTabState?,
        allProjectFiles: List<ProjectNode>,
    ): Triple<String, String, String>? {
        val framePath = parsed.primaryFrame?.filePath?.replace('\\', '/')
        if (framePath != null) {
            val matchingNode = allProjectFiles.firstOrNull { node ->
                framePath.endsWith(node.relativePath) || node.name == framePath.substringAfterLast('/')
            }
            if (matchingNode != null && SensitiveFileFilter.evaluate(matchingNode.relativePath).allowed) {
                val content = (fileRepository.readTextFile(matchingNode.uriString) as? AppResult.Success)?.value
                if (content != null) {
                    return Triple(matchingNode.uriString, matchingNode.relativePath, content)
                }
            }
        }
        if (activeTab != null && SensitiveFileFilter.evaluate(activeTab.relativePath).allowed) {
            return Triple(activeTab.uriString, activeTab.relativePath, activeTab.content)
        }
        return null
    }
}
