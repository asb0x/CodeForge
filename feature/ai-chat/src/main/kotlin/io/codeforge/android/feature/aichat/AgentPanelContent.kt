package io.codeforge.android.feature.aichat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.codeforge.android.core.aiactions.agent.AgentPhase
import io.codeforge.android.core.aiactions.agent.AgentRunState
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

@Composable
fun AgentPanelContent(
    agentState: AgentRunState,
    maxIterations: Int,
    onMaxIterationsChange: (Int) -> Unit,
    onStartGoal: (String) -> Unit,
    onStopAgent: () -> Unit,
    onApprovePatch: (Boolean) -> Unit,
    onApproveCommand: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors
    var goalInput by remember { mutableStateOf("") }
    val isRunning = agentState.phase in setOf(
        AgentPhase.UNDERSTANDING,
        AgentPhase.PLANNING,
        AgentPhase.EXECUTING,
        AgentPhase.AWAITING_PATCH_APPROVAL,
        AgentPhase.AWAITING_COMMAND_APPROVAL,
        AgentPhase.VERIFYING,
    )

    agentState.pendingCommand?.let { pending ->
        AlertDialog(
            onDismissRequest = { onApproveCommand(false) },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pending.isDestructive) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = colors.error)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(if (pending.isDestructive) "Destructive Command Approval" else "Command Approval Required")
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The AI agent requests permission to run:")
                    Text(
                        text = pending.exactCommand,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        color = if (pending.isDestructive) colors.error else colors.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.background, RoundedCornerShape(6.dp))
                            .padding(8.dp),
                    )
                    for (reason in pending.reasons) {
                        Text("• $reason", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onApproveCommand(true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (pending.isDestructive) colors.error else colors.primary,
                    ),
                ) { Text("Run Exact Command") }
            },
            dismissButton = {
                TextButton(onClick = { onApproveCommand(false) }) { Text("Deny") }
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Limits header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.background)
                .padding(horizontal = CodeForgeSpacing.sm, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Phase: ${agentState.phase.name} · Iter ${agentState.iteration}/${agentState.maxIterations}",
                    color = colors.secondary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Tokens: ${agentState.usedTokens}/${agentState.maxTotalTokens}",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Max steps: $maxIterations",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.width(8.dp))
                Slider(
                    value = maxIterations.toFloat(),
                    onValueChange = { onMaxIterationsChange(it.roundToInt()) },
                    valueRange = 1f..15f,
                    steps = 13,
                    enabled = !isRunning,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        HorizontalDivider(color = colors.outline)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(CodeForgeSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.xs),
        ) {
            if (agentState.planSteps.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceDim, RoundedCornerShape(8.dp))
                            .border(1.dp, colors.outline.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(CodeForgeSpacing.sm),
                    ) {
                        Text("Agent Plan", color = colors.primary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        agentState.planSteps.forEachIndexed { idx, step ->
                            Text("${idx + 1}. $step", color = colors.onSurface, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            agentState.pendingPatch?.let { pending ->
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.warning.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                            .border(1.dp, colors.warning, RoundedCornerShape(8.dp))
                            .padding(CodeForgeSpacing.sm),
                    ) {
                        Text(
                            text = "Patch Approval Required: ${pending.relativePath}",
                            color = colors.warning,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = pending.unifiedDiffText.take(2500),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onApprovePatch(true) }, modifier = Modifier.weight(1f)) {
                                Text("Approve & Apply")
                            }
                            OutlinedButton(onClick = { onApprovePatch(false) }) {
                                Text("Reject")
                            }
                        }
                    }
                }
            }

            items(agentState.activityLog, key = { it.id }) { entry ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceDim, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "[Iter ${entry.iteration}] ${entry.title}",
                        color = colors.primary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (entry.detail.isNotBlank()) {
                        Text(
                            text = entry.detail,
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                        )
                    }
                }
            }

            agentState.finalSummary?.let { summary ->
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.success.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                            .padding(CodeForgeSpacing.sm),
                    ) {
                        Text("Summary", color = colors.success, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(summary, color = colors.onSurface, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            agentState.errorMessage?.let { err ->
                item {
                    Text("Error: $err", color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        HorizontalDivider(color = colors.outline)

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
                if (goalInput.isEmpty()) {
                    Text(
                        text = "Give the agent an engineering goal...",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                BasicTextField(
                    value = goalInput,
                    onValueChange = { goalInput = it },
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(6.dp))
            if (isRunning) {
                IconButton(
                    onClick = onStopAgent,
                    modifier = Modifier
                        .size(38.dp)
                        .background(colors.error.copy(alpha = 0.2f), RoundedCornerShape(8.dp)),
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop AI agent", tint = colors.error)
                }
            } else {
                IconButton(
                    onClick = {
                        val g = goalInput.trim()
                        if (g.isNotEmpty()) {
                            goalInput = ""
                            onStartGoal(g)
                        }
                    },
                    enabled = goalInput.isNotBlank(),
                    modifier = Modifier
                        .size(38.dp)
                        .background(colors.primary.copy(alpha = 0.2f), RoundedCornerShape(8.dp)),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Start AI agent", tint = colors.primary)
                }
            }
        }
    }
}
