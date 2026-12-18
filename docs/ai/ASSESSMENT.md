# CodeForge Architecture & Feature Assessment

Audited directly against source files and build outputs (not README claims).

## 1. Module Layout & Architecture Rules
- **App**: `:app` (`app/build.gradle.kts`, `MainActivity.kt`, `MainViewModel.kt`, `EditorScreen.kt`, `EditorChrome.kt`, `OnboardingScreen.kt`).
- **Core**: `:core:common`, `:core:designsystem`, `:core:storage`, `:core:editor`, `:core:runtime`, `:core:git` (`settings.gradle.kts`).
- **Feature**: `:feature:explorer`, `:feature:terminal`, `:feature:palette`, `:feature:settings`.
- **Dynamic / Perf**: `:dynamic:runtime_{python,js,c,lua}`, `:benchmark`, `:baselineprofile`.
- **Boundary enforcement**: Root `build.gradle.kts` fails configuration if any `:feature:*` module depends on a sibling `:feature:*` module.

## 2. DI, Navigation & State Pattern
- **DI**: Hilt (`codeforge.android.hilt` convention plugin, `@HiltViewModel` in `MainViewModel.kt`, `@Singleton` services with `@ApplicationContext` and `CodeForgeDispatchers` from `core/common/CoreDispatchers.kt`). **Implemented.**
- **Navigation**: State-driven screen switching in `EditorScreen.kt` (`CodeForgeRoot` switches on `MainUiState.showSettings`, `isBootstrapping`, `showOnboarding`, plus `ModalNavigationDrawer`, `DualDetentBottomSheet`, `CommandPaletteOverlay`). No `NavHost` is used despite `navigation-compose` being in `gradle/libs.versions.toml`. **Implemented** (state-driven).
- **State**: Single-activity UDF via `MainViewModel` exposing `StateFlow<MainUiState>` (`MainViewModel.kt`); structured `AppResult<T>` sealed interface (`CoreDispatchers.kt`); immutable settings via Jetpack DataStore (`SettingsRepository.kt`). **Implemented.**

## 3. Feature Inventory & Evidence

| Area | Status | Evidence & Notes |
|---|---|---|
| **Editor (`sora-editor`, Tree-sitter, TextMate)** | **Implemented** | `CodeEditorHost.kt`, `CodeEditorController.kt`, `LanguageSupportManager.kt`. Tree-sitter loaded for Python, C, C++, JSON; TextMate fallback for others. `CodeEditorController` exposes `currentText()`, `currentCursor()`, `jumpTo()`, search/replace, undo/redo, but does **not** yet expose selection range/selected text extraction. |
| **Symbol extraction** | **Partial** | `EditorSymbolExtractor` (`EditorModels.kt`) uses regex only for Python, JS, Lua, C/C++ (no Kotlin/Java/Go/Rust, no AST chunking or FTS index). |
| **LSP bridge** | **Partial** | `BuiltInLanguageServerProvider` (`CodeForgeLspBridge.kt`) only runs local bracket/quote delimiter checks; `LspStatusState` defines `externalHost`/`externalPort`, but no TCP LSP client exists. |
| **Terminal / Output / Problems / Preview** | **Implemented** | `DualDetentBottomSheet.kt` (`Terminal`, `Output`, `Problems`, `Preview` tabs); `NativeExecRunner.kt` (Tier 1 `lib*_exec.so` with cleared `env`, 5 MB output cap, timeout); `TermuxRunner.kt` (Tier 2 `com.termux.RUN_COMMAND` + `PendingIntent` receiver); `WebPreviewServer.kt` (Tier 3 Ktor CIO bound to `127.0.0.1` + SSE reload); `ProblemLinkParser` (`AnsiStreamParser.kt`) parses `file:line(:col)` and Python tracebacks. |
| **Dynamic Runtimes** | **Partial** | `DynamicRuntimeManager.kt` uses Play Feature Delivery (`SplitInstallManager`), while `README.md` notes `bundletool --local-testing` failed to mount split `.so` libs into `nativeLibraryDir`, falling back to bundling Tier 1 `.so` binaries in base. |
| **Git (JGit + Tink)** | **Implemented** | `GitRepository.kt` (`init`, `status`/`summary`, `stage`, `unstage`, `commit`, `diff`, `checkoutBranch`, `clone`, `pull`, `push`) with SAF staging (`git_staging/`). `GitCredentialStore.kt` encrypts PATs via Google Tink `AES256_GCM` + Android Keystore (`codeforge_git_master_key`). No `stash` or hunk-level patch apply exists yet. |
| **File Manager & Search** | **Implemented** | `ProjectFileRepository.kt` unifies `file://` and SAF `DocumentFile` trees with `LruCache`, CRUD, and `stageProjectToDirectory()`. `DraftStorage.kt` persists unsaved buffers in `filesDir/drafts/`. `ProjectSearchEngine.kt` streams line-by-line regex/substring search over non-ignored dirs. |
| **Network & Security Config** | **Implemented** | `AndroidManifest.xml` sets `usesCleartextTraffic="false"` and `allowBackup="false"`; `network_security_config.xml` permits cleartext only for `127.0.0.1` and `localhost`. `auditManifestPermissions` task (`app/build.gradle.kts`) forbids broad storage/package permissions. |
| **Existing AI Code** | **Missing** | Repository-wide symbol/grep search across `app/`, `core/`, `feature/` found zero AI providers, chat UI, context indexing, diff/patch approval, or AI settings. |
| **Static Analysis (Detekt / Ktlint)** | **Documented-only** | `detekt` and `ktlint` plugins are declared `apply false` in `build.gradle.kts` / `libs.versions.toml`, and `.github/workflows/ci.yml` runs `./gradlew detekt ktlintCheck || true`, but no module applies them (`./gradlew detekt ktlintCheck` fails with `Task 'detekt' not found`). |

## 4. Tests & Build Health (Verified)
- **Unit tests**: 7 suites, 16 tests total (`AppResultTest`: 1, `DesignSystemTest`: 2, `EditorLogicTest`: 4, `GitRepositoryTest`: 1, `RuntimeTests`: 5, `CodeLanguageTest`: 1, `FuzzyMatcherTest`: 2). Executed `./gradlew testDebugUnitTest lint` with `ANDROID_HOME=/home/hsihsa/Android/Sdk`: **BUILD SUCCESSFUL** (0 failures, 0 skipped).
- **Debug APK assembly**: Executed `./gradlew assembleDebug`: **BUILD SUCCESSFUL** (`app`, dynamic modules, `benchmark`, `baselineprofile` all built).
- **Lint**: Android Lint (`abortOnError = true` in `CodeForgeLibraryConventionPlugin.kt`) passed across all modules.
- **SDK setup note**: Repo has no `local.properties`; builds require `ANDROID_HOME=/home/hsihsa/Android/Sdk`.

## 5. Unverified Items
- `androidTest` instrumentation suites (`CodeForgeUiTest.kt`, `DeviceSpikesAndE2ETest.kt`) were not run (no connected emulator/device verified).
- Release build with R8 minification (`:app:bundleRelease` / `:app:assembleRelease`) was not run in Phase 0.
- Tier 2 Termux bridge and Play Feature Delivery split installs were not executed on a physical device.
