# CodeForge: Fast Code & AI IDE

Ultra-fast, lightweight, open-source code editor, local IDE, and **AI Engineering Workspace** for Android, built with Kotlin and Jetpack Compose.

## Features
- **High-performance editor viewport:** Powered by `sora-editor` with Tree-sitter (Python, C, C++, JSON) and TextMate grammars, sticky scroll, code folding, bracket-pair colorization, regex find & replace, multi-cursor, magnifier, and pinch-to-zoom (`JetBrains Mono` & `Inter`).
- **Integrated AI Engineering Workspace (Cloud + Local Models):**
  - **Multi-provider streaming layer (`:core:ai`):** OpenAI-compatible (OpenAI, OpenRouter, LM Studio, llama.cpp server, vLLM, custom), Anthropic, Google Gemini, Ollama (NDJSON), plus an honest On-Device capability stub and device RAM/storage checks.
  - **Incremental Project Context Engine (`:core:context`):** Background Room + FTS5 (with FTS4 fallback) symbol/chunk indexing, syntax-boundary chunking, token budgeting with included-file attribution, and optional embedding reranking.
  - **AI Chat, Selection Actions & Diff Approval (`:feature:ai-chat`, `:core:ai-actions`):** Docked/split streaming chat, Room-persisted sessions, context chips (`Active File`, `Selection`, `Project`), selection actions (`Explain`, `Refactor`, `Generate Docs`, `Convert Language`, `Generate Code`, `Ask`), hunk-level diff accept/reject, SHA-256 stale-patch detection, and atomic apply with one-tap undo.
  - **AI Debugger & Schema-Validated Agent:** Parse compiler/runtime stack traces to propose diff fixes (`Fix AI`) and run bounded, step-capped autonomous agent workflows (`search_code`, `read_file`, `list_dir`, `propose_edit`, policy-gated `run_command`, `git_diff`).
  - **Code Review & Test Generator (`:feature:ai-review`):** Static security pre-scan + AI bug/security/performance review report, plus language-matched unit test generation, local execution, and heuristic coverage gap estimates.
  - **Security & Privacy First:** Android Keystore + Tink AES-256-GCM API key vault, header/secret redaction, default-deny sensitive file filtering (`.env*`, keystores, `.git/`, `local.properties`, secrets), regex + Shannon-entropy secret scanner, prompt-injection boundaries, path-traversal/symlink guard, command safety allowlist + destructive approval gate, `CLOUD` vs `LOCAL` badges, and first-cloud consent dialog. See [SECURITY.md](SECURITY.md) and [docs/ai/SECURITY.md](docs/ai/SECURITY.md).
- **Ergonomic mobile UI:**
  - 38 dp `TopContextBar` with project breadcrumb, modified dot, Git branch pill, AI workspace toggle, terminal toggle, settings, and `⌘K` palette button.
  - 42 dp **Smart Symbol Rail** above the IME with language-aware keys and horizontal swipe-to-move-cursor with haptic line ticks.
  - **Command Palette (`⌘K`)** anchored above the IME with upward-stacking fuzzy results for commands, AI actions, files, symbols (`@`), and go-to-line (`:`).
  - Non-modal **Dual-Detent Bottom Sheet** (`38%` peek / `88%` expanded) with `Terminal | Output | Problems | Preview`.
  - Draggable corner-snap **Floating Run Pill** with live execution timer and status feedback.
- **Three Selectable Themes:** Catppuccin Mocha, Tokyo Night, and AMOLED Black (WCAG AA ≥ 4.5:1 text contrast).
- **Three Execution Tiers:**
  1. **Tier 1 (Local Native Sandbox):** Executes packaged `lib<name>_exec.so` binaries (MicroPython, QuickJS, TinyCC `-run`, Lua 5.4) from `applicationInfo.nativeLibraryDir` with isolated temp staging, 5 MB output cap, and configurable timeout.
  2. **Tier 2 (Termux Bridge):** Optional `com.termux.RUN_COMMAND` integration with `PendingIntent` result receiver.
  3. **Tier 3 (Web Live Preview):** Embedded Ktor CIO HTTP server bound strictly to `127.0.0.1` with SSE live reload.
