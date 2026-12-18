package io.codeforge.android.feature.aisettings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.security.EndpointValidation
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily
import io.codeforge.android.core.storage.ProjectRoot

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiSettingsScreen(
    projectRoot: ProjectRoot?,
    onBack: () -> Unit,
    viewModel: AiSettingsViewModel = hiltViewModel(),
) {
    val colors = CodeForgeTheme.colors
    val state by viewModel.uiState.collectAsState()
    val active = state.settings.activeProvider

    LaunchedEffect(projectRoot) {
        viewModel.bindProject(projectRoot)
    }

    var endpointDraft by remember(active?.id) { mutableStateOf(active?.endpoint.orEmpty()) }
    var modelDraft by remember(active?.id) { mutableStateOf(active?.defaultModelId.orEmpty()) }
    var apiKeyDraft by remember(active?.id) { mutableStateOf("") }
    var providerMenuOpen by remember { mutableStateOf(false) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newEndpoint by remember { mutableStateOf("http://127.0.0.1:1234/v1") }
    var newModel by remember { mutableStateOf("local-model") }
    var newType by remember { mutableStateOf(AiProviderType.OPENAI_COMPATIBLE) }
    var newMode by remember { mutableStateOf(AiProviderMode.LOCAL_NETWORK) }

    if (showAddProviderDialog) {
        AlertDialog(
            onDismissRequest = { showAddProviderDialog = false },
            title = { Text("Add Custom Provider") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Display Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newEndpoint,
                        onValueChange = { newEndpoint = it },
                        label = { Text("Endpoint URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newModel,
                        onValueChange = { newModel = it },
                        label = { Text("Default Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            AiProviderType.OPENAI_COMPATIBLE to "OpenAI-Compat",
                            AiProviderType.OLLAMA to "Ollama",
                            AiProviderType.ANTHROPIC to "Anthropic",
                            AiProviderType.GEMINI to "Gemini",
                        ).forEach { (type, label) ->
                            AssistChip(
                                onClick = { newType = type },
                                label = { Text(if (newType == type) "✓ $label" else label, fontSize = 11.sp) },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(AiProviderMode.LOCAL_NETWORK to "Local", AiProviderMode.CLOUD to "Cloud").forEach { (mode, label) ->
                            AssistChip(
                                onClick = { newMode = mode },
                                label = { Text(if (newMode == mode) "✓ $label" else label, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addCustomProvider(newName, newType, newMode, newEndpoint, newModel)
                        newName = ""
                        showAddProviderDialog = false
                    },
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddProviderDialog = false }) { Text("Cancel") }
            },
        )
    }

    val projectKey = projectRoot?.rootUriString ?: "global"
    val existingRules = state.settings.projectPrivacyRules[projectKey] ?: ProjectPrivacyRules()
    var denyCsv by remember(projectKey, existingRules) { mutableStateOf(existingRules.extraDenyPatterns.joinToString(", ")) }
    var allowCsv by remember(projectKey, existingRules) { mutableStateOf(existingRules.explicitAllowPatterns.joinToString(", ")) }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text("AI Models & Privacy", color = colors.onSurface) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.onSurface)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surfaceDim),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(CodeForgeSpacing.md),
            verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.md),
        ) {
            item {
                Text("Active Provider", color = colors.primary, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceDim, RoundedCornerShape(8.dp))
                        .border(1.dp, colors.outline, RoundedCornerShape(8.dp))
                        .clickable { providerMenuOpen = true }
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = active?.let { "${it.name} (${it.mode.name})" } ?: "None",
                        color = colors.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("Change", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                    DropdownMenu(expanded = providerMenuOpen, onDismissRequest = { providerMenuOpen = false }) {
                        for (p in state.settings.providers) {
                            DropdownMenuItem(
                                text = { Text("${p.name} · ${p.mode.name}") },
                                onClick = {
                                    providerMenuOpen = false
                                    viewModel.selectProvider(p.id)
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showAddProviderDialog = true }) {
                        Text("+ Add Custom Provider")
                    }
                    if (active != null && active.id.startsWith("custom_")) {
                        OutlinedButton(onClick = { viewModel.deleteProvider(active.id) }) {
                            Text("Delete Provider")
                        }
                    }
                }
            }

            if (active != null) {
                item {
                    Text("Provider Configuration", color = colors.primary, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = endpointDraft,
                        onValueChange = { endpointDraft = it },
                        label = { Text("Endpoint URL") },
                        singleLine = true,
                        enabled = active.type != AiProviderType.ON_DEVICE,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    when (val v = state.endpointValidation) {
                        is EndpointValidation.Rejected -> Text(v.reason, color = colors.error, fontSize = 11.sp)
                        is EndpointValidation.Allowed -> if (v.isCleartextLocal && !v.warningMessage.isNullOrBlank()) {
                            Text(v.warningMessage ?: "", color = colors.warning, fontSize = 11.sp)
                        }
                        null -> Unit
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = modelDraft,
                        onValueChange = { modelDraft = it },
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (active.mode == AiProviderMode.CLOUD || active.type == AiProviderType.OPENAI_COMPATIBLE) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = apiKeyDraft,
                            onValueChange = { apiKeyDraft = it },
                            label = {
                                Text(if (state.hasStoredKeyForActive) "API Key (stored in Keystore — enter to replace)" else "API Key")
                            },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.saveProviderConfig(
                                    active.copy(endpoint = endpointDraft.trim(), defaultModelId = modelDraft.trim()),
                                    apiKeyDraft,
                                )
                                apiKeyDraft = ""
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Save") }
                        OutlinedButton(
                            onClick = {
                                viewModel.testConnection(
                                    active.copy(endpoint = endpointDraft.trim(), defaultModelId = modelDraft.trim()),
                                )
                            },
                            enabled = !state.isTestingConnection,
                        ) { Text("Test") }
                        OutlinedButton(
                            onClick = {
                                viewModel.refreshModels(
                                    active.copy(endpoint = endpointDraft.trim(), defaultModelId = modelDraft.trim()),
                                )
                            },
                            enabled = !state.isRefreshingModels,
                        ) { Text("Models") }
                    }

                    if (state.hasStoredKeyForActive) {
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(onClick = { viewModel.clearApiKey(active.id) }) {
                            Text("Clear Stored API Key")
                        }
                    }

                    state.connectionStatus?.let { status ->
                        Spacer(Modifier.height(6.dp))
                        Text(status, color = colors.secondary, style = MaterialTheme.typography.bodySmall)
                    }

                    if (state.availableModels.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (m in state.availableModels.take(15)) {
                                AssistChip(
                                    onClick = { modelDraft = m.id },
                                    label = { Text(m.id, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }

                state.capabilities?.let { caps ->
                    item {
                        HorizontalDivider(color = colors.outline)
                        Spacer(Modifier.height(8.dp))
                        Text("Capabilities & Device Resources", color = colors.primary, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Streaming=${caps.streaming} · Tools=${caps.toolCalling} · Vision=${caps.vision} · " +
                                "JSON=${caps.structuredOutput} · Embeddings=${caps.supportsEmbeddings} · MaxCtx=${caps.maxContextTokens}",
                            color = colors.onSurface,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                        )
                        state.resourceAssessment?.let { res ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Device RAM: ${res.snapshot.availableRamMb}/${res.snapshot.totalRamMb} MB free · " +
                                    "Storage: ${res.snapshot.availableStorageMb} MB free · Cores: ${res.snapshot.cpuCores}",
                                color = colors.onSurfaceVariant,
                                fontSize = 11.sp,
                            )
                            for (w in res.warnings) {
                                Text("⚠ $w", color = colors.warning, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            item {
                HorizontalDivider(color = colors.outline)
                Spacer(Modifier.height(8.dp))
                Text("Privacy & Security Controls", color = colors.primary, style = MaterialTheme.typography.titleSmall)
                ToggleRow(
                    label = "Cloud AI consent granted",
                    checked = state.settings.cloudConsentGranted,
                    onCheckedChange = viewModel::setCloudConsentGranted,
                )
                ToggleRow(
                    label = "Redact detected secrets before sending",
                    checked = state.settings.secretRedactionEnabled,
                    onCheckedChange = viewModel::setSecretRedactionEnabled,
                )
                ToggleRow(
                    label = "Opt-in diagnostic telemetry (default OFF)",
                    checked = state.settings.telemetryOptIn,
                    onCheckedChange = viewModel::setTelemetryOptIn,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = denyCsv,
                    onValueChange = { denyCsv = it },
                    label = { Text("Project extra deny globs (comma-separated)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = allowCsv,
                    onValueChange = { allowCsv = it },
                    label = { Text("Project explicit allow globs (overrides non-.git rules)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { viewModel.saveProjectPrivacyRules(projectKey, denyCsv, allowCsv) },
                ) { Text("Save Project Filter Rules") }
            }

            item {
                HorizontalDivider(color = colors.outline)
                Spacer(Modifier.height(8.dp))
                Text("Context Index", color = colors.primary, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Files indexed: ${state.indexStats.indexedFiles} · Chunks: ${state.indexStats.totalChunks} · " +
                        "Sensitive skipped: ${state.indexStats.skippedSensitiveFiles}",
                    color = colors.onSurface,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                )
                Text(
                    text = "State: ${state.indexingState::class.simpleName}",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.rebuildIndex(projectRoot) },
                        enabled = projectRoot != null,
                    ) { Text("Rebuild Index") }
                    OutlinedButton(
                        onClick = { viewModel.clearIndex(projectRoot) },
                        enabled = projectRoot != null,
                    ) { Text("Clear Index") }
                }
                Spacer(Modifier.height(CodeForgeSpacing.xl))
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = CodeForgeTheme.colors.onSurface, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
