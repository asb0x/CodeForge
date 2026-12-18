package io.codeforge.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import io.codeforge.android.core.aiactions.chat.EditorAiAction
import io.codeforge.android.feature.aichat.AiChatPanel
import io.codeforge.android.feature.aichat.AiPanelTab
import io.codeforge.android.feature.aichat.AiWorkspaceViewModel
import io.codeforge.android.feature.aireview.AiReviewScreen
import io.codeforge.android.feature.aisettings.AiSettingsScreen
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
                    onOpenAiSettings = {
                        viewModel.setShowSettings(false)
                        viewModel.setShowAiSettings(true)
                    },
                )
            }
            state.showAiSettings -> {
                AiSettingsScreen(
                    projectRoot = state.projectRoot,
                    onBack = { viewModel.setShowAiSettings(false) },
                )
            }
            state.showAiReview -> {
                AiReviewScreen(
                    projectRoot = state.projectRoot,
                    activeTab = state.activeTab,
                    selectedText = viewModel.editorController.selectionInfo()?.selectedText,
                    preferTermux = state.settings.preferTermuxRunner,
                    onBack = { viewModel.setShowAiReview(false) },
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
    val aiViewModel: AiWorkspaceViewModel = hiltViewModel()
    val aiState by aiViewModel.uiState.collectAsState()
    val agentState by aiViewModel.agentState.collectAsState()
    var pendingActionPrompt by remember { mutableStateOf<EditorAiAction?>(null) }
    var actionInstructionInput by remember { mutableStateOf("") }

    val triggerDebugFix = {
        val logText = state.terminalLines.joinToString("\n") { it.styled.text }
            .ifBlank { state.runtimeProblems.joinToString("\n") { "${it.filePath}:${it.line}:${it.column}: ${it.message}" } }
        if (logText.isNotBlank()) {
            viewModel.setSheetDetent(SheetDetent.COLLAPSED)
            viewModel.setShowAiPanel(true)
            aiViewModel.diagnoseLastError(
                rawTerminalOutput = logText,
                projectRoot = state.projectRoot,
                activeTab = state.activeTab,
                allProjectFiles = state.allProjectFiles,
            )
        } else {
            viewModel.showBanner("No runtime errors or terminal output to diagnose")
        }
    }

    LaunchedEffect(state.projectRoot) {
        aiViewModel.bindProject(state.projectRoot)
    }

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
                        onToggleAiPanel = viewModel::toggleAiPanel,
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
                        val isWideLayout = this@BoxWithConstraints.maxWidth >= 720.dp
                        if (isWideLayout && state.showAiPanel) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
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
                                            onSelectionChanged = viewModel::onEditorSelectionChanged,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                                VerticalDivider(color = colors.outline)
                                AiChatPanel(
                                    providers = aiState.workspaceSettings.providers,
                                    activeProvider = aiState.workspaceSettings.activeProvider,
                                    messages = aiState.messages,
                                    selectedContextChips = aiState.selectedContextChips,
                                    hasActiveFile = state.activeTab != null,
                                    hasSelection = state.hasEditorSelection,
                                    isStreaming = aiState.isStreaming,
                                    pendingCloudConsentProvider = aiState.pendingCloudConsentProvider,
                                    lastUndoSnapshot = aiState.lastUndoSnapshot,
                                    stalePatchMessage = aiState.stalePatchMessage,
                                    onSelectProvider = aiViewModel::selectProvider,
                                    onToggleContextChip = aiViewModel::toggleContextChip,
                                    onSendMessage = { prompt ->
                                        aiViewModel.sendChat(
                                            prompt = prompt,
                                            projectRoot = state.projectRoot,
                                            activeTab = state.activeTab,
                                            selection = viewModel.editorController.selectionInfo(),
                                        )
                                    },
                                    onStopStreaming = aiViewModel::stopStreaming,
                                    onNewChat = aiViewModel::startNewSession,
                                    onOpenAiSettings = { viewModel.setShowAiSettings(true) },
                                    onClosePanel = { viewModel.setShowAiPanel(false) },
                                    onConfirmCloudConsent = aiViewModel::confirmCloudConsent,
                                    onDismissCloudConsent = aiViewModel::dismissCloudConsent,
                                    onTogglePatchHunk = aiViewModel::togglePatchHunk,
                                    onApplyPatch = { proposal ->
                                        aiViewModel.applyPatch(proposal, state.projectRoot) { uri, content, msg ->
                                            viewModel.applyExternalContentUpdate(uri, content, msg)
                                        }
                                    },
                                    onRejectPatch = aiViewModel::rejectPatch,
                                    onUndoPatch = { snap ->
                                        aiViewModel.undoLastPatch(snap) { uri, content, msg ->
                                            viewModel.applyExternalContentUpdate(uri, content, msg)
                                        }
                                    },
                                    onTriggerQuickAction = { action ->
                                        val tab = state.activeTab ?: return@AiChatPanel
                                        aiViewModel.runEditorAction(
                                            action = action,
                                            tab = tab,
                                            selection = viewModel.editorController.selectionInfo(),
                                            extraInstruction = "",
                                            projectRoot = state.projectRoot,
                                        )
                                    },
                                    activePanelTab = aiState.activePanelTab,
                                    onSelectPanelTab = aiViewModel::selectPanelTab,
                                    agentState = agentState,
                                    agentMaxIterations = aiState.agentMaxIterations,
                                    onAgentMaxIterationsChange = aiViewModel::setAgentMaxIterations,
                                    onStartAgentGoal = { goal ->
                                        aiViewModel.startAgentGoal(goal, state.projectRoot) { uri, content ->
                                            viewModel.applyExternalContentUpdate(uri, content, "Agent updated file")
                                        }
                                    },
                                    onStopAgent = aiViewModel::stopAgent,
                                    onApproveAgentPatch = aiViewModel::resolveAgentPatchApproval,
                                    onApproveAgentCommand = aiViewModel::resolveAgentCommandApproval,
                                    onOpenAiReview = { viewModel.setShowAiReview(true) },
                                    modifier = Modifier.width(360.dp).fillMaxHeight(),
                                )
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxSize()) {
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
                                            onSelectionChanged = viewModel::onEditorSelectionChanged,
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
                                if (state.showAiPanel) {
                                    HorizontalDivider(color = colors.outline)
                                    AiChatPanel(
                                        providers = aiState.workspaceSettings.providers,
                                        activeProvider = aiState.workspaceSettings.activeProvider,
                                        messages = aiState.messages,
                                        selectedContextChips = aiState.selectedContextChips,
                                        hasActiveFile = state.activeTab != null,
                                        hasSelection = state.hasEditorSelection,
                                        isStreaming = aiState.isStreaming,
                                        pendingCloudConsentProvider = aiState.pendingCloudConsentProvider,
                                        lastUndoSnapshot = aiState.lastUndoSnapshot,
                                        stalePatchMessage = aiState.stalePatchMessage,
                                        onSelectProvider = aiViewModel::selectProvider,
                                        onToggleContextChip = aiViewModel::toggleContextChip,
                                        onSendMessage = { prompt ->
                                            aiViewModel.sendChat(
                                                prompt = prompt,
                                                projectRoot = state.projectRoot,
                                                activeTab = state.activeTab,
                                                selection = viewModel.editorController.selectionInfo(),
                                            )
                                        },
                                        onStopStreaming = aiViewModel::stopStreaming,
                                        onNewChat = aiViewModel::startNewSession,
                                        onOpenAiSettings = { viewModel.setShowAiSettings(true) },
                                        onClosePanel = { viewModel.setShowAiPanel(false) },
                                        onConfirmCloudConsent = aiViewModel::confirmCloudConsent,
                                        onDismissCloudConsent = aiViewModel::dismissCloudConsent,
                                        onTogglePatchHunk = aiViewModel::togglePatchHunk,
                                        onApplyPatch = { proposal ->
                                            aiViewModel.applyPatch(proposal, state.projectRoot) { uri, content, msg ->
                                                viewModel.applyExternalContentUpdate(uri, content, msg)
                                            }
                                        },
                                        onRejectPatch = aiViewModel::rejectPatch,
                                        onUndoPatch = { snap ->
                                            aiViewModel.undoLastPatch(snap) { uri, content, msg ->
                                                viewModel.applyExternalContentUpdate(uri, content, msg)
                                            }
                                        },
                                        onTriggerQuickAction = { action ->
                                            val tab = state.activeTab ?: return@AiChatPanel
                                            aiViewModel.runEditorAction(
                                                action = action,
                                                tab = tab,
                                                selection = viewModel.editorController.selectionInfo(),
                                                extraInstruction = "",
                                                projectRoot = state.projectRoot,
                                            )
                                        },
                                        activePanelTab = aiState.activePanelTab,
                                        onSelectPanelTab = aiViewModel::selectPanelTab,
                                        agentState = agentState,
                                        agentMaxIterations = aiState.agentMaxIterations,
                                        onAgentMaxIterationsChange = aiViewModel::setAgentMaxIterations,
                                        onStartAgentGoal = { goal ->
                                            aiViewModel.startAgentGoal(goal, state.projectRoot) { uri, content ->
                                                viewModel.applyExternalContentUpdate(uri, content, "Agent updated file")
                                            }
                                        },
                                        onStopAgent = aiViewModel::stopAgent,
                                        onApproveAgentPatch = aiViewModel::resolveAgentPatchApproval,
                                        onApproveAgentCommand = aiViewModel::resolveAgentCommandApproval,
                                        onOpenAiReview = { viewModel.setShowAiReview(true) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(rootMaxHeight * 0.52f),
                                    )
                                }
                            }
                        }
                    }

                    if (state.hasEditorSelection && state.activeTab != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surfaceDim)
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = CodeForgeSpacing.xs, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (action in EditorAiAction.entries) {
                                AssistChip(
                                    onClick = {
                                        if (action == EditorAiAction.CONVERT_LANGUAGE ||
                                            action == EditorAiAction.GENERATE_CODE ||
                                            action == EditorAiAction.ASK
                                        ) {
                                            actionInstructionInput = ""
                                            pendingActionPrompt = action
                                        } else {
                                            val tab = state.activeTab ?: return@AssistChip
                                            viewModel.setShowAiPanel(true)
                                            aiViewModel.runEditorAction(
                                                action = action,
                                                tab = tab,
                                                selection = viewModel.editorController.selectionInfo(),
                                                extraInstruction = "",
                                                projectRoot = state.projectRoot,
                                            )
                                        }
                                    },
                                    label = { Text(action.label, style = MaterialTheme.typography.labelSmall) },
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
                    onFixWithAi = triggerDebugFix,
                )

                val activeLang = state.activeTab?.language
                val isRunnable = activeLang != null && activeLang in runnableLanguages
                val pillBottomOffset = if (state.sheetDetent == SheetDetent.PEEK) {
                    rootMaxHeight * 0.38f
                } else {
                    CodeForgeSpacing.symbolRailHeight
                }
                FloatingRunPill(
                    visible = isRunnable && state.sheetDetent != SheetDetent.EXPANDED && !state.showAiPanel,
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
                                "ai_chat" -> viewModel.setShowAiPanel(true)
                                "ai_explain" -> state.activeTab?.let { tab ->
                                    viewModel.setShowAiPanel(true)
                                    aiViewModel.runEditorAction(
                                        EditorAiAction.EXPLAIN, tab, viewModel.editorController.selectionInfo(), "", state.projectRoot,
                                    )
                                }
                                "ai_refactor" -> state.activeTab?.let { tab ->
                                    viewModel.setShowAiPanel(true)
                                    aiViewModel.runEditorAction(
                                        EditorAiAction.REFACTOR, tab, viewModel.editorController.selectionInfo(), "", state.projectRoot,
                                    )
                                }
                                "ai_docs" -> state.activeTab?.let { tab ->
                                    viewModel.setShowAiPanel(true)
                                    aiViewModel.runEditorAction(
                                        EditorAiAction.GENERATE_DOCS, tab, viewModel.editorController.selectionInfo(), "", state.projectRoot,
                                    )
                                }
                                "ai_convert" -> {
                                    actionInstructionInput = ""
                                    pendingActionPrompt = EditorAiAction.CONVERT_LANGUAGE
                                }
                                "ai_fix_error" -> triggerDebugFix()
                                "ai_agent" -> {
                                    aiViewModel.selectPanelTab(AiPanelTab.AGENT)
                                    viewModel.setShowAiPanel(true)
                                }
                                "ai_review" -> viewModel.setShowAiReview(true)
                                "ai_settings" -> viewModel.setShowAiSettings(true)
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

    pendingActionPrompt?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingActionPrompt = null },
            title = { Text("AI ${action.label}") },
            text = {
                OutlinedTextField(
                    value = actionInstructionInput,
                    onValueChange = { actionInstructionInput = it },
                    label = {
                        Text(
                            when (action) {
                                EditorAiAction.CONVERT_LANGUAGE -> "Target language (e.g. Kotlin, Python, Rust)"
                                EditorAiAction.GENERATE_CODE -> "Describe the code to generate"
                                else -> "Ask about selection"
                            },
                        )
                    },
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val tab = state.activeTab
                        if (tab != null) {
                            viewModel.setShowAiPanel(true)
                            aiViewModel.runEditorAction(
                                action = action,
                                tab = tab,
                                selection = viewModel.editorController.selectionInfo(),
                                extraInstruction = actionInstructionInput,
                                projectRoot = state.projectRoot,
                            )
                        }
                        pendingActionPrompt = null
                    },
                ) { Text("Run") }
            },
            dismissButton = {
                TextButton(onClick = { pendingActionPrompt = null }) { Text("Cancel") }
            },
        )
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
