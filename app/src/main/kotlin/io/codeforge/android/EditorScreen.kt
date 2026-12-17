package io.codeforge.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import io.codeforge.android.core.designsystem.CodeForgeSpacing
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.CodeForgeThemeId
import io.codeforge.android.core.editor.CodeEditorHost
import io.codeforge.android.core.runtime.ParsedProblemLocation
import io.codeforge.android.core.storage.CodeLanguage
import io.codeforge.android.feature.explorer.ExplorerDrawerContent
import io.codeforge.android.feature.explorer.ExplorerTab
import io.codeforge.android.feature.palette.CommandPaletteOverlay
import io.codeforge.android.feature.palette.PaletteEntry
import io.codeforge.android.feature.settings.SettingsScreen
import io.codeforge.android.feature.terminal.DualDetentBottomSheet
import io.codeforge.android.feature.terminal.SheetDetent
import io.codeforge.android.feature.terminal.TerminalTab
import kotlinx.coroutines.launch

private val runnableLanguages = setOf(
    CodeLanguage.PYTHON,
    CodeLanguage.C,
    CodeLanguage.CPP,
    CodeLanguage.JAVASCRIPT,
    CodeLanguage.LUA,
    CodeLanguage.HTML,
    CodeLanguage.SHELL,
)

@Composable
fun CodeForgeRoot(
    viewModel: MainViewModel,
    onRequestOpenSafFolder: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val lspStatus by viewModel.lspProvider.status.collectAsState()
    val lspDiagnostics by viewModel.lspProvider.diagnostics.collectAsState()

    val themeId = CodeForgeThemeId.fromKey(state.settings.themeKey)

    CodeForgeTheme(themeId = themeId) {
        when {
            state.showSettings -> {
                SettingsScreen(
                    settings = state.settings,
                    runtimeStatuses = state.runtimeStatuses,
                    installProgressLabel = state.runtimeInstallProgress,
                    termuxStatus = state.termuxStatus,
                    onBack = { viewModel.setShowSettings(false) },
                    onSelectTheme = viewModel::selectTheme,
                    onFontSizeChange = viewModel::setFontSize,
                    onLigaturesChange = viewModel::setLigatures,
                    onTabWidthChange = viewModel::setTabWidth,
                    onAutoSaveChange = viewModel::setAutoSave,
                    onWordWrapChange = viewModel::setWordWrap,
                    onPreferTermuxChange = viewModel::setPreferTermux,
                    onInstallRuntime = viewModel::installDynamicRuntime,
                    onUninstallRuntime = viewModel::uninstallDynamicRuntime,
                    onSaveGitIdentity = viewModel::saveGitIdentity,
                )
            }
            state.isBootstrapping -> {
                Box(modifier = Modifier.fillMaxSize().background(CodeForgeTheme.colors.background))
            }
            state.showOnboarding -> {
                OnboardingScreen(
                    selectedTheme = themeId,
                    onSelectTheme = viewModel::selectTheme,
                    onOpenFolder = onRequestOpenSafFolder,
                    onCreateSampleProject = viewModel::createSampleProject,
                )
            }
            else -> {
                EditorWorkspaceScreen(
                    state = state,
                    viewModel = viewModel,
                    lspStatus = lspStatus,
                    lspDiagnostics = lspDiagnostics,
                    onRequestOpenSafFolder = onRequestOpenSafFolder,
                )
            }
        }
    }
}

