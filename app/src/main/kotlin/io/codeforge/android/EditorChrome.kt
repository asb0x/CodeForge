package io.codeforge.android

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.codeforge.android.core.designsystem.CodeForgeMotion
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.editor.SmartSymbolRailCatalog
import io.codeforge.android.core.editor.SymbolRailKey
import io.codeforge.android.core.storage.CodeLanguage
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Slim 38 dp TopContextBar: drawer toggle, breadcrumb segments, modified dot, Git branch pill,
 * terminal toggle, settings, and `⌘K` palette button.
 */
@Composable
fun TopContextBar(
    projectName: String,
    activeTab: EditorTabState?,
    gitBranch: String,
    onOpenDrawer: () -> Unit,
    onBreadcrumbClick: () -> Unit,
    onBranchClick: () -> Unit,
    onToggleTerminal: () -> Unit,
    onToggleAiPanel: () -> Unit,
    onOpenPalette: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(CodeForgeSpacing.topBarHeight)
            .background(colors.surfaceDim)
            .padding(horizontal = CodeForgeSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Menu,
                contentDescription = "Open project drawer",
                tint = colors.onSurface,
                modifier = Modifier.size(18.dp),
            )
        }

        // Breadcrumb: project / src / main.py
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onBreadcrumbClick)
                .padding(horizontal = CodeForgeSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val breadcrumb = buildString {
                append(projectName.ifBlank { "CodeForge" })
                if (activeTab != null && activeTab.relativePath.isNotBlank()) {
                    append(" / ")
                    append(activeTab.relativePath.replace("/", " / "))
                }
            }
            Text(
                text = breadcrumb,
                color = colors.onSurface,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (activeTab?.isDirty == true) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.warning)
                        .semantics { contentDescription = "Unsaved changes" },
                )
            }
        }

        // Git branch pill
        if (gitBranch.isNotBlank() && gitBranch != "—") {
            Surface(
                color = colors.surface,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .clickable(onClick = onBranchClick)
                    .padding(horizontal = 2.dp),
            ) {
                Text(
                    text = gitBranch,
                    color = colors.secondary,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }

        IconButton(onClick = onToggleAiPanel, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = "Toggle AI workspace",
                tint = colors.primary,
                modifier = Modifier.size(16.dp),
            )
        }

        IconButton(onClick = onToggleTerminal, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Default.Terminal,
                contentDescription = "Toggle terminal sheet",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }

        Surface(
            color = colors.surface,
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .clickable(onClick = onOpenPalette)
                .padding(horizontal = 2.dp),
        ) {
            Text(
                text = "⌘K",
                color = colors.primary,
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        IconButton(onClick = onOpenSettings, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = "Settings",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * 28 dp open-files strip shown only when more than 1 file is open (§4.1).
 */
@Composable
fun OpenFilesTabStrip(
    tabs: List<EditorTabState>,
    activeUri: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.size <= 1) return

    val colors = CodeForgeTheme.colors
    val scroll = rememberScrollState()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(CodeForgeSpacing.tabStripHeight)
            .background(colors.background)
            .horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val selected = tab.uriString == activeUri
            Row(
                modifier = Modifier
                    .background(if (selected) colors.surface else colors.surfaceDim)
                    .clickable { onSelectTab(tab.uriString) }
                    .padding(start = CodeForgeSpacing.md, end = CodeForgeSpacing.xs)
                    .height(CodeForgeSpacing.tabStripHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tab.fileName,
                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
                if (tab.isDirty) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Box(Modifier.size(5.dp).clip(CircleShape).background(colors.warning))
                }
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close ${tab.fileName}",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable { onCloseTab(tab.uriString) },
                )
            }
        }
    }
}

