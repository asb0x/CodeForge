package io.codeforge.android

import android.content.Context
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.ai.config.AiConfigRepository
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.indexer.ProjectContextManager
import io.codeforge.android.core.designsystem.CodeForgeThemeId
import io.codeforge.android.core.designsystem.colorsForTheme
import io.codeforge.android.core.editor.BuiltInLanguageServerProvider
import io.codeforge.android.core.editor.CodeEditorController
import io.codeforge.android.core.editor.DiagnosticItem
import io.codeforge.android.core.editor.DocumentSymbol
import io.codeforge.android.core.editor.EditorSymbolExtractor
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.editor.LanguageSupportManager
import io.codeforge.android.core.git.GitCredentialStore
import io.codeforge.android.core.git.GitCredentials
import io.codeforge.android.core.git.GitRepository
import io.codeforge.android.core.git.GitRepositorySummary
import io.codeforge.android.core.runtime.AnsiStreamParser
import io.codeforge.android.core.runtime.DynamicInstallEvent
import io.codeforge.android.core.runtime.DynamicRuntimeManager
import io.codeforge.android.core.runtime.NativeExecRunner
import io.codeforge.android.core.runtime.ParsedProblemLocation
import io.codeforge.android.core.runtime.ProblemLinkParser
import io.codeforge.android.core.runtime.RunEvent
import io.codeforge.android.core.runtime.RunRequest
import io.codeforge.android.core.runtime.RunnerRegistry
import io.codeforge.android.core.runtime.RuntimeKind
import io.codeforge.android.core.runtime.RuntimeModuleStatus
import io.codeforge.android.core.runtime.StagedFileChange
import io.codeforge.android.core.runtime.TermuxRunner
import io.codeforge.android.core.runtime.TermuxStatus
import io.codeforge.android.core.runtime.WebPreviewServer
import io.codeforge.android.core.storage.CodeLanguage
import io.codeforge.android.core.storage.DraftStorage
import io.codeforge.android.core.storage.FileDraftSnapshot
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectNode
import io.codeforge.android.core.storage.ProjectRoot
import io.codeforge.android.core.storage.ProjectSearchEngine
import io.codeforge.android.core.storage.SearchMatch
import io.codeforge.android.core.storage.SettingsRepository
import io.codeforge.android.core.storage.UserSettings
import io.codeforge.android.feature.explorer.ExplorerTab
import io.codeforge.android.feature.explorer.TreeRowItem
import io.codeforge.android.feature.palette.PaletteEntry
import io.codeforge.android.feature.terminal.SheetDetent
import io.codeforge.android.feature.terminal.TerminalLineItem
import io.codeforge.android.feature.terminal.TerminalTab
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

enum class RunPillPhase { IDLE, RUNNING, SUCCESS, ERROR }

data class MainUiState(
    val settings: UserSettings = UserSettings(),
    val projectRoot: ProjectRoot? = null,
    val treeRows: List<TreeRowItem> = emptyList(),
    val selectedTreeUris: Set<String> = emptySet(),
    val explorerTab: ExplorerTab = ExplorerTab.FILES,
    val tabs: List<EditorTabState> = emptyList(),
    val activeTabUri: String? = null,
    val currentSymbols: List<DocumentSymbol> = emptyList(),
    val allProjectFiles: List<ProjectNode> = emptyList(),
    // Search
    val searchQuery: String = "",
    val searchRegex: Boolean = false,
    val searchResults: List<SearchMatch> = emptyList(),
    val isSearching: Boolean = false,
    val showFindInFile: Boolean = false,
    // Palette & Settings
    val showCommandPalette: Boolean = false,
    val palettePrefix: String = "",
    val isBootstrapping: Boolean = true,
    val showSettings: Boolean = false,
    val showOnboarding: Boolean = false,
    // Bottom sheet & Execution
    val sheetDetent: SheetDetent = SheetDetent.COLLAPSED,
    val terminalTab: TerminalTab = TerminalTab.TERMINAL,
    val terminalLines: List<TerminalLineItem> = emptyList(),
    val runtimeProblems: List<ParsedProblemLocation> = emptyList(),
    val runPhase: RunPillPhase = RunPillPhase.IDLE,
    val runElapsedMs: Long = 0L,
    val lastRunSummary: String = "",
    val lastExitCode: Int? = null,
    val stagedChanges: List<StagedFileChange> = emptyList(),
    val missingRuntimePrompt: RuntimeKind? = null,
    val runtimeStatuses: List<RuntimeModuleStatus> = emptyList(),
    val runtimeInstallProgress: String? = null,
    val termuxStatus: TermuxStatus = TermuxStatus(false, false),
    val previewUrl: String? = null,
    // Git
    val gitSummary: GitRepositorySummary = GitRepositorySummary(isInitialized = false),
    val gitDiffText: String? = null,
    val gitBusy: Boolean = false,
    val gitStatusMessage: String? = null,
    val statusBanner: String? = null,
    // AI Workspace
    val showAiPanel: Boolean = false,
    val showAiReview: Boolean = false,
    val showAiSettings: Boolean = false,
    val hasEditorSelection: Boolean = false,
) {
    val activeTab: EditorTabState?
        get() = tabs.firstOrNull { it.uriString == activeTabUri }
}

