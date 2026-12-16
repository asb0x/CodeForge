package io.codeforge.android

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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.CodeForgeThemeId
import io.codeforge.android.core.designsystem.colorsForTheme

@Composable
fun OnboardingScreen(
    selectedTheme: CodeForgeThemeId,
    onSelectTheme: (CodeForgeThemeId) -> Unit,
    onOpenFolder: () -> Unit,
    onCreateSampleProject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .safeDrawingPadding()
            .padding(CodeForgeSpacing.xl),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "CodeForge",
            color = colors.onSurface,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(CodeForgeSpacing.xs))
        Text(
            text = "Offline code editor & local IDE. No ads, no accounts, no telemetry.",
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )

        Spacer(modifier = Modifier.height(CodeForgeSpacing.xl))
        Text(
            text = "1. Choose your theme",
            color = colors.primary,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(modifier = Modifier.height(CodeForgeSpacing.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm),
        ) {
            CodeForgeThemeId.entries.forEach { id ->
                val p = colorsForTheme(id)
                val active = id == selectedTheme
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectTheme(id) }
                        .border(
                            width = if (active) 2.dp else 1.dp,
                            color = if (active) colors.primary else colors.outline,
                            shape = RoundedCornerShape(10.dp),
                        ),
                    shape = RoundedCornerShape(10.dp),
                    color = p.surface,
                ) {
                    Column(
                        modifier = Modifier.padding(CodeForgeSpacing.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(p.background))
                            Box(Modifier.size(12.dp).clip(CircleShape).background(p.primary))
                            Box(Modifier.size(12.dp).clip(CircleShape).background(p.success))
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = id.displayName,
                            color = p.onSurface,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(CodeForgeSpacing.xl))
        Text(
            text = "2. Open a workspace",
            color = colors.primary,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(modifier = Modifier.height(CodeForgeSpacing.sm))

        Button(
            onClick = onOpenFolder,
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, tint = colors.background)
            Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
            Text("Open Project Folder (SAF)", color = colors.background)
        }

        Spacer(modifier = Modifier.height(CodeForgeSpacing.md))

        OutlinedButton(
            onClick = onCreateSampleProject,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Icon(Icons.Default.Code, contentDescription = null, tint = colors.primary)
            Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
            Text("Create Sample Project (Python / C / JS / Lua / HTML)", color = colors.onSurface)
        }
    }
}