@Composable
fun FindReplaceBar(
    visible: Boolean,
    onSearch: (query: String, regex: Boolean) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onReplace: (String) -> Unit,
    onReplaceAll: (String) -> Unit,
    onClose: () -> Unit,
) {
    if (!visible) return
    val colors = CodeForgeTheme.colors
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(colors.background, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                if (query.isEmpty()) {
                    Text("Find…", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                }
                BasicTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        onSearch(it, useRegex)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.labelSmall.copy(
                        color = colors.onSurface,
                        fontFamily = JetBrainsMonoFontFamily,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                text = ".*",
                color = if (useRegex) colors.primary else colors.onSurfaceVariant,
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .clickable {
                        useRegex = !useRegex
                        onSearch(query, useRegex)
                    }
                    .padding(4.dp),
            )
            IconButton(onClick = onPrevious, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match", tint = colors.onSurface, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onNext, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match", tint = colors.onSurface, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close find", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(colors.background, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                if (replacement.isEmpty()) {
                    Text("Replace…", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                }
                BasicTextField(
                    value = replacement,
                    onValueChange = { replacement = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.labelSmall.copy(
                        color = colors.onSurface,
                        fontFamily = JetBrainsMonoFontFamily,
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                text = "One",
                color = colors.primary,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.clickable { onReplace(replacement) }.padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Text(
                text = "All",
                color = colors.primary,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.clickable { onReplaceAll(replacement) }.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
    HorizontalDivider(color = colors.outline)
}

/**
 * 42 dp Smart Symbol Rail anchored above the IME. Keys adapt to the active language, maintain
 * >= 48 dp effective hit targets, and support horizontal swipe-to-move-cursor with haptic line ticks.
 */
@Composable
fun SmartSymbolRail(
    language: CodeLanguage,
    onInsertKey: (SymbolRailKey) -> Unit,
    onMoveCursor: (colDelta: Int, lineDelta: Int) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors
    val keys = remember(language) { SmartSymbolRailCatalog.keysFor(language) }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    var accDxDp by remember { mutableFloatStateOf(0f) }
    var accDyDp by remember { mutableFloatStateOf(0f) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .imePadding(),
        color = colors.surfaceDim,
    ) {
        Column {
            HorizontalDivider(color = colors.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CodeForgeSpacing.symbolRailHeight)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                accDxDp = 0f
                                accDyDp = 0f
                            },
                            onDragEnd = {
                                accDxDp = 0f
                                accDyDp = 0f
                            },
                            onDragCancel = {
                                accDxDp = 0f
                                accDyDp = 0f
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            val dxDp = with(density) { dragAmount.x.toDp().value }
                            val dyDp = with(density) { dragAmount.y.toDp().value }
                            accDxDp += dxDp
                            accDyDp += dyDp
                            val result = SmartSymbolRailCatalog.computeSwipeCursorDelta(
                                accumulatedDxDp = accDxDp,
                                accumulatedDyDp = accDyDp,
                            )
                            accDxDp = result.remainderDxDp
                            accDyDp = result.remainderDyDp
                            if (result.columnDelta != 0 || result.lineDelta != 0) {
                                val crossedLine = onMoveCursor(result.columnDelta, result.lineDelta)
                                if (crossedLine) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }
                    }
                    .horizontalScroll(scroll)
                    .padding(horizontal = CodeForgeSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                keys.forEach { key ->
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 38.dp, minHeight = 34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.surface)
                            .clickable(role = Role.Button) { onInsertKey(key) }
                            .semantics { contentDescription = key.contentDescription }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = key.label,
                            color = colors.onSurface,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Floating Run Pill anchored above the Symbol Rail, draggable-snapped to left or right corner.
 */
@Composable
fun FloatingRunPill(
    visible: Boolean,
    phase: RunPillPhase,
    elapsedMs: Long,
    isHtmlPreview: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val colors = CodeForgeTheme.colors
    val reducedMotion = CodeForgeTheme.reducedMotion
    var alignedEnd by remember { mutableStateOf(true) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }

    val targetColor = when (phase) {
        RunPillPhase.IDLE -> colors.primary
        RunPillPhase.RUNNING -> colors.warning
        RunPillPhase.SUCCESS -> colors.success
        RunPillPhase.ERROR -> colors.error
    }
    val pillColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = CodeForgeMotion.shortTween(reducedMotion),
        label = "RunPillColor",
    )

    val label = when (phase) {
        RunPillPhase.RUNNING -> String.format(Locale.US, "Stop · %.2fs", elapsedMs / 1000.0)
        RunPillPhase.SUCCESS -> if (isHtmlPreview) "Serving" else "Done"
        RunPillPhase.ERROR -> "Failed"
        RunPillPhase.IDLE -> if (isHtmlPreview) "Preview" else "Run"
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CodeForgeSpacing.lg, vertical = CodeForgeSpacing.md),
        contentAlignment = if (alignedEnd) Alignment.BottomEnd else Alignment.BottomStart,
    ) {
        Surface(
            color = pillColor,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 6.dp,
            modifier = Modifier
                .offset { IntOffset(dragOffsetX.roundToInt(), 0) }
                .pointerInput(alignedEnd) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (alignedEnd && dragOffsetX < -120f) {
                                alignedEnd = false
                            } else if (!alignedEnd && dragOffsetX > 120f) {
                                alignedEnd = true
                            }
                            dragOffsetX = 0f
                        },
                        onDragCancel = { dragOffsetX = 0f },
                    ) { change, dragAmount ->
                        change.consume()
                        dragOffsetX += dragAmount
                    }
                }
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = if (phase == RunPillPhase.RUNNING) "Stop running code" else "Run active file" },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (phase == RunPillPhase.RUNNING) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = colors.background,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    color = colors.background,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
