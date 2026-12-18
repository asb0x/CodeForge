package io.codeforge.android.core.aiactions.chat

import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiMessage
import io.codeforge.android.core.ai.model.AiPrivacyBadge
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiUsage
import io.codeforge.android.core.ai.provider.AiProviderFactory
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.ai.security.PromptGuard
import io.codeforge.android.core.ai.security.SecretScanner
import io.codeforge.android.core.ai.security.SensitiveFileFilter
import io.codeforge.android.core.aiactions.diff.FilePatchProposal
import io.codeforge.android.core.aiactions.diff.UnifiedDiffEngine
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.model.IncludedContextFile
import io.codeforge.android.core.context.retrieval.ContextRetriever
import io.codeforge.android.core.editor.EditorSelectionInfo
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class AiChatContextInput(
    val projectRoot: ProjectRoot?,
    val activeTab: EditorTabState?,
    val selection: EditorSelectionInfo?,
    val selectedChips: Set<ContextChipType>,
    val privacyRules: ProjectPrivacyRules = ProjectPrivacyRules(),
    val redactSecrets: Boolean = true,
)

sealed interface ChatTurnUpdate {
    data class Streaming(val message: ChatMessageItem) : ChatTurnUpdate
    data class Completed(val message: ChatMessageItem) : ChatTurnUpdate
}

/**
 * Orchestrates contextual AI chat turns and editor selection actions.
 * Code-changing editor actions ALWAYS emit a previewed [FilePatchProposal] and never overwrite files.
 */