@Composable
private fun EditorWorkspaceScreen(
    state: MainUiState,
    viewModel: MainViewModel,
    lspStatus: io.codeforge.android.core.editor.LspStatusState,
    lspDiagnostics: List<io.codeforge.android.core.editor.DiagnosticItem>,
    onRequestOpenSafFolder: () -> Unit,
) {
    val colors = CodeForgeTheme.colors
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.dismissBanner()
    }

    val combinedProblems = remember(lspDiagnostics, state.runtimeProblems) {
        val lspMapped = lspDiagnostics.map {
            ParsedProblemLocation(
                filePath = it.fileName,
                line = it.line,
                column = it.column,
                message = it.message,
                isError = it.severity == io.codeforge.android.core.editor.DiagnosticSeverity.ERROR,
            )
        }
        lspMapped + state.runtimeProblems
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true,
        drawerContent = {
            ExplorerDrawerContent(
                activeTab = state.explorerTab,
                onTabSelected = viewModel::setExplorerTab,
                projectRoot = state.projectRoot,
                treeRows = state.treeRows,
                selectedUris = state.selectedTreeUris,
                onToggleExpandDir = viewModel::toggleExpandDir,
                onOpenFile = { node ->
                    viewModel.openFile(node)
                    scope.launch { drawerState.close() }
                },
                onToggleMultiSelect = viewModel::toggleTreeMultiSelect,
                onClearSelection = viewModel::clearTreeSelection,
                onCreateFile = viewModel::createFile,
                onCreateFolder = viewModel::createFolder,
                onRenameNode = viewModel::renameNode,
                onDeleteNodes = viewModel::deleteNodes,
                onRefreshTree = viewModel::refreshTree,
                onOpenProjectPicker = onRequestOpenSafFolder,
                searchQuery = state.searchQuery,
                searchRegex = state.searchRegex,
                searchResults = state.searchResults,
                isSearching = state.isSearching,
                onSearchQueryChanged = viewModel::updateSearch,
                onOpenSearchMatch = { match ->
                    viewModel.openFileAndJump(match.file.uriString, match.lineNumber, match.column)
                    scope.launch { drawerState.close() }
                },
                gitSummary = state.gitSummary,
                gitDiffText = state.gitDiffText,
                gitBusy = state.gitBusy,
                gitStatusMessage = state.gitStatusMessage,
                onGitInit = viewModel::gitInit,
                onGitSyncSaf = viewModel::gitSyncSaf,
                onGitStage = viewModel::gitStage,
                onGitUnstage = viewModel::gitUnstage,
                onGitCommit = viewModel::gitCommit,
                onGitSelectDiff = viewModel::gitOpenDiff,
                onGitDismissDiff = viewModel::gitDismissDiff,
                onGitCheckoutBranch = viewModel::gitCheckoutBranch,
                onGitPull = viewModel::gitPull,
                onGitPush = viewModel::gitPush,
                lspStatus = lspStatus,
                lspDiagnostics = lspDiagnostics,
                onJumpToDiagnostic = { diag ->
                    viewModel.openFileAndJump(diag.fileUriString, diag.line, diag.column)
                    scope.launch { drawerState.close() }
                },
            )
        },
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown || !keyEvent.isCtrlPressed) {
                        return@onPreviewKeyEvent false
                    }
                    when (keyEvent.key) {
                        Key.P -> {
                            viewModel.openPalette(if (keyEvent.isShiftPressed) ">" else "")
                            true
                        }
                        Key.S -> {
                            viewModel.saveActiveFile()
                            true
                        }
                        Key.Slash -> {
                            state.activeTab?.let { viewModel.editorController.toggleLineComment(it.language) }
                            true
                        }
                        Key.F -> {
                            viewModel.toggleFindInFile()
                            true
                        }
                        else -> false
                    }
                },
            containerColor = colors.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                val rootMaxHeight = maxHeight
                Column(modifier = Modifier.fillMaxSize()) {
                    TopContextBar(
                        projectName = state.projectRoot?.name ?: "CodeForge",
                        activeTab = state.activeTab,
                        gitBranch = state.gitSummary.currentBranch,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        onBreadcrumbClick = {
                            viewModel.setExplorerTab(ExplorerTab.FILES)
                            scope.launch { drawerState.open() }
                        },
                        onBranchClick = {
                            viewModel.setExplorerTab(ExplorerTab.GIT)
                            scope.launch { drawerState.open() }
                        },
                        onToggleTerminal = {
                            val next = if (state.sheetDetent == SheetDetent.COLLAPSED) SheetDetent.PEEK else SheetDetent.COLLAPSED
                            viewModel.setSheetDetent(next)
                        },
                        onOpenPalette = { viewModel.openPalette() },
                        onOpenSettings = { viewModel.setShowSettings(true) },
                    )

                    OpenFilesTabStrip(
                        tabs = state.tabs,
                        activeUri = state.activeTabUri,
                        onSelectTab = viewModel::switchTab,
                        onCloseTab = viewModel::closeTab,
                    )

                    FindReplaceBar(
                        visible = state.showFindInFile,
                        onSearch = { q, rx -> viewModel.editorController.search(q, rx, caseSensitive = false) },
                        onNext = { viewModel.editorController.findNext() },
                        onPrevious = { viewModel.editorController.findPrevious() },
                        onReplace = { viewModel.editorController.replaceCurrent(it) },
                        onReplaceAll = { viewModel.editorController.replaceAll(it) },
                        onClose = {
                            viewModel.editorController.stopSearch()
                            viewModel.toggleFindInFile()
                        },
                    )

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (state.activeTab != null) {
                            CodeEditorHost(
                                tab = state.activeTab,
                                controller = viewModel.editorController,
                                languageSupportManager = viewModel.languageSupportManager,
                                fontSizeSp = state.settings.editorFontSizeSp,
                                ligaturesEnabled = state.settings.ligaturesEnabled,
                                tabWidth = state.settings.tabWidth,
                                wordWrapEnabled = state.settings.wordWrapEnabled,
                                onContentChanged = viewModel::onEditorContentChanged,
                                onCursorChanged = viewModel::onEditorCursorChanged,
                                onFontSizeChanged = viewModel::setFontSize,
                                onTwoFingerTap = { viewModel.openPalette() },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Open a file from the drawer or press ⌘K",
                                    color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.clickable { scope.launch { drawerState.open() } },
                                )
                            }
                        }
                    }

                    SmartSymbolRail(
                        language = state.activeTab?.language ?: CodeLanguage.PLAIN_TEXT,
                        onInsertKey = { key ->
                            viewModel.editorController.insertRailKey(key, state.settings.tabWidth)
                        },
                        onMoveCursor = { colDelta, lineDelta ->
                            viewModel.editorController.moveCursorBy(colDelta, lineDelta)
                        },
                    )
                }

                // Dual-detent bottom sheet sits above editor (non-modal when at Peek 38%)
                DualDetentBottomSheet(
                    detent = state.sheetDetent,
                    onDetentChanged = viewModel::setSheetDetent,
                    activeTab = state.terminalTab,
                    onTabSelected = viewModel::setTerminalTab,
                    lines = state.terminalLines,
                    problems = combinedProblems,
                    lastRunSummary = state.lastRunSummary,
                    lastExitCode = state.lastExitCode,
                    stagedChanges = state.stagedChanges,
                    termuxStatus = state.termuxStatus,
                    useTermuxSession = state.settings.preferTermuxRunner,
                    onToggleTermuxSession = { enable ->
                        viewModel.setPreferTermux(enable)
                    },
                    previewUrl = state.previewUrl,
                    onSendStdin = viewModel::sendTerminalStdin,
                    onClearOutput = viewModel::clearTerminal,
                    onJumpToProblem = viewModel::jumpToProblem,
                    onSyncStagedChanges = viewModel::syncStagedChangesToSaf,
                    onDiscardStagedChanges = viewModel::discardStagedChanges,
                )

                val activeLang = state.activeTab?.language
                val isRunnable = activeLang != null && activeLang in runnableLanguages
                val pillBottomOffset = if (state.sheetDetent == SheetDetent.PEEK) {
                    rootMaxHeight * 0.38f
                } else {
                    CodeForgeSpacing.symbolRailHeight
                }
                FloatingRunPill(
                    visible = isRunnable && state.sheetDetent != SheetDetent.EXPANDED,
                    phase = state.runPhase,
                    elapsedMs = state.runElapsedMs,
                    isHtmlPreview = activeLang == CodeLanguage.HTML,
                    onClick = viewModel::runOrStopActiveFile,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .imePadding()
                        .padding(bottom = pillBottomOffset),
                )

                // Command Palette overlay
                CommandPaletteOverlay(
                    visible = state.showCommandPalette,
                    initialPrefix = state.palettePrefix,
                    commands = viewModel.paletteCommands(),
                    files = state.allProjectFiles.map {
                        PaletteEntry.FileItem(it.uriString, it.name, it.relativePath)
                    },
                    symbols = state.currentSymbols.map {
                        PaletteEntry.SymbolItem(it.line, it.name, it.kind)
                    },
                    onDismiss = viewModel::closePalette,
                    onSelectEntry = { entry ->
                        when (entry) {
                            is PaletteEntry.FileItem -> viewModel.openFileAndJump(entry.uriString, 1, 1)
                            is PaletteEntry.SymbolItem -> viewModel.editorController.jumpTo(entry.line, 1)
                            is PaletteEntry.GoToLine -> viewModel.editorController.jumpTo(entry.line, 1)
                            is PaletteEntry.Command -> when (entry.id) {
                                "run" -> viewModel.runOrStopActiveFile()
                                "save" -> viewModel.saveActiveFile()
                                "terminal" -> {
                                    val next = if (state.sheetDetent == SheetDetent.COLLAPSED) SheetDetent.PEEK else SheetDetent.COLLAPSED
                                    viewModel.setSheetDetent(next)
                                }
                                "find" -> viewModel.toggleFindInFile()
                                "comment" -> state.activeTab?.let { viewModel.editorController.toggleLineComment(it.language) }
                                "search_project" -> {
                                    viewModel.setExplorerTab(ExplorerTab.SEARCH)
                                    scope.launch { drawerState.open() }
                                }
                                "git" -> {
                                    viewModel.setExplorerTab(ExplorerTab.GIT)
                                    scope.launch { drawerState.open() }
                                }
                                "settings" -> viewModel.setShowSettings(true)
                                "sample" -> viewModel.createSampleProject()
                                "theme_mocha" -> viewModel.selectTheme(CodeForgeThemeId.CATPPUCCIN_MOCHA)
                                "theme_tokyo" -> viewModel.selectTheme(CodeForgeThemeId.TOKYO_NIGHT)
                                "theme_amoled" -> viewModel.selectTheme(CodeForgeThemeId.AMOLED_BLACK)
                            }
                        }
                    },
                )
            }
        }
    }

    val missingKind = state.missingRuntimePrompt
    if (missingKind != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissMissingRuntimePrompt,
            title = { Text("${missingKind.displayName} Runtime Required") },
            text = {
                Text(
                    "${missingKind.displayName} (${missingKind.binaryName}) is not bundled in this build's " +
                        "native library directory yet. You can request Play Feature Delivery installation or switch to Termux.",
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.installDynamicRuntime(missingKind) }) {
                    Text("Install Module")
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            viewModel.setPreferTermux(true)
                            viewModel.dismissMissingRuntimePrompt()
                        },
                    ) { Text("Use Termux") }
                    TextButton(onClick = viewModel::dismissMissingRuntimePrompt) {
                        Text("Cancel")
                    }
                }
            },
        )
    }
}
