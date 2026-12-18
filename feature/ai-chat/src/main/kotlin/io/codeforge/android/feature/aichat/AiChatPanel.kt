package io.codeforge.android.feature.aichat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.aiactions.agent.AgentRunState
import io.codeforge.android.core.aiactions.chat.ChatMessageItem
import io.codeforge.android.core.aiactions.chat.ContextChipType
import io.codeforge.android.core.aiactions.chat.EditorAiAction
import io.codeforge.android.core.aiactions.diff.FilePatchProposal
import io.codeforge.android.core.aiactions.diff.UndoSnapshot
import io.codeforge.android.core.context.model.IncludedContextFile
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily

@Composable
fun AiChatPanel(
    providers: List<AiProviderConfig>,
    activeProvider: AiProviderConfig?,
    messages: List<ChatMessageItem>,
    selectedContextChips: Set<ContextChipType>,
    hasActiveFile: Boolean,
    hasSelection: Boolean,
    isStreaming: Boolean,
    pendingCloudConsentProvider: AiProviderConfig?,
    lastUndoSnapshot: UndoSnapshot?,
    stalePatchMessage: String?,
    onSelectProvider: (String) -> Unit,
    onToggleContextChip: (ContextChipType) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopStreaming: () -> Unit,
    onNewChat: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onClosePanel: () -> Unit,
    onConfirmCloudConsent: () -> Unit,
    onDismissCloudConsent: () -> Unit,
    onTogglePatchHunk: (proposalId: String, hunkId: String) -> Unit,
    onApplyPatch: (FilePatchProposal) -> Unit,
    onRejectPatch: (String) -> Unit,
    onUndoPatch: (UndoSnapshot) -> Unit,
    onTriggerQuickAction: (EditorAiAction) -> Unit,
    modifier: Modifier = Modifier,
    activePanelTab: AiPanelTab = AiPanelTab.CHAT,
    onSelectPanelTab: (AiPanelTab) -> Unit = {},
    agentState: AgentRunState = AgentRunState(),
    agentMaxIterations: Int = 6,
    onAgentMaxIterationsChange: (Int) -> Unit = {},
    onStartAgentGoal: (String) -> Unit = {},
    onStopAgent: () -> Unit = {},
    onApproveAgentPatch: (Boolean) -> Unit = {},
    onApproveAgentCommand: (Boolean) -> Unit = {},
    onOpenAiReview: () -> Unit = {},
) {
    val colors = CodeForgeTheme.colors
    var promptText by remember { mutableStateOf("") }
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var inspectedFiles by remember { mutableStateOf<List<IncludedContextFile>?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    if (pendingCloudConsentProvider != null) {
        AlertDialog(
            onDismissRequest = onDismissCloudConsent,
            title = { Text("Cloud AI Privacy Consent") },
            text = {
                Text(
                    "You are about to send code context and prompts to cloud provider " +
                        "'${pendingCloudConsentProvider.name}' (${pendingCloudConsentProvider.endpoint}).\n\n" +
                        "Sensitive files (.env, keystores, .git, secrets) are excluded by default and secret scanning " +
                        "redacts detected credentials, but non-sensitive code snippets will leave this device.",
                )
            },
            confirmButton = {
                Button(onClick = onConfirmCloudConsent) {
                    Text("Allow Cloud AI")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissCloudConsent) {
                    Text("Cancel")
                }
            },
        )
    }

    inspectedFiles?.let { files ->
        AlertDialog(
            onDismissRequest = { inspectedFiles = null },
            title = { Text("Included Context Files (${files.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (f in files) {
                        val ranges = f.lineRanges.joinToString(", ") { "L${it.first}-${it.last}" }
                        Text(
                            text = "${f.filePath} ($ranges · ~${f.estimatedTokens} tok · ${f.matchReason})",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = colors.onSurface,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectedFiles = null }) { Text("Close") }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface),
    ) {
        // Header with Cloud/Local badge + provider selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceDim)
                .padding(horizontal = CodeForgeSpacing.sm, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isCloud = activeProvider?.mode == AiProviderMode.CLOUD
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (isCloud) colors.warning.copy(alpha = 0.2f) else colors.success.copy(alpha = 0.2f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (isCloud) Icons.Default.Cloud else Icons.Default.Computer,
                        contentDescription = if (isCloud) "Cloud model" else "Local model",
                        tint = if (isCloud) colors.warning else colors.success,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isCloud) "CLOUD · ${activeProvider?.name ?: "AI"}" else "LOCAL",
                        color = if (isCloud) colors.warning else colors.success,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            Box(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .clickable { providerMenuExpanded = true }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activeProvider?.defaultModelId ?: "Select model",
                        color = colors.onSurface,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        Icons.Default.ExpandMore,
                        contentDescription = "Select AI provider",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
                DropdownMenu(
                    expanded = providerMenuExpanded,
                    onDismissRequest = { providerMenuExpanded = false },
                ) {
                    for (p in providers) {
                        DropdownMenuItem(
                            text = {
                                Text("${p.name} (${p.defaultModelId}) · ${p.mode.name}")
                            },
                            onClick = {
                                providerMenuExpanded = false
                                onSelectProvider(p.id)
                            },
                        )
                    }
                }
            }

            IconButton(onClick = onNewChat, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Add, contentDescription = "New AI chat", tint = colors.onSurface)
            }
            IconButton(onClick = onOpenAiReview, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.RateReview, contentDescription = "Code review & tests", tint = colors.onSurface)
            }
            IconButton(onClick = onOpenAiSettings, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Settings, contentDescription = "AI Settings", tint = colors.onSurface)
            }
            IconButton(onClick = onClosePanel, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close AI panel", tint = colors.onSurface)
            }
        }

        // Chat / Agent mode switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceDim)
                .padding(horizontal = CodeForgeSpacing.sm, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (tab in AiPanelTab.entries) {
                val selected = tab == activePanelTab
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (selected) colors.primary.copy(alpha = 0.22f) else colors.surface,
                    modifier = Modifier.clickable { onSelectPanelTab(tab) },
                ) {
                    Text(
                        text = if (tab == AiPanelTab.CHAT) "Chat & Diff" else "Agent",
                        color = if (selected) colors.primary else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (activePanelTab == AiPanelTab.AGENT) {
            AgentPanelContent(
                agentState = agentState,
                maxIterations = agentMaxIterations,
                onMaxIterationsChange = onAgentMaxIterationsChange,
                onStartGoal = onStartAgentGoal,
                onStopAgent = onStopAgent,
                onApprovePatch = onApproveAgentPatch,
                onApproveCommand = onApproveAgentCommand,
                modifier = Modifier.weight(1f),
            )
            return@Column
        }

        // Context chips + quick selection actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = CodeForgeSpacing.sm, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (chip in ContextChipType.entries) {
                val enabled = when (chip) {
                    ContextChipType.ACTIVE_FILE -> hasActiveFile
                    ContextChipType.SELECTION -> hasSelection
                    ContextChipType.PROJECT_INDEX -> true
                }
                FilterChip(
                    selected = chip in selectedContextChips && enabled,
                    onClick = { if (enabled) onToggleContextChip(chip) },
                    enabled = enabled,
                    label = { Text(chip.label, fontSize = 11.sp) },
                )
            }
            if (hasActiveFile) {
                OutlinedButton(
                    onClick = { onTriggerQuickAction(EditorAiAction.EXPLAIN) },
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Explain", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { onTriggerQuickAction(EditorAiAction.REFACTOR) },
                    modifier = Modifier.height(32.dp),
                ) {
                    Text("Refactor", fontSize = 11.sp)
                }
            }
        }

        HorizontalDivider(color = colors.outline)
        if (isStreaming) {
            LinearProgressIndicator(
                color = colors.primary,
                trackColor = colors.surfaceDim,
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }

        // Messages list
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = CodeForgeSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm),
        ) {
            item { Spacer(Modifier.height(4.dp)) }
            if (messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceDim, RoundedCornerShape(8.dp))
                            .border(1.dp, colors.outline.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(CodeForgeSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "CodeForge AI Engineering Workspace",
                            color = colors.primary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Ask about the active file, selection, or project architecture. Code edits always preview as diffs before applying.",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                "Give me an architecture overview",
                                "Explain how this file works",
                                "Find potential bugs or edge cases",
                            ).forEach { starter ->
                                OutlinedButton(
                                    onClick = { onSendMessage(starter) },
                                    modifier = Modifier.height(30.dp),
                                ) {
                                    Text(starter, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
            items(messages, key = { it.id }) { msg ->
                ChatMessageBubble(
                    message = msg,
                    lastUndoSnapshot = lastUndoSnapshot,
                    stalePatchMessage = stalePatchMessage,
                    onInspectFiles = { inspectedFiles = msg.includedFiles },
                    onTogglePatchHunk = onTogglePatchHunk,
                    onApplyPatch = onApplyPatch,
                    onRejectPatch = onRejectPatch,
                    onUndoPatch = onUndoPatch,
                )
            }
            item { Spacer(Modifier.height(4.dp)) }
        }

        HorizontalDivider(color = colors.outline)

        // Input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceDim)
                .padding(horizontal = CodeForgeSpacing.sm, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(colors.background, RoundedCornerShape(8.dp))
                    .border(1.dp, colors.outline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (promptText.isEmpty()) {
                    Text(
                        text = "Ask AI about your code...",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                BasicTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "AI prompt input" },
                )
            }
            Spacer(Modifier.width(6.dp))
            if (isStreaming) {
                IconButton(
                    onClick = onStopStreaming,
                    modifier = Modifier
                        .size(38.dp)
                        .background(colors.error.copy(alpha = 0.2f), RoundedCornerShape(8.dp)),
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop AI stream", tint = colors.error)
                }
            } else {
                IconButton(
                    onClick = {
                        val q = promptText.trim()
                        if (q.isNotEmpty()) {
                            promptText = ""
                            onSendMessage(q)
                        }
                    },
                    enabled = promptText.isNotBlank(),
                    modifier = Modifier
                        .size(38.dp)
                        .background(colors.primary.copy(alpha = 0.2f), RoundedCornerShape(8.dp)),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send prompt", tint = colors.primary)
                }
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessageItem,
    lastUndoSnapshot: UndoSnapshot?,
    stalePatchMessage: String?,
    onInspectFiles: () -> Unit,
    onTogglePatchHunk: (proposalId: String, hunkId: String) -> Unit,
    onApplyPatch: (FilePatchProposal) -> Unit,
    onRejectPatch: (String) -> Unit,
    onUndoPatch: (UndoSnapshot) -> Unit,
) {
    val colors = CodeForgeTheme.colors
    val clipboard = LocalClipboardManager.current
    val isUser = message.role == AiRole.USER
    val bg = if (isUser) colors.primary.copy(alpha = 0.14f) else colors.surfaceDim

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg, RoundedCornerShape(8.dp))
            .border(1.dp, colors.outline.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(CodeForgeSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isUser) "You" else (message.badgeLabel ?: "Assistant"),
                color = if (isUser) colors.primary else colors.secondary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (message.includedFiles.isNotEmpty()) {
                    Text(
                        text = "${message.includedFiles.size} file(s) included",
                        color = colors.primary,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable(onClick = onInspectFiles),
                    )
                }
                if (!isUser && message.content.isNotBlank() && !message.isStreaming) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy response",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { clipboard.setText(AnnotatedString(message.content)) },
                    )
                }
            }
        }

        if (message.thinkingContent.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Thinking: ${message.thinkingContent.take(300)}",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
            )
        }

        if (message.content.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            // Chunk very large responses by paragraph for smooth LazyColumn/Compose layout
            val paragraphs = remember(message.content) {
                message.content.chunked(2400)
            }
            for (chunk in paragraphs) {
                Text(
                    text = chunk,
                    color = colors.onSurface,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else if (message.isStreaming) {
            Spacer(Modifier.height(4.dp))
            Text("Streaming...", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }

        if (!message.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Error: ${message.errorMessage}",
                color = colors.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (message.degradedFeatures.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Mode notice: ${message.degradedFeatures.joinToString(", ")}",
                color = colors.warning,
                fontSize = 10.sp,
            )
        }

        message.usage?.let { u ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Tokens: ${u.promptTokens} in / ${u.completionTokens} out (${u.totalTokens} total)",
                color = colors.onSurfaceVariant,
                fontSize = 10.sp,
            )
        }

        message.patchProposal?.let { proposal ->
            Spacer(Modifier.height(CodeForgeSpacing.xs))
            PatchDiffReviewCard(
                proposal = proposal,
                lastUndoSnapshot = lastUndoSnapshot,
                staleMessage = stalePatchMessage,
                onToggleHunk = onTogglePatchHunk,
                onApplyProposal = onApplyPatch,
                onRejectProposal = onRejectPatch,
                onUndoSnapshot = onUndoPatch,
            )
        }
    }
}
