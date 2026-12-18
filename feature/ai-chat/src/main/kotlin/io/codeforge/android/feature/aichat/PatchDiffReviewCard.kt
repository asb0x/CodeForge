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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.codeforge.android.core.aiactions.diff.DiffLineType
import io.codeforge.android.core.aiactions.diff.FilePatchProposal
import io.codeforge.android.core.aiactions.diff.PatchProposalStatus
import io.codeforge.android.core.aiactions.diff.UndoSnapshot
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily

@Composable
fun PatchDiffReviewCard(
    proposal: FilePatchProposal,
    lastUndoSnapshot: UndoSnapshot?,
    staleMessage: String?,
    onToggleHunk: (proposalId: String, hunkId: String) -> Unit,
    onApplyProposal: (FilePatchProposal) -> Unit,
    onRejectProposal: (String) -> Unit,
    onUndoSnapshot: (UndoSnapshot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors
    val acceptedCount = proposal.hunks.count { it.accepted }
    val addedLines = proposal.hunks.sumOf { h -> h.lines.count { it.type == DiffLineType.ADD } }
    val removedLines = proposal.hunks.sumOf { h -> h.lines.count { it.type == DiffLineType.REMOVE } }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, colors.outline, RoundedCornerShape(8.dp)),
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceDim,
    ) {
        Column(modifier = Modifier.padding(CodeForgeSpacing.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = proposal.relativePath,
                    color = colors.primary,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = JetBrainsMonoFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(CodeForgeSpacing.xs))
                Text(
                    text = "+$addedLines",
                    color = colors.success,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "-$removedLines",
                    color = colors.error,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(CodeForgeSpacing.xs))
                val statusColor = when (proposal.status) {
                    PatchProposalStatus.PENDING -> colors.warning
                    PatchProposalStatus.APPLIED -> colors.success
                    PatchProposalStatus.REJECTED -> colors.onSurfaceVariant
                    PatchProposalStatus.STALE -> colors.error
                }
                Text(
                    text = proposal.status.name,
                    color = statusColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (!staleMessage.isNullOrBlank()) {
                Spacer(Modifier.height(CodeForgeSpacing.xs))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.error.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                        .padding(CodeForgeSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = "Stale patch warning",
                        tint = colors.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = staleMessage,
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Spacer(Modifier.height(CodeForgeSpacing.xs))

            for (hunk in proposal.hunks) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .border(1.dp, colors.outline.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .background(colors.background, RoundedCornerShape(6.dp)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface)
                            .clickable(enabled = proposal.status == PatchProposalStatus.PENDING) {
                                onToggleHunk(proposal.id, hunk.id)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = hunk.accepted,
                            onCheckedChange = {
                                if (proposal.status == PatchProposalStatus.PENDING) {
                                    onToggleHunk(proposal.id, hunk.id)
                                }
                            },
                            enabled = proposal.status == PatchProposalStatus.PENDING,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = hunk.header,
                            color = colors.secondary,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 4.dp),
                    ) {
                        for (line in hunk.lines.take(80)) {
                            val bgColor = when (line.type) {
                                DiffLineType.ADD -> colors.success.copy(alpha = 0.16f)
                                DiffLineType.REMOVE -> colors.error.copy(alpha = 0.16f)
                                DiffLineType.CONTEXT -> Color.Transparent
                            }
                            val fgColor = when (line.type) {
                                DiffLineType.ADD -> colors.success
                                DiffLineType.REMOVE -> colors.error
                                DiffLineType.CONTEXT -> colors.onSurfaceVariant
                            }
                            val prefix = when (line.type) {
                                DiffLineType.ADD -> "+"
                                DiffLineType.REMOVE -> "-"
                                DiffLineType.CONTEXT -> " "
                            }
                            Text(
                                text = "$prefix ${line.content}",
                                color = fgColor,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(bgColor)
                                    .padding(horizontal = 8.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(CodeForgeSpacing.xs))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.xs),
            ) {
                if (proposal.status == PatchProposalStatus.PENDING) {
                    Button(
                        onClick = { onApplyProposal(proposal) },
                        enabled = acceptedCount > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.background,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Apply ($acceptedCount/${proposal.hunks.size})", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onRejectProposal(proposal.id) },
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reject")
                    }
                } else if (proposal.status == PatchProposalStatus.APPLIED && lastUndoSnapshot != null) {
                    OutlinedButton(
                        onClick = { onUndoSnapshot(lastUndoSnapshot) },
                    ) {
                        Icon(Icons.Default.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Undo Patch")
                    }
                }
            }
        }
    }
}
