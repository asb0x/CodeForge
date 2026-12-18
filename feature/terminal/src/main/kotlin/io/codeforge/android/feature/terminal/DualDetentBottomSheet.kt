package io.codeforge.android.feature.terminal

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily
import io.codeforge.android.core.runtime.ParsedProblemLocation
import io.codeforge.android.core.runtime.StagedFileChange
import io.codeforge.android.core.runtime.TermuxRunner
import io.codeforge.android.core.runtime.TermuxStatus
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class SheetDetent { COLLAPSED, PEEK, EXPANDED }

enum class TerminalTab(val label: String) {
    TERMINAL("Terminal"),
    OUTPUT("Output"),
    PROBLEMS("Problems"),
    PREVIEW("Preview"),
}

data class TerminalLineItem(
    val id: Long,
    val styled: AnnotatedString,
    val isStderr: Boolean,
    val problemLocation: ParsedProblemLocation? = null,
)

/**
 * Dual-detent non-modal bottom sheet (`Peek = 38%`, `Expanded = 88%`) backed by Compose
 * `AnchoredDraggableState`. Keeps the editor viewport interactive above the sheet when at peek.
 */
@Composable
fun DualDetentBottomSheet(
    detent: SheetDetent,
    onDetentChanged: (SheetDetent) -> Unit,
    activeTab: TerminalTab,
    onTabSelected: (TerminalTab) -> Unit,
    lines: List<TerminalLineItem>,
    problems: List<ParsedProblemLocation>,
    lastRunSummary: String,
    lastExitCode: Int?,
    stagedChanges: List<StagedFileChange>,
    termuxStatus: TermuxStatus,
    useTermuxSession: Boolean,
    onToggleTermuxSession: (Boolean) -> Unit,
    previewUrl: String?,
    onSendStdin: (String) -> Unit,
    onClearOutput: () -> Unit,
    onJumpToProblem: (ParsedProblemLocation) -> Unit,
    onSyncStagedChanges: () -> Unit,
    onDiscardStagedChanges: () -> Unit,
    modifier: Modifier = Modifier,
    onFixWithAi: (() -> Unit)? = null,
) {
    if (detent == SheetDetent.COLLAPSED) return

    val colors = CodeForgeTheme.colors
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val totalHeightPx = with(density) { maxHeight.toPx() }
        val peekOffsetPx = (totalHeightPx * 0.62f).coerceAtLeast(0f) // 38% visible
        val expandedOffsetPx = (totalHeightPx * 0.12f).coerceAtLeast(0f) // 88% visible

        val anchors = remember(totalHeightPx) {
            DraggableAnchors<SheetDetent> {
                SheetDetent.EXPANDED at expandedOffsetPx
                SheetDetent.PEEK at peekOffsetPx
            }
        }
        val dragState = remember {
            AnchoredDraggableState(
                initialValue = if (detent == SheetDetent.EXPANDED) SheetDetent.EXPANDED else SheetDetent.PEEK,
            )
        }
        val flingBehavior = AnchoredDraggableDefaults.flingBehavior(dragState)

        LaunchedEffect(anchors) {
            val target = if (detent == SheetDetent.EXPANDED) SheetDetent.EXPANDED else SheetDetent.PEEK
            dragState.updateAnchors(anchors, target)
        }

        LaunchedEffect(detent, anchors) {
            val target = if (detent == SheetDetent.EXPANDED) SheetDetent.EXPANDED else SheetDetent.PEEK
            if (dragState.currentValue != target && anchors.hasPositionFor(target)) {
                dragState.animateTo(target)
            }
        }

        LaunchedEffect(dragState.settledValue) {
            if (dragState.settledValue != detent) {
                onDetentChanged(dragState.settledValue)
            }
        }

        val currentOffsetPx = runCatching { dragState.requireOffset() }.getOrDefault(peekOffsetPx)
        val visibleHeightDp = with(density) { (totalHeightPx - currentOffsetPx).coerceAtLeast(120f).toDp() }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(visibleHeightDp)
                .offset { IntOffset(0, currentOffsetPx.roundToInt()) }
                .navigationBarsPadding()
                .border(1.dp, colors.outline, RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)),
            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
            color = colors.surfaceDim,
            tonalElevation = 4.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Drag handle + tabs header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .anchoredDraggable(dragState, Orientation.Vertical, flingBehavior = flingBehavior)
                        .background(colors.surface),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = CodeForgeSpacing.sm, bottom = CodeForgeSpacing.xs),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .background(colors.outline, RoundedCornerShape(2.dp)),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = CodeForgeSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val visibleTabs = remember(previewUrl) {
                            if (previewUrl != null) {
                                TerminalTab.entries
                            } else {
                                listOf(TerminalTab.TERMINAL, TerminalTab.OUTPUT, TerminalTab.PROBLEMS)
                            }
                        }
                        visibleTabs.forEach { tab ->
                            val selected = tab == activeTab
                            val badge = when (tab) {
                                TerminalTab.PROBLEMS -> if (problems.isNotEmpty()) " (${problems.size})" else ""
                                else -> ""
                            }
                            Box(
                                modifier = Modifier
                                    .clickable { onTabSelected(tab) }
                                    .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.sm),
                            ) {
                                Text(
                                    text = "${tab.label}$badge",
                                    color = if (selected) colors.primary else colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        IconButton(
                            onClick = onClearOutput,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "Clear terminal output",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                scope.launch {
                                    onDetentChanged(SheetDetent.COLLAPSED)
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close bottom sheet",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    HorizontalDivider(color = colors.outline)
                }

                when (activeTab) {
                    TerminalTab.TERMINAL -> TerminalTabContent(
                        lines = lines,
                        termuxStatus = termuxStatus,
                        useTermuxSession = useTermuxSession,
                        onToggleTermuxSession = onToggleTermuxSession,
                        onSendStdin = onSendStdin,
                        onJumpToProblem = onJumpToProblem,
                        onFixWithAi = onFixWithAi,
                        modifier = Modifier.weight(1f),
                    )
                    TerminalTab.OUTPUT -> OutputTabContent(
                        lastRunSummary = lastRunSummary,
                        lastExitCode = lastExitCode,
                        stagedChanges = stagedChanges,
                        onSyncStagedChanges = onSyncStagedChanges,
                        onDiscardStagedChanges = onDiscardStagedChanges,
                        modifier = Modifier.weight(1f),
                    )
                    TerminalTab.PROBLEMS -> ProblemsTabContent(
                        problems = problems,
                        onJumpToProblem = onJumpToProblem,
                        onFixWithAi = onFixWithAi,
                        modifier = Modifier.weight(1f),
                    )
                    TerminalTab.PREVIEW -> WebPreviewTabContent(
                        url = previewUrl,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalTabContent(
    lines: List<TerminalLineItem>,
    termuxStatus: TermuxStatus,
    useTermuxSession: Boolean,
    onToggleTermuxSession: (Boolean) -> Unit,
    onSendStdin: (String) -> Unit,
    onJumpToProblem: (ParsedProblemLocation) -> Unit,
    onFixWithAi: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors
    val listState = rememberLazyListState()
    var stdinText by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Session mode strip (Local Native vs External Termux)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.background)
                .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (useTermuxSession) "External: Termux" else "Local Sandbox",
                    color = if (useTermuxSession) colors.secondary else colors.success,
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
                Text(
                    text = if (useTermuxSession) "Switch to Local" else if (termuxStatus.isInstalled) "Use Termux" else "Termux Setup",
                    color = colors.primary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { onToggleTermuxSession(!useTermuxSession) },
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm),
            ) {
                if (onFixWithAi != null && lines.any { it.isStderr || it.problemLocation != null }) {
                    Row(
                        modifier = Modifier
                            .background(colors.primary.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                            .clickable(onClick = onFixWithAi)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Diagnose and fix error with AI",
                            tint = colors.primary,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Fix AI", color = colors.primary, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(TermuxRunner.INSTALL_TOOLCHAIN_SNIPPET))
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy Termux toolchain install command",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Copy pkg cmd",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        HorizontalDivider(color = colors.outline)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.xs),
        ) {
            items(lines, key = { it.id }) { line ->
                val loc = line.problemLocation
                Text(
                    text = line.styled,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    textDecoration = if (loc != null) TextDecoration.Underline else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { mod ->
                            if (loc != null) mod.clickable { onJumpToProblem(loc) } else mod
                        }
                        .padding(vertical = 1.dp),
                )
            }
        }

        HorizontalDivider(color = colors.outline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = ">",
                color = colors.primary,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 13.sp,
            )
            Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
            Box(modifier = Modifier.weight(1f)) {
                if (stdinText.isEmpty()) {
                    Text(
                        text = "Send stdin line…",
                        color = colors.onSurfaceVariant,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                    )
                }
                BasicTextField(
                    value = stdinText,
                    onValueChange = { stdinText = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = colors.onSurface,
                        fontFamily = JetBrainsMonoFontFamily,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (stdinText.isNotEmpty()) {
                                onSendStdin(stdinText)
                                stdinText = ""
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            IconButton(
                onClick = {
                    if (stdinText.isNotEmpty()) {
                        onSendStdin(stdinText)
                        stdinText = ""
                    }
                },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send input",
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun OutputTabContent(
    lastRunSummary: String,
    lastExitCode: Int?,
    stagedChanges: List<StagedFileChange>,
    onSyncStagedChanges: () -> Unit,
    onDiscardStagedChanges: () -> Unit,
    modifier: Modifier = Modifier,
    onFixWithAi: (() -> Unit)? = null,
) {
    val colors = CodeForgeTheme.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(CodeForgeSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.md),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm),
        ) {
            Text(
                text = lastRunSummary.ifBlank { "No executions yet. Tap Run to execute the active file." },
                color = colors.onSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (lastExitCode != null) {
                Text(
                    text = "exit $lastExitCode",
                    color = if (lastExitCode == 0) colors.success else colors.error,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        if (stagedChanges.isNotEmpty()) {
            Surface(
                color = colors.surface,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, colors.warning, RoundedCornerShape(8.dp)),
            ) {
                Column(modifier = Modifier.padding(CodeForgeSpacing.md)) {
                    Text(
                        text = "${stagedChanges.size} generated/modified file(s) in SAF staging",
                        color = colors.warning,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(modifier = Modifier.height(CodeForgeSpacing.xs))
                    stagedChanges.take(6).forEach { change ->
                        Text(
                            text = "${if (change.isNew) "+ " else "~ "}${change.relativePath}",
                            color = colors.onSurface,
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(modifier = Modifier.height(CodeForgeSpacing.sm))
                    Row(horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm)) {
                        Button(
                            onClick = onSyncStagedChanges,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                        ) {
                            Text("Sync Back", color = colors.background)
                        }
                        OutlinedButton(onClick = onDiscardStagedChanges) {
                            Text("Discard", color = colors.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProblemsTabContent(
    problems: List<ParsedProblemLocation>,
    onJumpToProblem: (ParsedProblemLocation) -> Unit,
    onFixWithAi: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors
    if (problems.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No problems detected.",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }
    Column(modifier = modifier.fillMaxSize()) {
        if (onFixWithAi != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .padding(horizontal = CodeForgeSpacing.md, vertical = 6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(onClick = onFixWithAi) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Diagnose & Fix with AI", style = MaterialTheme.typography.labelSmall)
                }
            }
            HorizontalDivider(color = colors.outline)
        }
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(CodeForgeSpacing.sm),
        ) {
        items(problems) { problem ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onJumpToProblem(problem) }
                    .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (problem.isError) "ERR" else "WRN",
                    color = if (problem.isError) colors.error else colors.warning,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(modifier = Modifier.width(CodeForgeSpacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = problem.message,
                        color = colors.onSurface,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${problem.filePath}:${problem.line}:${problem.column}",
                        color = colors.onSurfaceVariant,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebPreviewTabContent(
    url: String?,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    if (url == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Start preview from an HTML file.", color = colors.onSurfaceVariant)
        }
        return
    }
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.background)
                .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = url,
                color = colors.onSurfaceVariant,
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { webViewRef?.reload() },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reload web preview",
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val host = request?.url?.host
                            return host != "127.0.0.1" && host != "localhost"
                        }
                    }
                    loadUrl(url)
                    webViewRef = this
                }
            },
            update = { view ->
                if (view.url != url) view.loadUrl(url)
            },
        )
    }
}