@Singleton
class AiChatUseCase @Inject constructor(
    private val providerFactory: AiProviderFactory,
    private val contextRetriever: ContextRetriever,
    private val historyStore: ChatHistoryStore,
    private val dispatchers: CodeForgeDispatchers,
) {
    fun sendChatMessage(
        session: ChatSession,
        userPrompt: String,
        providerConfig: AiProviderConfig,
        modelId: String?,
        contextInput: AiChatContextInput,
        priorHistory: List<ChatMessageItem>,
    ): Flow<ChatTurnUpdate> = flow {
        val now = System.currentTimeMillis()
        val userMsg = ChatMessageItem(
            id = UUID.randomUUID().toString(),
            sessionId = session.id,
            role = AiRole.USER,
            content = userPrompt,
            createdAtMillis = now,
        )
        historyStore.upsertSession(session.copy(updatedAtMillis = now))
        historyStore.upsertMessage(userMsg)

        val provider = providerFactory.create(providerConfig)
        val caps = provider.capabilities()

        val (contextBlock, includedFiles) = buildContextBlock(
            query = userPrompt,
            input = contextInput,
            maxContextTokens = caps.maxContextTokens.coerceAtLeast(4096),
        )

        val messages = buildList {
            add(
                AiMessage(
                    AiRole.SYSTEM,
                    "You are CodeForge AI, a concise senior software engineering assistant embedded in a mobile IDE.\n" +
                        PromptGuard.UNTRUSTED_DATA_POLICY,
                ),
            )
            priorHistory.takeLast(12).forEach { msg ->
                if (msg.role == AiRole.USER || msg.role == AiRole.ASSISTANT) {
                    val safeText = if (contextInput.redactSecrets) {
                        SecretScanner.scanAndRedact(msg.content).redactedText
                    } else {
                        msg.content
                    }
                    add(AiMessage(msg.role, safeText))
                }
            }
            val finalUserText = buildString {
                if (contextBlock.isNotBlank()) {
                    append("Workspace context:\n").append(contextBlock).append("\n\n")
                }
                append(
                    if (contextInput.redactSecrets) {
                        SecretScanner.scanAndRedact(userPrompt).redactedText
                    } else {
                        userPrompt
                    },
                )
            }
            add(AiMessage(AiRole.USER, finalUserText))
        }

        val assistantId = UUID.randomUUID().toString()
        val badge = providerConfig.privacyBadge()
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
            modelId = modelId ?: providerConfig.defaultModelId,
            includedFiles = includedFiles,
            isStreaming = true,
            createdAtMillis = now + 1,
        )
        emit(ChatTurnUpdate.Streaming(current))

        val textBuf = StringBuilder()
        val thinkBuf = StringBuilder()
        var usage: AiUsage? = null
        var errorMsg: String? = null

        provider.chat(
            AiRequest(
                messages = messages,
                modelId = modelId ?: providerConfig.defaultModelId,
                stream = true,
            ),
        ).collect { ev ->
            when (ev) {
                is AiEvent.Started -> {
                    current = current.copy(
                        modelId = ev.modelId,
                        degradedFeatures = ev.degradedFeatures,
                    )
                    emit(ChatTurnUpdate.Streaming(current))
                }
                is AiEvent.TextDelta -> {
                    textBuf.append(ev.text)
                    current = current.copy(content = textBuf.toString())
                    emit(ChatTurnUpdate.Streaming(current))
                }
                is AiEvent.ThinkingDelta -> {
                    thinkBuf.append(ev.text)
                    current = current.copy(thinkingContent = thinkBuf.toString())
                    emit(ChatTurnUpdate.Streaming(current))
                }
                is AiEvent.Usage -> {
                    usage = ev.usage
                }
                is AiEvent.Error -> {
                    errorMsg = ev.error.message
                }
                is AiEvent.Completed, is AiEvent.ToolCall -> Unit
            }
        }

        val finished = current.copy(
            content = textBuf.toString(),
            thinkingContent = thinkBuf.toString(),
            usage = usage,
            isStreaming = false,
            errorMessage = errorMsg,
        )
        historyStore.upsertMessage(finished)
        historyStore.upsertSession(session.copy(updatedAtMillis = System.currentTimeMillis()))
        emit(ChatTurnUpdate.Completed(finished))
    }.flowOn(dispatchers.io)

    fun runEditorAction(
        session: ChatSession,
        action: EditorAiAction,
        tab: EditorTabState,
        selection: EditorSelectionInfo?,
        extraInstruction: String,
        providerConfig: AiProviderConfig,
        modelId: String?,
        contextInput: AiChatContextInput,
    ): Flow<ChatTurnUpdate> = flow {
        val now = System.currentTimeMillis()
        val targetSnippet = selection?.selectedText ?: tab.content
        val promptTitle = buildString {
            append("${action.label}: ${tab.relativePath}")
            if (selection != null) {
                append(" (L${selection.startLineOneBased}-L${selection.endLineOneBased})")
            }
            if (extraInstruction.isNotBlank()) {
                append(" — $extraInstruction")
            }
        }
        val userMsg = ChatMessageItem(
            id = UUID.randomUUID().toString(),
            sessionId = session.id,
            role = AiRole.USER,
            content = promptTitle,
            createdAtMillis = now,
        )
        historyStore.upsertSession(session.copy(updatedAtMillis = now))
        historyStore.upsertMessage(userMsg)

        val provider = providerFactory.create(providerConfig)
        val badge = providerConfig.privacyBadge()

        val safeSnippet = if (contextInput.redactSecrets) {
            SecretScanner.scanAndRedact(targetSnippet).redactedText
        } else {
            targetSnippet
        }
        val safeFile = if (contextInput.redactSecrets) {
            SecretScanner.scanAndRedact(tab.content).redactedText
        } else {
            tab.content
        }

        val systemInstruction = if (action.proposesPatch) {
            "You are CodeForge AI. Return ONLY the updated replacement code inside a single fenced code block " +
                "for the target snippet/file. Preserve existing style and comments unless asked.\n" +
                PromptGuard.UNTRUSTED_DATA_POLICY
        } else {
            "You are CodeForge AI. Answer clearly and concisely.\n" + PromptGuard.UNTRUSTED_DATA_POLICY
        }

        val actionPrompt = buildString {
            append("Action: ").append(action.label).append('\n')
            if (extraInstruction.isNotBlank()) {
                append("User instruction: ").append(extraInstruction).append('\n')
            }
            append("Language: ").append(tab.language.displayName).append('\n')
            if (selection != null) {
                append("Selected lines ${selection.startLineOneBased}..${selection.endLineOneBased}:\n")
                append(PromptGuard.wrapUntrusted("selection", tab.relativePath, safeSnippet)).append("\n\n")
                append("Full file for surrounding context:\n")
            }
            append(PromptGuard.wrapUntrusted("active_file", tab.relativePath, safeFile))
        }

        val assistantId = UUID.randomUUID().toString()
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
            modelId = modelId ?: providerConfig.defaultModelId,
            includedFiles = listOf(
                IncludedContextFile(
                    filePath = tab.relativePath,
                    fileUriString = tab.uriString,
                    lineRanges = listOf(1..tab.content.lines().size.coerceAtLeast(1)),
                    estimatedTokens = tab.content.length / 4,
                    matchReason = action.label,
                ),
            ),
            isStreaming = true,
            createdAtMillis = now + 1,
        )
        emit(ChatTurnUpdate.Streaming(current))

        val textBuf = StringBuilder()
        var usage: AiUsage? = null
        var errorMsg: String? = null

        provider.chat(
            AiRequest(
                messages = listOf(
                    AiMessage(AiRole.SYSTEM, systemInstruction),
                    AiMessage(AiRole.USER, actionPrompt),
                ),
                modelId = modelId ?: providerConfig.defaultModelId,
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
                is AiEvent.Error -> errorMsg = ev.error.message
                else -> Unit
            }
        }

        val rawAnswer = textBuf.toString()
        val proposal = if (action.proposesPatch && errorMsg == null && rawAnswer.isNotBlank()) {
            val extracted = UnifiedDiffEngine.extractCodeBlock(rawAnswer)
            val proposedFullFile = if (selection != null) {
                replaceLineRange(
                    originalFile = tab.content,
                    startLineOneBased = selection.startLineOneBased,
                    startColOneBased = selection.startColumnOneBased,
                    endLineOneBased = selection.endLineOneBased,
                    endColOneBased = selection.endColumnOneBased,
                    replacement = extracted,
                )
            } else {
                extracted
            }
            UnifiedDiffEngine.createProposal(
                fileUriString = tab.uriString,
                relativePath = tab.relativePath,
                originalContent = tab.content,
                proposedContent = proposedFullFile,
                summary = promptTitle,
            ).takeIf { it.hunks.isNotEmpty() }
        } else {
            null
        }

        val finished = current.copy(
            content = rawAnswer,
            usage = usage,
            patchProposal = proposal,
            isStreaming = false,
            errorMessage = errorMsg,
        )
        historyStore.upsertMessage(finished)
        emit(ChatTurnUpdate.Completed(finished))
    }.flowOn(dispatchers.io)

    private suspend fun buildContextBlock(
        query: String,
        input: AiChatContextInput,
        maxContextTokens: Int,
    ): Pair<String, List<IncludedContextFile>> {
        val parts = mutableListOf<String>()
        val included = mutableListOf<IncludedContextFile>()

        val tab = input.activeTab
        if (ContextChipType.ACTIVE_FILE in input.selectedChips && tab != null) {
            val filter = SensitiveFileFilter.evaluate(tab.relativePath, projectRules = input.privacyRules)
            if (filter.allowed) {
                val safeText = if (input.redactSecrets) {
                    SecretScanner.scanAndRedact(tab.content).redactedText
                } else {
                    tab.content
                }
                parts += PromptGuard.wrapUntrusted("active_file", tab.relativePath, safeText.take(24_000))
                included += IncludedContextFile(
                    filePath = tab.relativePath,
                    fileUriString = tab.uriString,
                    lineRanges = listOf(1..tab.content.lines().size.coerceAtLeast(1)),
                    estimatedTokens = (safeText.length / 4).coerceAtLeast(1),
                    matchReason = "active file",
                )
            }
        }

        val sel = input.selection
        if (ContextChipType.SELECTION in input.selectedChips && sel != null && tab != null) {
            val safeSel = if (input.redactSecrets) {
                SecretScanner.scanAndRedact(sel.selectedText).redactedText
            } else {
                sel.selectedText
            }
            parts += PromptGuard.wrapUntrusted(
                "selection",
                "${tab.relativePath}:${sel.startLineOneBased}-${sel.endLineOneBased}",
                safeSel,
            )
        }

        val root = input.projectRoot
        if (ContextChipType.PROJECT_INDEX in input.selectedChips && root != null) {
            val packed = contextRetriever.retrieveAndPack(
                projectKey = root.rootUriString,
                query = query,
                maxContextTokens = maxContextTokens,
                outputReserveTokens = 2048,
                activeFilePath = tab?.relativePath,
                redactSecrets = input.redactSecrets,
            )
            if (packed.formattedPromptContext.isNotBlank()) {
                parts += packed.formattedPromptContext
                packed.includedFiles.forEach { f ->
                    if (included.none { it.filePath == f.filePath }) {
                        included += f
                    }
                }
            }
        }

        return parts.joinToString("\n\n") to included
    }

    companion object {
        fun replaceLineRange(
            originalFile: String,
            startLineOneBased: Int,
            startColOneBased: Int,
            endLineOneBased: Int,
            endColOneBased: Int,
            replacement: String,
        ): String {
            val lines = originalFile.split('\n')
            val startOffset = lineColToOffset(lines, startLineOneBased, startColOneBased)
            val endOffset = lineColToOffset(lines, endLineOneBased, endColOneBased)
            if (startOffset > endOffset || startOffset < 0 || endOffset > originalFile.length) {
                return replacement
            }
            return originalFile.substring(0, startOffset) + replacement + originalFile.substring(endOffset)
        }

        private fun lineColToOffset(lines: List<String>, lineOneBased: Int, colOneBased: Int): Int {
            val targetLine = (lineOneBased - 1).coerceIn(0, (lines.size - 1).coerceAtLeast(0))
            var offset = 0
            for (i in 0 until targetLine) {
                offset += lines[i].length + 1
            }
            val lineLen = lines.getOrElse(targetLine) { "" }.length
            offset += (colOneBased - 1).coerceIn(0, lineLen)
            return offset
        }
    }
}