- **Built-in Git Client:** JGit (`init`, `status`, `diff`, `add`, `commit`, `branch`, `checkout`, `clone`, `pull`, `push`, `log`) with Android Keystore-backed Tink encryption for HTTPS tokens.
- **Privacy First:** Zero ads, zero accounts, opt-in-only telemetry (disabled by default), and no broad storage permissions (`MANAGE_EXTERNAL_STORAGE` is never requested).

## Architecture

```mermaid
flowchart TD
    APP[":app (MainActivity, EditorScreen, MainViewModel)"]
    APP --> FEAT_EXP[":feature:explorer"]
    APP --> FEAT_TERM[":feature:terminal"]
    APP --> FEAT_PAL[":feature:palette"]
    APP --> FEAT_SET[":feature:settings"]
    APP --> FEAT_CHAT[":feature:ai-chat"]
    APP --> FEAT_REV[":feature:ai-review"]
    APP --> FEAT_AISET[":feature:ai-settings"]
    APP -. "Play Feature Delivery" .-> DYN[":dynamic:runtime_{python,js,c,lua}"]

    FEAT_EXP --> CORE_ST[":core:storage"]
    FEAT_EXP --> CORE_GIT[":core:git"]
    FEAT_EXP --> CORE_ED[":core:editor"]
    FEAT_TERM --> CORE_RT[":core:runtime"]
    FEAT_SET --> CORE_RT
    FEAT_SET --> CORE_GIT

    FEAT_CHAT --> CORE_ACT[":core:ai-actions"]
    FEAT_CHAT --> CORE_CTX[":core:context"]
    FEAT_CHAT --> CORE_AI[":core:ai"]
    FEAT_REV --> CORE_ACT
    FEAT_AISET --> CORE_AI
    FEAT_AISET --> CORE_CTX

    CORE_ACT --> CORE_AI
    CORE_ACT --> CORE_CTX
    CORE_ACT --> CORE_ED
    CORE_ACT --> CORE_GIT
    CORE_ACT --> CORE_RT
    CORE_CTX --> CORE_AI
    CORE_CTX --> CORE_ST
    CORE_AI --> CORE_COM[":core:common"]

    CORE_ED --> CORE_DS[":core:designsystem"]
    CORE_RT --> CORE_ST
    CORE_GIT --> CORE_ST
    CORE_ST --> CORE_COM
```

## AI Workspace Documentation
- [docs/ai/ASSESSMENT.md](docs/ai/ASSESSMENT.md) — Codebase audit & module mapping
- [docs/ai/PLAN.md](docs/ai/PLAN.md) — Staged implementation architecture & dependency plan
- [docs/ai/SECURITY.md](docs/ai/SECURITY.md) — AI threat model & mitigations
- [docs/ai/STATUS.md](docs/ai/STATUS.md) — Implemented features, limitations, and cloud/local model setup guide

## Build Instructions

```bash
# Verify build, lint, and unit tests
./gradlew assembleDebug test lint

# Audit manifest permissions
./gradlew :app:auditManifestPermissions

# Build Tier 1 native executables (requires Android NDK r28+)
./tools/native-build/build_all.sh

# Measure base AAB size with bundletool
./gradlew :app:bundleRelease
bundletool build-apks --bundle=app/build/outputs/bundle/release/app-release.aab --output=/tmp/codeforge.apks
bundletool get-size total --apks=/tmp/codeforge.apks
```

## Known Limitations & Design Notes
- **Android 10+ W^X Enforcement:** Apps targeting API 29+ cannot execute binaries written to `filesDir`/`cacheDir`. Tier 1 binaries must be shipped as `lib<name>_exec.so` inside `jniLibs/` and TinyCC runs C code in memory (`-run`).
- **Dynamic Feature Native Libs Fallback:** Base APK bundles the four compact Tier 1 interpreters directly in `base` while retaining Play Feature Delivery modules (`:dynamic:runtime_*`).
- **SAF Staging:** Storage Access Framework URIs are not POSIX file paths, so Tier 1 execution and JGit stage SAF trees into app-private storage and present a diff prompt before syncing generated files back.
- **On-Device AI Weights:** No local GGUF/MediaPipe inference weights are bundled in the APK (`OnDeviceStubProvider` reports unsupported honestly); connect local models via Ollama / LM Studio / llama.cpp server or cloud APIs.

## License
Apache-2.0. See [LICENSE](LICENSE), [NOTICE](NOTICE), and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
