package io.codeforge.android.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.CodeForgeThemeId
import io.codeforge.android.core.designsystem.colorsForTheme
import io.codeforge.android.core.runtime.RuntimeKind
import io.codeforge.android.core.runtime.RuntimeModuleStatus
import io.codeforge.android.core.runtime.TermuxRunner
import io.codeforge.android.core.runtime.TermuxStatus
import io.codeforge.android.core.storage.UserSettings
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    runtimeStatuses: List<RuntimeModuleStatus>,
    installProgressLabel: String?,
    termuxStatus: TermuxStatus,
    onBack: () -> Unit,
    onSelectTheme: (CodeForgeThemeId) -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onLigaturesChange: (Boolean) -> Unit,
    onTabWidthChange: (Int) -> Unit,
    onAutoSaveChange: (Boolean) -> Unit,
    onWordWrapChange: (Boolean) -> Unit,
    onPreferTermuxChange: (Boolean) -> Unit,
    onInstallRuntime: (RuntimeKind) -> Unit,
    onUninstallRuntime: (RuntimeKind) -> Unit,
    onSaveGitIdentity: (name: String, email: String, token: String) -> Unit,
    onOpenAiSettings: () -> Unit = {},
) {
    val colors = CodeForgeTheme.colors
    val clipboard = LocalClipboardManager.current
    var gitName by remember(settings.gitUserName) { mutableStateOf(settings.gitUserName) }
    var gitEmail by remember(settings.gitUserEmail) { mutableStateOf(settings.gitUserEmail) }
    var gitToken by remember { mutableStateOf("") }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text("Settings", color = colors.onSurface) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to editor",
                            tint = colors.onSurface,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surfaceDim),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = CodeForgeSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.md),
        ) {
            item {
                Spacer(modifier = Modifier.height(CodeForgeSpacing.sm))
                SectionTitle("Theme")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm),
                ) {
                    CodeForgeThemeId.entries.forEach { id ->
                        val preview = colorsForTheme(id)
                        val selected = settings.themeKey == id.storageKey
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onSelectTheme(id) }
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) colors.primary else colors.outline,
                                    shape = RoundedCornerShape(10.dp),
                                ),
                            shape = RoundedCornerShape(10.dp),
                            color = preview.surface,
                        ) {
                            Column(
                                modifier = Modifier.padding(CodeForgeSpacing.md),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(12.dp).clip(CircleShape).background(preview.background))
                                    Box(Modifier.size(12.dp).clip(CircleShape).background(preview.primary))
                                    Box(Modifier.size(12.dp).clip(CircleShape).background(preview.secondary))
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = id.displayName,
                                    color = preview.onSurface,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }

            item {
                HorizontalDivider(color = colors.outline)
                SectionTitle("Editor")
                Text(
                    text = "Font size: ${settings.editorFontSizeSp.roundToInt()} sp",
                    color = colors.onSurface,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = settings.editorFontSizeSp,
                    onValueChange = onFontSizeChange,
                    valueRange = 10f..24f,
                    steps = 13,
                )

                SettingSwitchRow("Font ligatures (JetBrains Mono)", settings.ligaturesEnabled, onLigaturesChange)
                SettingSwitchRow("Auto-save on switch & pause", settings.autoSaveEnabled, onAutoSaveChange)
                SettingSwitchRow("Word wrap", settings.wordWrapEnabled, onWordWrapChange)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Tab width", color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm)) {
                        listOf(2, 4, 8).forEach { w ->
                            val active = settings.tabWidth == w
                            OutlinedButton(onClick = { onTabWidthChange(w) }) {
                                Text(
                                    text = "$w",
                                    color = if (active) colors.primary else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            item {
                HorizontalDivider(color = colors.outline)
                SectionTitle("Language Runtimes")
                if (!installProgressLabel.isNullOrBlank()) {
                    Text(installProgressLabel, color = colors.primary, style = MaterialTheme.typography.labelMedium)
                }
                Column(verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm)) {
                    runtimeStatuses.forEach { st ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surface, RoundedCornerShape(8.dp))
                                .padding(CodeForgeSpacing.md),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(st.kind.displayName, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (st.isExecutablePresent) {
                                        "Ready (${st.binaryFile?.name})"
                                    } else if (st.isModuleInstalled) {
                                        "Module installed (binary missing)"
                                    } else {
                                        "Not installed"
                                    },
                                    color = if (st.isExecutablePresent) colors.success else colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            when {
                                st.isBundledInBase -> {
                                    Text(
                                        text = "Bundled",
                                        color = colors.success,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = CodeForgeSpacing.sm),
                                    )
                                }
                                st.isModuleInstalled -> {
                                    OutlinedButton(onClick = { onUninstallRuntime(st.kind) }) {
                                        Text("Remove")
                                    }
                                }
                                else -> {
                                    Button(onClick = { onInstallRuntime(st.kind) }) {
                                        Text("Install")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                HorizontalDivider(color = colors.outline)
                SectionTitle("Termux Integration (Tier 2)")
                val termuxLabel = when {
                    !termuxStatus.isInstalled -> "Not installed"
                    !termuxStatus.hasRunCommandPermission -> "Installed, missing RUN_COMMAND permission"
                    else -> "Ready (v${termuxStatus.versionName ?: "unknown"})"
                }
                Text("Status: $termuxLabel", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                SettingSwitchRow("Prefer Termux runner when available", settings.preferTermuxRunner, onPreferTermuxChange)
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(TermuxRunner.INSTALL_TOOLCHAIN_SNIPPET)) },
                ) {
                    Text("Copy Termux Toolchain Install Snippet")
                }
            }

            item {
                HorizontalDivider(color = colors.outline)
                SectionTitle("Git Identity & HTTPS Token")
                OutlinedTextField(
                    value = gitName,
                    onValueChange = { gitName = it },
                    label = { Text("Author Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(CodeForgeSpacing.xs))
                OutlinedTextField(
                    value = gitEmail,
                    onValueChange = { gitEmail = it },
                    label = { Text("Author Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(CodeForgeSpacing.xs))
                OutlinedTextField(
                    value = gitToken,
                    onValueChange = { gitToken = it },
                    label = { Text("Personal Access Token (Keystore-encrypted)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(CodeForgeSpacing.sm))
                Button(onClick = { onSaveGitIdentity(gitName, gitEmail, gitToken) }) {
                    Text("Save Git Credentials")
                }
            }

            item {
                HorizontalDivider(color = colors.outline)
                SectionTitle("AI Workspace")
                Text(
                    text = "Configure cloud/local AI providers, API keys (Keystore encrypted), privacy filters, and context index.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(CodeForgeSpacing.xs))
                OutlinedButton(onClick = onOpenAiSettings) {
                    Text("Configure AI Models & Privacy")
                }
            }

            item {
                HorizontalDivider(color = colors.outline)
                SectionTitle("Privacy")
                Text(
                    text = "CodeForge runs 100% offline with zero telemetry, zero analytics, and zero ads. " +
                        "Network access is used only when you explicitly invoke Git clone/pull/push, Play runtime " +
                        "downloads, or the local 127.0.0.1 preview server.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(CodeForgeSpacing.xl))
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        color = CodeForgeTheme.colors.primary,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(bottom = CodeForgeSpacing.xs),
    )
}

@Composable
private fun SettingSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = CodeForgeSpacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = CodeForgeTheme.colors.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
