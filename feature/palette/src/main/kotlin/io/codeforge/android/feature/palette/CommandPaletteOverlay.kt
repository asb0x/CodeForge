package io.codeforge.android.feature.palette

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily

sealed interface PaletteEntry {
    val title: String
    val subtitle: String
    val badge: String

    data class Command(
        val id: String,
        override val title: String,
        override val subtitle: String = "",
        val shortcut: String = "",
    ) : PaletteEntry {
        override val badge: String = shortcut.ifBlank { "CMD" }
    }

    data class FileItem(
        val uriString: String,
        override val title: String,
        override val subtitle: String,
    ) : PaletteEntry {
        override val badge: String = "FILE"
    }

    data class SymbolItem(
        val line: Int,
        override val title: String,
        override val subtitle: String,
    ) : PaletteEntry {
        override val badge: String = ":$line"
    }

    data class GoToLine(
        val line: Int,
    ) : PaletteEntry {
        override val title: String = "Go to line $line"
        override val subtitle: String = "Jump cursor in active file"
        override val badge: String = ":$line"
    }
}

/**
 * Bottom-anchored Command Palette (`⌘K`, two-finger tap, `Ctrl+P`, `Ctrl+Shift+P`).
 * Results stack upward from the input bar so the best match sits closest to the thumb.
 */
@Composable
fun CommandPaletteOverlay(
    visible: Boolean,
    initialPrefix: String = "",
    commands: List<PaletteEntry.Command>,
    files: List<PaletteEntry.FileItem>,
    symbols: List<PaletteEntry.SymbolItem>,
    onDismiss: () -> Unit,
    onSelectEntry: (PaletteEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return

    val colors = CodeForgeTheme.colors
    var query by remember(visible, initialPrefix) { mutableStateOf(initialPrefix) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(visible) {
        focusRequester.requestFocus()
    }

    val results = remember(query, commands, files, symbols) {
        val trimmed = query.trim()
        when {
            trimmed.startsWith(":") -> {
                val line = trimmed.removePrefix(":").trim().toIntOrNull()
                if (line != null && line > 0) listOf(PaletteEntry.GoToLine(line)) else emptyList()
            }
            trimmed.startsWith("@") -> {
                val sub = trimmed.removePrefix("@")
                FuzzyMatcher.rank(sub, symbols) { it.title }.map { it.item }
            }
            trimmed.startsWith(">") -> {
                val sub = trimmed.removePrefix(">")
                FuzzyMatcher.rank(sub, commands) { "${it.title} ${it.subtitle}" }.map { it.item }
            }
            else -> {
                val all: List<PaletteEntry> = commands + files + symbols
                FuzzyMatcher.rank(trimmed, all) { "${it.title} ${it.subtitle}" }
                    .take(30)
                    .map { it.item }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background.copy(alpha = 0.6f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .imePadding()
            .padding(CodeForgeSpacing.md),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .border(1.dp, colors.outline, RoundedCornerShape(12.dp)),
            shape = RoundedCornerShape(12.dp),
            color = colors.surface,
            tonalElevation = 8.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (results.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        reverseLayout = true,
                    ) {
                        itemsIndexed(results) { idx, entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectEntry(entry)
                                        onDismiss()
                                    }
                                    .background(
                                        if (idx == 0) colors.primary.copy(alpha = 0.14f) else colors.surface,
                                    )
                                    .padding(horizontal = CodeForgeSpacing.lg, vertical = CodeForgeSpacing.md),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        color = colors.onSurface,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (entry.subtitle.isNotBlank()) {
                                        Text(
                                            text = entry.subtitle,
                                            color = colors.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
                                Text(
                                    text = entry.badge,
                                    color = colors.primary,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outline)
                } else {
                    Text(
                        text = "No matches. Try >command, @symbol, :line, or filename.",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(CodeForgeSpacing.lg),
                    )
                    HorizontalDivider(color = colors.outline)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceDim)
                        .padding(horizontal = CodeForgeSpacing.lg, vertical = CodeForgeSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "⌘K",
                        color = colors.primary,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Spacer(modifier = Modifier.width(CodeForgeSpacing.md))
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Type command, file, @symbol, or :line…",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = colors.onSurface,
                                fontFamily = JetBrainsMonoFontFamily,
                            ),
                            cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    results.firstOrNull()?.let {
                                        onSelectEntry(it)
                                        onDismiss()
                                    }
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                        )
                    }
                }
            }
        }
    }
}
