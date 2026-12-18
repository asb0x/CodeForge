package io.codeforge.android.feature.aireview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.storage.ProjectRoot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiReviewScreen(
    projectRoot: ProjectRoot?,
    activeTab: EditorTabState?,
    selectedText: String?,
    preferTermux: Boolean,
    onBack: () -> Unit,
    viewModel: AiReviewViewModel = hiltViewModel(),
) {
    val colors = CodeForgeTheme.colors
    val state by viewModel.uiState.collectAsState()
    val provider = state.workspaceSettings.activeProvider

    state.pendingCloudConsentProvider?.let { cloudProvider ->
        AlertDialog(
            onDismissRequest = viewModel::dismissCloudConsent,
            title = { Text("Cloud AI Privacy Consent") },
            text = {
                Text(
                    "Allow sending sanitized code or Git diffs to '${cloudProvider.name}' for review/test generation?",
                )
            },
            confirmButton = {
                Button(onClick = viewModel::confirmCloudConsent) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissCloudConsent) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("AI Review & Tests", color = colors.onSurface)
                        Spacer(Modifier.width(8.dp))
                        val isCloud = provider?.mode == AiProviderMode.CLOUD
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isCloud) colors.warning.copy(alpha = 0.2f) else colors.success.copy(alpha = 0.2f),
                        ) {
                            Text(
                                text = if (isCloud) "CLOUD · ${provider?.name}" else "LOCAL",
                                color = if (isCloud) colors.warning else colors.success,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.onSurface)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surfaceDim),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(CodeForgeSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.xs),
            ) {
                Button(
                    onClick = { viewModel.startReview(projectRoot, activeTab, preferGitDiff = true) },
                    enabled = !state.isBusy && (projectRoot != null || activeTab != null),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Review Diff", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { viewModel.startReview(projectRoot, activeTab, preferGitDiff = false) },
                    enabled = !state.isBusy && activeTab != null,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Review File", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { activeTab?.let { viewModel.generateTests(it, selectedText) } },
                    enabled = !state.isBusy && activeTab != null,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Gen Tests", maxLines = 1)
                }
            }

            if (state.isBusy) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = viewModel::cancelActive) {
                    Text("Stop")
                }
            }

            Spacer(Modifier.height(CodeForgeSpacing.sm))
            HorizontalDivider(color = colors.outline)

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.md),
            ) {
                state.reviewOutcome?.let { outcome ->
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = CodeForgeSpacing.sm)
                                .background(colors.surfaceDim, RoundedCornerShape(8.dp))
                                .border(1.dp, colors.outline, RoundedCornerShape(8.dp))
                                .padding(CodeForgeSpacing.md),
                        ) {
                            Text(
                                text = "Review Report (Static alerts: ${outcome.staticFindingsCount})",
                                color = colors.primary,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = outcome.markdownReport,
                                color = colors.onSurface,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            outcome.errorMessage?.let { err ->
                                Spacer(Modifier.height(6.dp))
                                Text("Error: $err", color = colors.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                state.generatedTests?.let { gen ->
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surfaceDim, RoundedCornerShape(8.dp))
                                .border(1.dp, colors.outline, RoundedCornerShape(8.dp))
                                .padding(CodeForgeSpacing.md),
                        ) {
                            Text(
                                text = "Generated Tests: ${gen.testRelativePath}",
                                color = colors.secondary,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                            val cov = gen.coverageReport
                            Text(
                                text = "Heuristic coverage: ${cov.estimatedPercent}% (${cov.coveredFunctions.size}/${cov.totalFunctions} functions). ${cov.disclaimer}",
                                color = colors.warning,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (cov.uncoveredFunctions.isNotEmpty()) {
                                Text(
                                    text = "Uncovered symbols: ${cov.uncoveredFunctions.joinToString(", ")}",
                                    color = colors.onSurfaceVariant,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                )
                            }
                            if (gen.testCode.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = gen.testCode,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = colors.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.background, RoundedCornerShape(6.dp))
                                        .horizontalScroll(rememberScrollState())
                                        .padding(8.dp),
                                )
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        activeTab?.let {
                                            viewModel.saveAndRunGeneratedTests(projectRoot, it, preferTermux)
                                        }
                                    },
                                    enabled = !state.isBusy && activeTab != null,
                                ) {
                                    Text("Save Test File & Run")
                                }
                            }
                            gen.runOutput?.let { out ->
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "Runner exit=${gen.runExitCode ?: "?"}\n$out",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = if (gen.runExitCode == 0) colors.success else colors.error,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.background, RoundedCornerShape(6.dp))
                                        .padding(8.dp),
                                )
                            }
                            gen.errorMessage?.let { err ->
                                Spacer(Modifier.height(6.dp))
                                Text("Error: $err", color = colors.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