@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: CodeForgeDispatchers,
    private val settingsRepository: SettingsRepository,
    private val fileRepository: ProjectFileRepository,
    private val draftStorage: DraftStorage,
    private val searchEngine: ProjectSearchEngine,
    val languageSupportManager: LanguageSupportManager,
    val lspProvider: BuiltInLanguageServerProvider,
    private val runtimeManager: DynamicRuntimeManager,
    private val runnerRegistry: RunnerRegistry,
    private val termuxRunner: TermuxRunner,
    private val webPreviewServer: WebPreviewServer,
    private val gitRepository: GitRepository,
    private val gitCredentialStore: GitCredentialStore,
    private val projectContextManager: ProjectContextManager,
    private val aiConfigRepository: AiConfigRepository,
) : ViewModel() {

    val editorController = CodeEditorController()

    val settingsFlow: StateFlow<UserSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val expandedDirUris = mutableSetOf<String>()
    private val dirChildrenCache = mutableMapOf<String, List<ProjectNode>>()
    private val lineIdGen = AtomicLong(1L)
    private var ansiParser = AnsiStreamParser()
    private var searchJob: Job? = null
    private var runJob: Job? = null
    private var activeStdinChannel: kotlinx.coroutines.channels.Channel<String>? = null
    private var autoSaveJob: Job? = null
    private var statusResetJob: Job? = null
    private var lastStagedDir: File? = null
    private var preRunSnapshot: Map<String, String> = emptyMap()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { s ->
                val theme = CodeForgeThemeId.fromKey(s.themeKey)
                val colors = colorsForTheme(theme)
                ansiParser = AnsiStreamParser(defaultForeground = colors.onSurface)
                _uiState.update {
                    it.copy(
                        settings = s,
                        isBootstrapping = false,
                        showOnboarding = !s.onboardingCompleted && it.projectRoot == null,
                    )
                }
            }
        }
        refreshEnvironmentStatuses()
        restoreLastProjectIfAvailable()
    }

    private fun restoreLastProjectIfAvailable() {
        viewModelScope.launch {
            val firstSettings = settingsRepository.settings.first()
            val uri = firstSettings.lastProjectUri ?: return@launch
            when (val res = fileRepository.resolveExistingProject(uri)) {
                is AppResult.Success -> onProjectOpened(res.value)
                is AppResult.Error -> Unit
            }
        }
    }

    fun refreshEnvironmentStatuses() {
        viewModelScope.launch(dispatchers.io) {
            val runtimes = runtimeManager.statusForAll()
            val termux = termuxRunner.checkStatus()
            _uiState.update {
                it.copy(
                    runtimeStatuses = runtimes,
                    termuxStatus = termux,
                )
            }
        }
    }

    fun selectTheme(themeId: CodeForgeThemeId) {
        viewModelScope.launch { settingsRepository.setThemeKey(themeId.storageKey) }
    }

    fun setFontSize(sizeSp: Float) {
        viewModelScope.launch { settingsRepository.setEditorFontSizeSp(sizeSp) }
    }

    fun setLigatures(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLigaturesEnabled(enabled) }
    }

    fun setTabWidth(width: Int) {
        viewModelScope.launch { settingsRepository.setTabWidth(width) }
    }

    fun setAutoSave(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoSaveEnabled(enabled) }
    }

    fun setWordWrap(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWordWrapEnabled(enabled) }
    }

    fun setPreferTermux(prefer: Boolean) {
        viewModelScope.launch { settingsRepository.setPreferTermuxRunner(prefer) }
    }

    fun openSafFolder(treeUri: Uri) {
        viewModelScope.launch {
            when (val res = fileRepository.openSafTree(treeUri)) {
                is AppResult.Success -> onProjectOpened(res.value)
                is AppResult.Error -> showBanner(res.message)
            }
        }
    }

    fun createSampleProject() {
        viewModelScope.launch {
            when (val res = fileRepository.createSampleProject()) {
                is AppResult.Success -> onProjectOpened(res.value)
                is AppResult.Error -> showBanner(res.message)
            }
        }
    }

    private suspend fun onProjectOpened(root: ProjectRoot) {
        settingsRepository.setLastProjectUri(root.rootUriString)
        expandedDirUris.clear()
        dirChildrenCache.clear()
        _uiState.update {
            it.copy(
                projectRoot = root,
                showOnboarding = false,
                tabs = emptyList(),
                activeTabUri = null,
            )
        }
        loadDirectory(root.rootUriString, "")
        refreshGitSummary()
        viewModelScope.launch {
            val ws = aiConfigRepository.settings.first()
            val rules = ws.projectPrivacyRules[root.rootUriString] ?: ProjectPrivacyRules()
            projectContextManager.startIncrementalIndex(root, rules)
        }
        // Auto-open src/main.py or first source file on initial open
        val rootChildren = dirChildrenCache[root.rootUriString].orEmpty()
        val srcDir = rootChildren.firstOrNull { it.isDirectory && it.name == "src" }
        if (srcDir != null) {
            expandedDirUris.add(srcDir.uriString)
            loadDirectory(srcDir.uriString, srcDir.relativePath)
            val srcFiles = dirChildrenCache[srcDir.uriString].orEmpty()
            val entry = srcFiles.firstOrNull { it.name == "main.py" } ?: srcFiles.firstOrNull { !it.isDirectory }
            if (entry != null) openFile(entry)
        } else {
            val firstFile = rootChildren.firstOrNull { !it.isDirectory }
            if (firstFile != null) openFile(firstFile)
        }
    }

    private suspend fun loadDirectory(parentUri: String, relPath: String, forceRefresh: Boolean = false) {
        when (val res = fileRepository.listChildren(parentUri, relPath, forceRefresh)) {
            is AppResult.Success -> {
                dirChildrenCache[parentUri] = res.value
                rebuildTreeRows()
            }
            is AppResult.Error -> showBanner(res.message)
        }
    }

    private fun rebuildTreeRows() {
        val root = _uiState.value.projectRoot ?: return
        val rows = mutableListOf<TreeRowItem>()
        val flatFiles = mutableListOf<ProjectNode>()

        fun walk(parentUri: String, depth: Int) {
            val children = dirChildrenCache[parentUri].orEmpty()
            for (node in children) {
                val expanded = node.isDirectory && node.uriString in expandedDirUris
                rows += TreeRowItem(node, depth, expanded)
                if (node.isDirectory) {
                    if (expanded) walk(node.uriString, depth + 1)
                } else {
                    flatFiles += node
                }
            }
        }
        walk(root.rootUriString, 0)
        _uiState.update { it.copy(treeRows = rows, allProjectFiles = flatFiles) }
    }

    fun toggleExpandDir(node: ProjectNode) {
        if (!node.isDirectory) return
        viewModelScope.launch {
            if (node.uriString in expandedDirUris) {
                expandedDirUris.remove(node.uriString)
                rebuildTreeRows()
            } else {
                expandedDirUris.add(node.uriString)
                loadDirectory(node.uriString, node.relativePath)
            }
        }
    }

    fun refreshTree() {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            fileRepository.invalidateCache()
            loadDirectory(root.rootUriString, "", forceRefresh = true)
            for (dirUri in expandedDirUris.toList()) {
                val rel = _uiState.value.treeRows.firstOrNull { it.node.uriString == dirUri }?.node?.relativePath.orEmpty()
                loadDirectory(dirUri, rel, forceRefresh = true)
            }
        }
    }

    fun openFile(node: ProjectNode) {
        if (node.isDirectory) return
        val existing = _uiState.value.tabs.firstOrNull { it.uriString == node.uriString }
        if (existing != null) {
            switchTab(existing.uriString)
            return
        }
        viewModelScope.launch {
            val diskRes = fileRepository.readTextFile(node.uriString)
            if (diskRes !is AppResult.Success) {
                showBanner((diskRes as AppResult.Error).message)
                return@launch
            }
            val diskText = diskRes.value
            val draft = draftStorage.loadDraft(node.uriString)
            val content = if (draft != null && draft.isDirty) draft.content else diskText
            val lang = CodeLanguage.detect(node.name, content.lineSequence().firstOrNull())
            val tab = EditorTabState(
                uriString = node.uriString,
                fileName = node.name,
                relativePath = node.relativePath,
                language = lang,
                content = content,
                savedContent = diskText,
                cursorLine = draft?.cursorLine ?: 0,
                cursorColumn = draft?.cursorColumn ?: 0,
                isDirty = draft?.isDirty == true,
            )
            _uiState.update { state ->
                state.copy(
                    tabs = state.tabs + tab,
                    activeTabUri = tab.uriString,
                    currentSymbols = EditorSymbolExtractor.extractSymbols(content, lang),
                )
            }
            lspProvider.analyzeBuffer(tab.uriString, tab.fileName, lang, content)
        }
    }

    fun switchTab(uriString: String) {
        val tab = _uiState.value.tabs.firstOrNull { it.uriString == uriString } ?: return
        _uiState.update {
            it.copy(
                activeTabUri = uriString,
                currentSymbols = EditorSymbolExtractor.extractSymbols(tab.content, tab.language),
            )
        }
    }

    fun closeTab(uriString: String) {
        viewModelScope.launch {
            val tab = _uiState.value.tabs.firstOrNull { it.uriString == uriString }
            if (tab != null && tab.isDirty && _uiState.value.settings.autoSaveEnabled) {
                saveTabInternal(tab)
            }
            _uiState.update { state ->
                val remaining = state.tabs.filterNot { it.uriString == uriString }
                val nextActive = if (state.activeTabUri == uriString) remaining.lastOrNull()?.uriString else state.activeTabUri
                val nextTab = remaining.firstOrNull { it.uriString == nextActive }
                state.copy(
                    tabs = remaining,
                    activeTabUri = nextActive,
                    currentSymbols = nextTab?.let { EditorSymbolExtractor.extractSymbols(it.content, it.language) }.orEmpty(),
                )
            }
            lspProvider.clearDiagnosticsFor(uriString)
        }
    }

    fun onEditorContentChanged(uriString: String, newText: String) {
        val tab = _uiState.value.tabs.firstOrNull { it.uriString == uriString } ?: return
        val dirty = newText != tab.savedContent
        val updatedTab = tab.copy(content = newText, isDirty = dirty)
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { if (it.uriString == uriString) updatedTab else it },
                currentSymbols = if (state.activeTabUri == uriString) {
                    EditorSymbolExtractor.extractSymbols(newText, updatedTab.language)
                } else {
                    state.currentSymbols
                },
            )
        }
        lspProvider.analyzeBuffer(uriString, updatedTab.fileName, updatedTab.language, newText)

        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(550)
            draftStorage.saveDraft(
                FileDraftSnapshot(
                    uriString = uriString,
                    content = newText,
                    cursorLine = updatedTab.cursorLine,
                    cursorColumn = updatedTab.cursorColumn,
                    isDirty = dirty,
                ),
            )
            if (_uiState.value.settings.autoSaveEnabled && dirty) {
                saveTabInternal(updatedTab)
            }
        }
    }

    fun onEditorCursorChanged(uriString: String, line: Int, col: Int) {
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map {
                    if (it.uriString == uriString) it.copy(cursorLine = line, cursorColumn = col) else it
                },
            )
        }
    }

    fun onEditorSelectionChanged(uriString: String, hasSelection: Boolean) {
        if (_uiState.value.activeTabUri != uriString) return
        _uiState.update { it.copy(hasEditorSelection = hasSelection) }
    }

    fun applyExternalContentUpdate(uriString: String, newContent: String, banner: String) {
        editorController.replaceDocumentText(uriString, newContent)
        val root = _uiState.value.projectRoot
        val updatedTab = _uiState.value.tabs.firstOrNull { it.uriString == uriString }
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map {
                    if (it.uriString == uriString) {
                        it.copy(content = newContent, savedContent = newContent, isDirty = false)
                    } else {
                        it
                    }
                },
                currentSymbols = if (state.activeTabUri == uriString && updatedTab != null) {
                    EditorSymbolExtractor.extractSymbols(newContent, updatedTab.language)
                } else {
                    state.currentSymbols
                },
                statusBanner = banner,
            )
        }
        if (updatedTab != null) {
            lspProvider.analyzeBuffer(uriString, updatedTab.fileName, updatedTab.language, newContent)
            viewModelScope.launch {
                draftStorage.clearDraft(uriString)
                if (root != null) {
                    val ws = aiConfigRepository.settings.first()
                    val rules = ws.projectPrivacyRules[root.rootUriString] ?: ProjectPrivacyRules()
                    projectContextManager.reindexFile(root, updatedTab.relativePath, uriString, newContent, rules)
                }
                refreshGitSummary()
            }
        }
    }

    fun saveActiveFile() {
        val tab = _uiState.value.activeTab ?: return
        viewModelScope.launch {
            saveTabInternal(tab)
            showBanner("Saved ${tab.fileName}")
        }
    }

    private suspend fun saveTabInternal(tab: EditorTabState) {
        val text = if (_uiState.value.activeTabUri == tab.uriString) {
            editorController.currentText() ?: tab.content
        } else {
            tab.content
        }
        when (val res = fileRepository.writeTextFile(tab.uriString, text)) {
            is AppResult.Success -> {
                draftStorage.clearDraft(tab.uriString)
                _uiState.update { state ->
                    state.copy(
                        tabs = state.tabs.map {
                            if (it.uriString == tab.uriString) it.copy(content = text, savedContent = text, isDirty = false) else it
                        },
                    )
                }
                if (tab.language == CodeLanguage.HTML || tab.language == CodeLanguage.CSS || tab.language == CodeLanguage.JAVASCRIPT) {
                    webPreviewServer.notifyFileChanged()
                }
                _uiState.value.projectRoot?.let { root ->
                    val ws = aiConfigRepository.settings.first()
                    val rules = ws.projectPrivacyRules[root.rootUriString] ?: ProjectPrivacyRules()
                    projectContextManager.reindexFile(root, tab.relativePath, tab.uriString, text, rules)
                }
                refreshGitSummary()
            }
            is AppResult.Error -> showBanner(res.message)
        }
    }

    fun toggleTreeMultiSelect(node: ProjectNode) {
        _uiState.update { state ->
            val next = if (node.uriString in state.selectedTreeUris) {
                state.selectedTreeUris - node.uriString
            } else {
                state.selectedTreeUris + node.uriString
            }
            state.copy(selectedTreeUris = next)
        }
    }

    fun clearTreeSelection() {
        _uiState.update { it.copy(selectedTreeUris = emptySet()) }
    }

    fun createFile(parentUri: String, parentRel: String, name: String) {
        viewModelScope.launch {
            when (val res = fileRepository.createFile(parentUri, parentRel, name)) {
                is AppResult.Success -> {
                    loadDirectory(parentUri, parentRel, forceRefresh = true)
                    openFile(res.value)
                }
                is AppResult.Error -> showBanner(res.message)
            }
        }
    }

    fun createFolder(parentUri: String, parentRel: String, name: String) {
        viewModelScope.launch {
            when (val res = fileRepository.createDirectory(parentUri, parentRel, name)) {
                is AppResult.Success -> loadDirectory(parentUri, parentRel, forceRefresh = true)
                is AppResult.Error -> showBanner(res.message)
            }
        }
    }

    fun renameNode(node: ProjectNode, newName: String) {
        viewModelScope.launch {
            when (val res = fileRepository.renameNode(node, newName)) {
                is AppResult.Success -> {
                    clearTreeSelection()
                    refreshTree()
                }
                is AppResult.Error -> showBanner(res.message)
            }
        }
    }

    fun deleteNodes(nodes: List<ProjectNode>) {
        viewModelScope.launch {
            nodes.forEach { fileRepository.deleteNode(it) }
            clearTreeSelection()
            refreshTree()
        }
    }

    fun updateSearch(query: String, useRegex: Boolean) {
        _uiState.update { it.copy(searchQuery = query, searchRegex = useRegex) }
        searchJob?.cancel()
        val root = _uiState.value.projectRoot ?: return
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = true) }
            searchEngine.search(root, query, useRegex).collect { hit ->
                _uiState.update { it.copy(searchResults = it.searchResults + hit) }
            }
            _uiState.update { it.copy(isSearching = false) }
        }
    }

    fun openFileAndJump(uriString: String, line: Int, column: Int) {
        val node = _uiState.value.allProjectFiles.firstOrNull { it.uriString == uriString }
            ?: _uiState.value.treeRows.firstOrNull { it.node.uriString == uriString }?.node
        if (node != null) {
            openFile(node)
        }
        viewModelScope.launch {
            delay(80)
            editorController.jumpTo(line, column)
        }
    }

    fun jumpToProblem(problem: ParsedProblemLocation) {
        val targetName = problem.filePath.substringAfterLast('/')
        val match = _uiState.value.tabs.firstOrNull {
            it.relativePath == problem.filePath || it.fileName == targetName
        }?.uriString
            ?: _uiState.value.allProjectFiles.firstOrNull {
                it.relativePath == problem.filePath || it.name == targetName
            }?.uriString
        if (match != null) {
            openFileAndJump(match, problem.line, problem.column)
        } else {
            editorController.jumpTo(problem.line, problem.column)
        }
    }

    fun runOrStopActiveFile() {
        if (_uiState.value.runPhase == RunPillPhase.RUNNING) {
            stopActiveRun()
            return
        }
        val tab = _uiState.value.activeTab ?: return
        val root = _uiState.value.projectRoot

        viewModelScope.launch {
            if (tab.isDirty) saveTabInternal(tab)

            // Tier 3 HTML live preview
            if (tab.language == CodeLanguage.HTML && root != null) {
                val url = webPreviewServer.start(root, tab.relativePath.ifBlank { tab.fileName })
                _uiState.update {
                    it.copy(
                        previewUrl = url,
                        terminalTab = TerminalTab.PREVIEW,
                        sheetDetent = SheetDetent.PEEK,
                        lastRunSummary = "Web preview serving $url",
                        lastExitCode = 0,
                    )
                }
                flashRunPhase(RunPillPhase.SUCCESS)
                return@launch
            }

            val preferTermux = _uiState.value.settings.preferTermuxRunner
            val kind = RuntimeKind.forLanguage(tab.language)
            if (!preferTermux && kind != null && runtimeManager.resolveExecutable(kind) == null) {
                _uiState.update { it.copy(missingRuntimePrompt = kind) }
                return@launch
            }

            val runner = runnerRegistry.selectRunner(tab.language, preferTermux)
            if (runner == null) {
                showBanner("No runner available for ${tab.language.displayName}")
                return@launch
            }

            ansiParser.reset()
            _uiState.update {
                it.copy(
                    sheetDetent = SheetDetent.PEEK,
                    terminalTab = TerminalTab.TERMINAL,
                    runPhase = RunPillPhase.RUNNING,
                    runElapsedMs = 0L,
                    runtimeProblems = emptyList(),
                    stagedChanges = emptyList(),
                )
            }
            appendTerminalLine("$ ${tab.fileName} (${runner.id})", isStderr = false)

            val startNs = System.nanoTime()
            val timerJob = launch {
                while (true) {
                    delay(40)
                    _uiState.update { it.copy(runElapsedMs = (System.nanoTime() - startNs) / 1_000_000L) }
                }
            }

            val stdinPipe = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            activeStdinChannel = stdinPipe

            runJob = launch {
                runner.run(
                    RunRequest(
                        fileUriString = tab.uriString,
                        fileName = tab.fileName,
                        relativePath = tab.relativePath,
                        language = tab.language,
                        projectRoot = root,
                        timeoutSeconds = _uiState.value.settings.runTimeoutSeconds,
                        preferTermux = preferTermux,
                        stdinChannel = stdinPipe,
                    ),
                ).collect { event ->
                    when (event) {
                        is RunEvent.Info -> appendTerminalLine(event.message, isStderr = false)
                        is RunEvent.Stdout -> appendChunkLines(event.bytes.toString(Charsets.UTF_8), isStderr = false)
                        is RunEvent.Stderr -> appendChunkLines(event.bytes.toString(Charsets.UTF_8), isStderr = true)
                        is RunEvent.Exit -> {
                            timerJob.cancel()
                            val staged = event.stagedDir
                            lastStagedDir = staged
                            val changes = if (root?.isSafTree == true && staged != null) {
                                NativeExecRunner.detectStagedChanges(preRunSnapshot, staged)
                            } else {
                                emptyList()
                            }
                            _uiState.update {
                                it.copy(
                                    runElapsedMs = event.durationMs,
                                    lastExitCode = event.code,
                                    lastRunSummary = "${tab.fileName} finished in ${event.durationMs} ms",
                                    stagedChanges = changes,
                                )
                            }
                            appendTerminalLine("[exit ${event.code} in ${event.durationMs} ms]", isStderr = event.code != 0)
                            flashRunPhase(if (event.code == 0) RunPillPhase.SUCCESS else RunPillPhase.ERROR)
                        }
                        is RunEvent.Failure -> {
                            timerJob.cancel()
                            appendTerminalLine("[error] ${event.message}", isStderr = true)
                            _uiState.update {
                                it.copy(
                                    lastExitCode = -1,
                                    lastRunSummary = event.message,
                                )
                            }
                            flashRunPhase(RunPillPhase.ERROR)
                        }
                    }
                }
            }
        }
    }

    private fun stopActiveRun() {
        activeStdinChannel?.close()
        activeStdinChannel = null
        runJob?.cancel()
        _uiState.update { it.copy(runPhase = RunPillPhase.ERROR) }
        appendTerminalLine("[stopped by user]", isStderr = true)
        flashRunPhase(RunPillPhase.ERROR)
    }

    fun sendTerminalStdin(line: String) {
        val sent = activeStdinChannel?.trySend(line)?.isSuccess == true
        if (sent) {
            appendTerminalLine("> $line", isStderr = false)
        } else {
            appendTerminalLine("[no active process accepting stdin]", isStderr = true)
        }
    }

    private fun flashRunPhase(phase: RunPillPhase) {
        statusResetJob?.cancel()
        _uiState.update { it.copy(runPhase = phase) }
        statusResetJob = viewModelScope.launch {
            delay(2000)
            _uiState.update { it.copy(runPhase = RunPillPhase.IDLE) }
        }
    }

    private fun appendChunkLines(text: String, isStderr: Boolean) {
        text.split('\n').forEach { line ->
            if (line.isNotEmpty()) appendTerminalLine(line, isStderr)
        }
    }

    private fun appendTerminalLine(rawLine: String, isStderr: Boolean) {
        val styled = ansiParser.parseChunk(rawLine)
        val problem = ProblemLinkParser.parseLine(rawLine)
        val item = TerminalLineItem(
            id = lineIdGen.getAndIncrement(),
            styled = styled,
            isStderr = isStderr,
            problemLocation = problem,
        )
        _uiState.update { state ->
            val kept = if (state.terminalLines.size > 2000) state.terminalLines.drop(500) else state.terminalLines
            state.copy(
                terminalLines = kept + item,
                runtimeProblems = if (problem != null) state.runtimeProblems + problem else state.runtimeProblems,
            )
        }
    }

    fun clearTerminal() {
        ansiParser.reset()
        _uiState.update { it.copy(terminalLines = emptyList(), runtimeProblems = emptyList()) }
    }

    fun installDynamicRuntime(kind: RuntimeKind) {
        _uiState.update { it.copy(missingRuntimePrompt = null) }
        viewModelScope.launch {
            runtimeManager.installModule(kind).collect { ev ->
                val label = when (ev) {
                    is DynamicInstallEvent.Downloading ->
                        "Downloading ${kind.displayName}: ${(ev.bytesDownloaded * 100 / ev.totalBytes)}%"
                    DynamicInstallEvent.Installing -> "Installing ${kind.displayName}…"
                    DynamicInstallEvent.Installed -> {
                        refreshEnvironmentStatuses()
                        "${kind.displayName} ready!"
                    }
                    DynamicInstallEvent.Canceled -> "${kind.displayName} install canceled"
                    is DynamicInstallEvent.Failed -> ev.message
                }
                _uiState.update { it.copy(runtimeInstallProgress = label) }
            }
        }
    }

    fun uninstallDynamicRuntime(kind: RuntimeKind) {
        runtimeManager.requestUninstall(kind)
        refreshEnvironmentStatuses()
        showBanner("Scheduled removal of ${kind.displayName}")
    }

    fun dismissMissingRuntimePrompt() {
        _uiState.update { it.copy(missingRuntimePrompt = null) }
    }

    fun syncStagedChangesToSaf() {
        val root = _uiState.value.projectRoot ?: return
        val changes = _uiState.value.stagedChanges
        viewModelScope.launch {
            var synced = 0
            for (ch in changes) {
                val existing = _uiState.value.allProjectFiles.firstOrNull { it.relativePath == ch.relativePath }
                val text = ch.stagedFile.readText(Charsets.UTF_8)
                if (existing != null) {
                    if (fileRepository.writeTextFile(existing.uriString, text) is AppResult.Success) synced++
                } else {
                    val fileName = ch.relativePath.substringAfterLast('/')
                    val created = fileRepository.createFile(root.rootUriString, "", fileName)
                    if (created is AppResult.Success) {
                        if (fileRepository.writeTextFile(created.value.uriString, text) is AppResult.Success) synced++
                    }
                }
            }
            _uiState.update { it.copy(stagedChanges = emptyList()) }
            refreshTree()
            showBanner("Synced $synced staged file(s)")
        }
    }

    fun discardStagedChanges() {
        lastStagedDir?.deleteRecursively()
        _uiState.update { it.copy(stagedChanges = emptyList()) }
    }

    // Git actions
    fun refreshGitSummary() {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            when (val res = gitRepository.summary(root, context.filesDir)) {
                is AppResult.Success -> _uiState.update { it.copy(gitSummary = res.value) }
                is AppResult.Error -> _uiState.update { it.copy(gitStatusMessage = res.message) }
            }
        }
    }

    fun gitInit() {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(gitBusy = true) }
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            if (root.isSafTree) gitRepository.syncFromSaf(root, dir)
            when (val res = gitRepository.init(dir)) {
                is AppResult.Success -> _uiState.update { it.copy(gitStatusMessage = "Initialized Git repo") }
                is AppResult.Error -> _uiState.update { it.copy(gitStatusMessage = res.message) }
            }
            _uiState.update { it.copy(gitBusy = false) }
            refreshGitSummary()
        }
    }

    fun gitSyncSaf() {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(gitBusy = true) }
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            val res = gitRepository.syncFromSaf(root, dir)
            val msg = when (res) {
                is AppResult.Success -> "Synced ${res.value} files from SAF"
                is AppResult.Error -> res.message
            }
            _uiState.update { it.copy(gitBusy = false, gitStatusMessage = msg) }
            refreshGitSummary()
        }
    }

    fun gitStage(path: String) {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            gitRepository.stage(dir, path)
            refreshGitSummary()
        }
    }

    fun gitUnstage(path: String) {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            gitRepository.unstage(dir, path)
            refreshGitSummary()
        }
    }

    fun gitCommit(message: String) {
        val root = _uiState.value.projectRoot ?: return
        val s = _uiState.value.settings
        viewModelScope.launch {
            _uiState.update { it.copy(gitBusy = true) }
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            val res = gitRepository.commit(dir, message, s.gitUserName, s.gitUserEmail)
            val msg = when (res) {
                is AppResult.Success -> "Committed ${res.value}"
                is AppResult.Error -> res.message
            }
            _uiState.update { it.copy(gitBusy = false, gitStatusMessage = msg) }
            refreshGitSummary()
        }
    }

    fun gitOpenDiff(path: String) {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            when (val res = gitRepository.diff(dir, path)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(gitDiffText = res.value.ifBlank { "No diff (untracked or staged new file)" })
                }
                is AppResult.Error -> _uiState.update { it.copy(gitStatusMessage = res.message) }
            }
        }
    }

    fun gitDismissDiff() {
        _uiState.update { it.copy(gitDiffText = null) }
    }

    fun gitCheckoutBranch(branch: String, create: Boolean) {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            when (val res = gitRepository.checkoutBranch(dir, branch, create)) {
                is AppResult.Success -> _uiState.update { it.copy(gitStatusMessage = "Switched to $branch") }
                is AppResult.Error -> _uiState.update { it.copy(gitStatusMessage = res.message) }
            }
            refreshGitSummary()
        }
    }

    fun gitPull() {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(gitBusy = true) }
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            val res = gitRepository.pull(dir) { prog ->
                _uiState.update { it.copy(gitStatusMessage = prog) }
            }
            _uiState.update {
                it.copy(
                    gitBusy = false,
                    gitStatusMessage = if (res is AppResult.Success) "Pull complete" else (res as AppResult.Error).message,
                )
            }
            refreshGitSummary()
        }
    }

    fun gitPush() {
        val root = _uiState.value.projectRoot ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(gitBusy = true) }
            val dir = gitRepository.resolveWorkingDir(root, context.filesDir)
            val res = gitRepository.push(dir) { prog ->
                _uiState.update { it.copy(gitStatusMessage = prog) }
            }
            _uiState.update {
                it.copy(
                    gitBusy = false,
                    gitStatusMessage = if (res is AppResult.Success) "Push complete" else (res as AppResult.Error).message,
                )
            }
        }
    }

    fun saveGitIdentity(name: String, email: String, token: String) {
        viewModelScope.launch {
            settingsRepository.setGitIdentity(name, email)
            if (token.isNotBlank()) {
                gitCredentialStore.save(GitCredentials(name.ifBlank { "token" }, token.trim()))
            }
            showBanner("Saved Git identity")
        }
    }

    // Navigation & UI state helpers
    fun setExplorerTab(tab: ExplorerTab) = _uiState.update { it.copy(explorerTab = tab) }
    fun setSheetDetent(detent: SheetDetent) = _uiState.update { it.copy(sheetDetent = detent) }
    fun setTerminalTab(tab: TerminalTab) = _uiState.update { it.copy(terminalTab = tab) }
    fun openPalette(prefix: String = "") = _uiState.update { it.copy(showCommandPalette = true, palettePrefix = prefix) }
    fun closePalette() = _uiState.update { it.copy(showCommandPalette = false) }
    fun setShowSettings(show: Boolean) = _uiState.update { it.copy(showSettings = show) }
    fun setShowAiPanel(show: Boolean) = _uiState.update { it.copy(showAiPanel = show) }
    fun setShowAiReview(show: Boolean) = _uiState.update { it.copy(showAiReview = show) }
    fun setShowAiSettings(show: Boolean) = _uiState.update { it.copy(showAiSettings = show) }
    fun toggleAiPanel() = _uiState.update { it.copy(showAiPanel = !it.showAiPanel) }
    fun toggleFindInFile() = _uiState.update { it.copy(showFindInFile = !it.showFindInFile) }
    fun dismissBanner() = _uiState.update { it.copy(statusBanner = null) }

    fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
    }

    fun paletteCommands(): List<PaletteEntry.Command> = listOf(
        PaletteEntry.Command("ai_chat", "AI: Open Workspace Chat", "Ask AI with file/project context"),
        PaletteEntry.Command("ai_explain", "AI: Explain Code / Selection", "Explain active file or selection"),
        PaletteEntry.Command("ai_refactor", "AI: Refactor Selection", "Propose diff patch for selection"),
        PaletteEntry.Command("ai_docs", "AI: Generate Docs", "Propose documentation comments"),
        PaletteEntry.Command("ai_convert", "AI: Convert Language", "Convert selection to target language"),
        PaletteEntry.Command("ai_fix_error", "AI: Diagnose & Fix Last Error", "Analyze terminal trace and propose fix"),
        PaletteEntry.Command("ai_agent", "AI: Open Autonomous Agent", "Plan, edit with approval, and verify"),
        PaletteEntry.Command("ai_review", "AI: Code Review & Generate Tests", "Security/bug review and unit test generator"),
        PaletteEntry.Command("ai_settings", "AI: Models, Keys & Privacy Settings", "Configure cloud/local AI and index"),
        PaletteEntry.Command("run", "Run Active File", "Execute with native/Termux/preview", "▶"),
        PaletteEntry.Command("save", "Save File", "Write active buffer to disk", "Ctrl+S"),
        PaletteEntry.Command("terminal", "Toggle Terminal Sheet", "Open or collapse bottom sheet"),
        PaletteEntry.Command("find", "Find & Replace in File", "Regex search in current editor", "Ctrl+F"),
        PaletteEntry.Command("comment", "Toggle Line Comment", "Comment/uncomment active line", "Ctrl+/"),
        PaletteEntry.Command("search_project", "Search in Project", "Open project search tab"),
        PaletteEntry.Command("git", "Git Status & Commit", "Open Git drawer tab"),
        PaletteEntry.Command("settings", "Open Settings", "Themes, font, runtimes, Git identity"),
        PaletteEntry.Command("sample", "Create Sample Project", "Generate multi-language starter files"),
        PaletteEntry.Command("theme_mocha", "Theme: Catppuccin Mocha"),
        PaletteEntry.Command("theme_tokyo", "Theme: Tokyo Night"),
        PaletteEntry.Command("theme_amoled", "Theme: AMOLED Black"),
    )

    override fun onCleared() {
        projectContextManager.stopWatching()
        webPreviewServer.stop()
        super.onCleared()
    }
}
