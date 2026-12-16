package io.codeforge.android.feature.explorer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.JetBrainsMonoFontFamily
import io.codeforge.android.core.editor.DiagnosticItem
import io.codeforge.android.core.editor.DiagnosticSeverity
import io.codeforge.android.core.editor.LspConnectionStatus
import io.codeforge.android.core.editor.LspStatusState
import io.codeforge.android.core.git.GitRepositorySummary
import io.codeforge.android.core.storage.ProjectNode
import io.codeforge.android.core.storage.ProjectRoot
import io.codeforge.android.core.storage.SearchMatch

enum class ExplorerTab(val label: String) {
    FILES("Files"),
    SEARCH("Search"),
    GIT("Git"),
    LSP("LSP"),
}

data class TreeRowItem(
    val node: ProjectNode,
    val depth: Int,
    val isExpanded: Boolean,
)

@Composable
fun ExplorerDrawerContent(
    activeTab: ExplorerTab,
    onTabSelected: (ExplorerTab) -> Unit,
    projectRoot: ProjectRoot?,
    treeRows: List<TreeRowItem>,
    selectedUris: Set<String>,
    onToggleExpandDir: (ProjectNode) -> Unit,
    onOpenFile: (ProjectNode) -> Unit,
    onToggleMultiSelect: (ProjectNode) -> Unit,
    onClearSelection: () -> Unit,
    onCreateFile: (parentUri: String, parentRel: String, name: String) -> Unit,
    onCreateFolder: (parentUri: String, parentRel: String, name: String) -> Unit,
    onRenameNode: (ProjectNode, String) -> Unit,
    onDeleteNodes: (List<ProjectNode>) -> Unit,
    onRefreshTree: () -> Unit,
    onOpenProjectPicker: () -> Unit,
    // Search
    searchQuery: String,
    searchRegex: Boolean,
    searchResults: List<SearchMatch>,
    isSearching: Boolean,
    onSearchQueryChanged: (String, Boolean) -> Unit,
    onOpenSearchMatch: (SearchMatch) -> Unit,
    // Git
    gitSummary: GitRepositorySummary,
    gitDiffText: String?,
    gitBusy: Boolean,
    gitStatusMessage: String?,
    onGitInit: () -> Unit,
    onGitSyncSaf: () -> Unit,
    onGitStage: (String) -> Unit,
    onGitUnstage: (String) -> Unit,
    onGitCommit: (String) -> Unit,
    onGitSelectDiff: (String) -> Unit,
    onGitDismissDiff: () -> Unit,
    onGitCheckoutBranch: (String, Boolean) -> Unit,
    onGitPull: () -> Unit,
    onGitPush: () -> Unit,
    // LSP
    lspStatus: LspStatusState,
    lspDiagnostics: List<DiagnosticItem>,
    onJumpToDiagnostic: (DiagnosticItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CodeForgeTheme.colors

    Surface(
        modifier = modifier
            .width(CodeForgeSpacing.drawerWidth)
            .fillMaxHeight(),
        color = colors.surfaceDim,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // Drawer tabs: Files | Search | Git | LSP
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = CodeForgeSpacing.xs, vertical = CodeForgeSpacing.xs),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ExplorerTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Box(
                        modifier = Modifier
                            .clickable { onTabSelected(tab) }
                            .background(
                                if (selected) colors.primary.copy(alpha = 0.16f) else colors.surface,
                                RoundedCornerShape(6.dp),
                            )
                            .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.sm),
                    ) {
                        Text(
                            text = tab.label,
                            color = if (selected) colors.primary else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.outline)

            when (activeTab) {
                ExplorerTab.FILES -> FilesTabContent(
                    projectRoot = projectRoot,
                    treeRows = treeRows,
                    selectedUris = selectedUris,
                    onToggleExpandDir = onToggleExpandDir,
                    onOpenFile = onOpenFile,
                    onToggleMultiSelect = onToggleMultiSelect,
                    onClearSelection = onClearSelection,
                    onCreateFile = onCreateFile,
                    onCreateFolder = onCreateFolder,
                    onRenameNode = onRenameNode,
                    onDeleteNodes = onDeleteNodes,
                    onRefreshTree = onRefreshTree,
                    onOpenProjectPicker = onOpenProjectPicker,
                )
                ExplorerTab.SEARCH -> SearchTabContent(
                    query = searchQuery,
                    useRegex = searchRegex,
                    results = searchResults,
                    isSearching = isSearching,
                    onQueryChanged = onSearchQueryChanged,
                    onOpenMatch = onOpenSearchMatch,
                )
                ExplorerTab.GIT -> GitTabContent(
                    summary = gitSummary,
                    diffText = gitDiffText,
                    busy = gitBusy,
                    statusMessage = gitStatusMessage,
                    onInit = onGitInit,
                    onSyncSaf = onGitSyncSaf,
                    onStage = onGitStage,
                    onUnstage = onGitUnstage,
                    onCommit = onGitCommit,
                    onSelectDiff = onGitSelectDiff,
                    onDismissDiff = onGitDismissDiff,
                    onCheckoutBranch = onGitCheckoutBranch,
                    onPull = onGitPull,
                    onPush = onGitPush,
                )
                ExplorerTab.LSP -> LspTabContent(
                    status = lspStatus,
                    diagnostics = lspDiagnostics,
                    onJumpToDiagnostic = onJumpToDiagnostic,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FilesTabContent(
    projectRoot: ProjectRoot?,
    treeRows: List<TreeRowItem>,
    selectedUris: Set<String>,
    onToggleExpandDir: (ProjectNode) -> Unit,
    onOpenFile: (ProjectNode) -> Unit,
    onToggleMultiSelect: (ProjectNode) -> Unit,
    onClearSelection: () -> Unit,
    onCreateFile: (String, String, String) -> Unit,
    onCreateFolder: (String, String, String) -> Unit,
    onRenameNode: (ProjectNode, String) -> Unit,
    onDeleteNodes: (List<ProjectNode>) -> Unit,
    onRefreshTree: () -> Unit,
    onOpenProjectPicker: () -> Unit,
) {
    val colors = CodeForgeTheme.colors
    var createMode by remember { mutableStateOf<String?>(null) } // "file" or "folder"
    var newName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ProjectNode?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = projectRoot?.name ?: "No Project",
                color = colors.onSurface,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (projectRoot != null) {
                IconButton(onClick = { newName = ""; createMode = "file" }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "New file", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { newName = ""; createMode = "folder" }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onRefreshTree, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh tree", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }

        if (selectedUris.isNotEmpty()) {
            val selectedNodes = treeRows.map { it.node }.filter { it.uriString in selectedUris }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.primary.copy(alpha = 0.14f))
                    .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("${selectedNodes.size} selected", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                Row {
                    if (selectedNodes.size == 1) {
                        IconButton(
                            onClick = {
                                renameTarget = selectedNodes.first()
                                newName = selectedNodes.first().name
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename", tint = colors.onSurface, modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(
                        onClick = { onDeleteNodes(selectedNodes) },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete selected", tint = colors.error, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onClearSelection, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel selection", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        HorizontalDivider(color = colors.outline)

        if (projectRoot == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(CodeForgeSpacing.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Open a folder via Storage Access Framework", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(CodeForgeSpacing.md))
                Button(onClick = onOpenProjectPicker) {
                    Text("Open Folder")
                }
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(treeRows, key = { it.node.uriString }) { row ->
                    val isSelected = row.node.uriString in selectedUris
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isSelected) colors.primary.copy(alpha = 0.16f) else colors.surfaceDim)
                            .combinedClickable(
                                onClick = {
                                    if (selectedUris.isNotEmpty()) {
                                        onToggleMultiSelect(row.node)
                                    } else if (row.node.isDirectory) {
                                        onToggleExpandDir(row.node)
                                    } else {
                                        onOpenFile(row.node)
                                    }
                                },
                                onLongClick = { onToggleMultiSelect(row.node) },
                            )
                            .padding(
                                start = (12 + row.depth * 14).dp,
                                end = CodeForgeSpacing.md,
                                top = CodeForgeSpacing.sm,
                                bottom = CodeForgeSpacing.sm,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (row.node.isDirectory) {
                            Icon(
                                imageVector = if (row.isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = if (row.isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Spacer(modifier = Modifier.width(20.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
                        Text(
                            text = row.node.name,
                            color = colors.onSurface,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            HorizontalDivider(color = colors.outline)
            TextButton(
                onClick = onOpenProjectPicker,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CodeForgeSpacing.sm),
            ) {
                Text("Switch Project Folder", color = colors.primary)
            }
        }
    }

    if (createMode != null && projectRoot != null) {
        AlertDialog(
            onDismissRequest = { createMode = null },
            title = { Text(if (createMode == "file") "New File" else "New Folder") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("Name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newName.isNotBlank()) {
                            if (createMode == "file") {
                                onCreateFile(projectRoot.rootUriString, "", newName.trim())
                            } else {
                                onCreateFolder(projectRoot.rootUriString, "", newName.trim())
                            }
                        }
                        createMode = null
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { createMode = null }) { Text("Cancel") }
            },
        )
    }

    val target = renameTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename ${target.name}") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("New name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newName.isNotBlank()) onRenameNode(target, newName.trim())
                        renameTarget = null
                    },
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SearchTabContent(
    query: String,
    useRegex: Boolean,
    results: List<SearchMatch>,
    isSearching: Boolean,
    onQueryChanged: (String, Boolean) -> Unit,
    onOpenMatch: (SearchMatch) -> Unit,
) {
    val colors = CodeForgeTheme.colors
    Column(modifier = Modifier.fillMaxSize().padding(CodeForgeSpacing.md)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(8.dp))
                .border(1.dp, colors.outline, RoundedCornerShape(8.dp))
                .padding(horizontal = CodeForgeSpacing.md, vertical = CodeForgeSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("Search in project…", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { onQueryChanged(it, useRegex) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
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
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .clickable { onQueryChanged(query, !useRegex) }
                    .padding(horizontal = CodeForgeSpacing.xs),
            )
        }
        Spacer(modifier = Modifier.height(CodeForgeSpacing.sm))
        Text(
            text = if (isSearching) "Searching… (${results.size} hits)" else "${results.size} result(s)",
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
        )
        Spacer(modifier = Modifier.height(CodeForgeSpacing.xs))
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(results) { match ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenMatch(match) }
                        .padding(vertical = CodeForgeSpacing.sm),
                ) {
                    Text(
                        text = "${match.file.relativePath}:${match.lineNumber}:${match.column}",
                        color = colors.primary,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = match.linePreview,
                        color = colors.onSurface,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(color = colors.outline.copy(alpha = 0.4f))
            }
        }
    }
}

@Composable
private fun GitTabContent(
    summary: GitRepositorySummary,
    diffText: String?,
    busy: Boolean,
    statusMessage: String?,
    onInit: () -> Unit,
    onSyncSaf: () -> Unit,
    onStage: (String) -> Unit,
    onUnstage: (String) -> Unit,
    onCommit: (String) -> Unit,
    onSelectDiff: (String) -> Unit,
    onDismissDiff: () -> Unit,
    onCheckoutBranch: (String, Boolean) -> Unit,
    onPull: () -> Unit,
    onPush: () -> Unit,
) {
    val colors = CodeForgeTheme.colors
    var commitMessage by remember { mutableStateOf("") }
    var newBranchName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(CodeForgeSpacing.md),
        verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm),
    ) {
        if (summary.isStagedSafMirror) {
            Surface(
                color = colors.surface,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(CodeForgeSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "SAF staged Git mirror",
                        color = colors.warning,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    IconButton(onClick = onSyncSaf, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Sync, contentDescription = "Sync SAF to Git working copy", tint = colors.primary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Text(statusMessage, color = colors.primary, style = MaterialTheme.typography.labelSmall)
        }

        if (!summary.isInitialized) {
            Text("No Git repository found in this project.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Button(
                onClick = onInit,
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
            ) {
                Text("Initialize Repository", color = colors.background)
            }
            return
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Branch: ${summary.currentBranch}",
                color = colors.secondary,
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = onPull, enabled = !busy) { Text("Pull", style = MaterialTheme.typography.labelSmall) }
                OutlinedButton(onClick = onPush, enabled = !busy) { Text("Push", style = MaterialTheme.typography.labelSmall) }
            }
        }

        if (diffText != null) {
            Surface(
                color = colors.background,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .border(1.dp, colors.outline, RoundedCornerShape(8.dp)),
            ) {
                Column(modifier = Modifier.padding(CodeForgeSpacing.sm)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Diff", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = onDismissDiff) { Text("Close") }
                    }
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(diffText.lines()) { line ->
                            val c = when {
                                line.startsWith("+") && !line.startsWith("+++") -> colors.success
                                line.startsWith("-") && !line.startsWith("---") -> colors.error
                                line.startsWith("@@") -> colors.secondary
                                else -> colors.onSurfaceVariant
                            }
                            Text(line, color = c, fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        } else {
            OutlinedTextField(
                value = commitMessage,
                onValueChange = { commitMessage = it },
                label = { Text("Commit message") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    if (commitMessage.isNotBlank()) {
                        onCommit(commitMessage)
                        commitMessage = ""
                    }
                },
                enabled = !busy && commitMessage.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Commit Staged")
            }

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(summary.changes) { ch ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectDiff(ch.path) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = ch.isStaged,
                            onCheckedChange = { checked ->
                                if (checked) onStage(ch.path) else onUnstage(ch.path)
                            },
                        )
                        Text(
                            text = ch.stateLabel,
                            color = if (ch.isStaged) colors.success else colors.warning,
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = ch.path,
                            color = colors.onSurface,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (summary.branches.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(CodeForgeSpacing.sm))
                        Text("Branches", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                    items(summary.branches) { b ->
                        Text(
                            text = if (b == summary.currentBranch) "* $b" else "  $b",
                            color = if (b == summary.currentBranch) colors.primary else colors.onSurface,
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onCheckoutBranch(b, false) }
                                .padding(vertical = 4.dp),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = newBranchName,
                    onValueChange = { newBranchName = it },
                    label = { Text("New branch") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        if (newBranchName.isNotBlank()) {
                            onCheckoutBranch(newBranchName.trim(), true)
                            newBranchName = ""
                        }
                    },
                ) { Text("Create") }
            }
        }
    }
}

@Composable
private fun LspTabContent(
    status: LspStatusState,
    diagnostics: List<DiagnosticItem>,
    onJumpToDiagnostic: (DiagnosticItem) -> Unit,
) {
    val colors = CodeForgeTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(CodeForgeSpacing.md),
        verticalArrangement = Arrangement.spacedBy(CodeForgeSpacing.sm),
    ) {
        Surface(
            color = colors.surface,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(CodeForgeSpacing.md)) {
                val badgeColor = when (status.status) {
                    LspConnectionStatus.CONNECTED, LspConnectionStatus.BUILT_IN_ACTIVE -> colors.success
                    LspConnectionStatus.CONNECTING -> colors.warning
                    LspConnectionStatus.ERROR -> colors.error
                }
                Text(status.serverLabel, color = colors.onSurface, style = MaterialTheme.typography.titleSmall)
                Text(status.status.name, color = badgeColor, style = MaterialTheme.typography.labelSmall)
                if (!status.lastError.isNullOrBlank()) {
                    Text(status.lastError!!, color = colors.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Text("Diagnostics (${diagnostics.size})", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(diagnostics) { diag ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onJumpToDiagnostic(diag) }
                        .padding(vertical = CodeForgeSpacing.xs),
                ) {
                    Text(
                        text = if (diag.severity == DiagnosticSeverity.ERROR) "E" else "W",
                        color = if (diag.severity == DiagnosticSeverity.ERROR) colors.error else colors.warning,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Spacer(modifier = Modifier.width(CodeForgeSpacing.sm))
                    Column {
                        Text(diag.message, color = colors.onSurface, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "${diag.fileName}:${diag.line}:${diag.column}",
                            color = colors.onSurfaceVariant,
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                HorizontalDivider(color = colors.outline.copy(alpha = 0.4f))
            }
        }
    }
}
