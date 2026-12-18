# AI Engineering Workspace Integration Plan

## 1. Architectural Principles & Module Mapping
- **Preserve existing app structure**: Keep `:app` UDF (`MainViewModel` / `MainUiState` / `EditorScreen.kt`), `:core:storage`, `:core:git`, `:core:editor`, `:core:runtime`, and existing `:feature:*` modules intact. Respect the root `build.gradle.kts` rule forbidding `:feature:*` → `:feature:*` dependencies.
- **New modules (only where domain boundaries justify them)**:
  - `:core:ai` — Provider abstraction (`AiProvider`), capabilities, normalized streaming models, OkHttp SSE/NDJSON adapters (OpenAI-compatible, Anthropic, Gemini, Ollama, OnDevice stub), retry/backoff, Tink/Keystore API key vault, endpoint TLS policy, secret scanner, context filter, prompt-injection / tool-call validator, path & command safety policies.
  - `:core:context` — Incremental Room + FTS5 project indexer, syntax-boundary chunker, keyword/symbol + optional embedding retriever, token budgeter, low-memory/thermal guards.
  - `:core:ai-actions` — Unified diff/patch model, hunk accept/reject, stale-patch hash verification & atomic apply/undo via `ProjectFileRepository`/`GitRepository`, stack-trace/compiler error debugger use-cases, schema-validated tool-calling agent loop, code review & test-gen use-cases.
  - `:feature:ai-chat` — Streaming AI workspace panel (integrated into `DualDetentBottomSheet` / editor layout), context chips, provider/mode badge (`CLOUD` vs `LOCAL`), consent dialog, diff preview & approval UI, agent activity log, debugger fix flow.
  - `:feature:ai-review` — Security/bug/duplication/performance review Markdown report UI + generated test runner & heuristic coverage gap viewer.
  - `:feature:ai-settings` — Provider setup, masked API key entry, endpoint & TLS warning UI, model refresh, test-connection, capability matrix, privacy allow/deny controls, index management (linked from existing `SettingsScreen` / `MainViewModel`).
- **Existing modules touched minimally**:
  - `:core:editor` — Extend `CodeEditorController` with `selectedText()`, `selectionRange()`, and safe replace/diff-preview hooks (no rewrite of `CodeEditorHost`).
  - `:core:common` — Shared security/redaction or IO utilities only if needed across core modules.
  - `:app` — Wire Hilt modules, `AiChat` tab/panel entry points, editor selection context actions, `SettingsScreen` navigation to AI Settings, ProGuard rules, and `network_security_config.xml`.

## 2. New Dependencies (Minimal, License-Compatible with Apache-2.0)
1. **OkHttp (`com.squareup.okhttp3:okhttp`, `okhttp-sse`, `mockwebserver` for tests)** — Apache-2.0. Needed for cancellable streaming SSE/NDJSON, strict timeouts, and `MockWebServer` unit tests. (Ktor in `:core:runtime` is server-only `ktor-server-cio`; OkHttp is compact, battle-tested on Android, and avoids pulling heavy Ktor client engines.)
2. **AndroidX Room (`androidx.room:room-runtime`, `room-ktx`, `room-compiler` via KSP)** — Apache-2.0. Needed for FTS5 virtual tables (context index) and persisted AI chat history/sessions.
3. *(Reused without new deps)*: `kotlinx-serialization-json` (already in catalog), `tink-android` (already in catalog/used by `:core:git`), `kotlinx-coroutines` / `turbine` / `mockk` / `junit` (already in catalog).
4. **R8/ProGuard**: Add explicit keep rules in `app/proguard-rules.pro` for `@Serializable` AI/tool DTOs and Room entities.

## 3. Staged Delivery Plan

### Stage S1 + S2: Provider Layer (`:core:ai`) & Security/Privacy Foundation
- **S1 (`core:ai`)**:
  - `AiProvider` interface: `chat(AiRequest): Flow<AiEvent>` (streaming, cancellable via OkHttp `Call.cancel()`), `listModels()`, `capabilities(): AiCapabilities` (`streaming`, `toolCalling`, `vision`, `structuredOutput`, `maxContextTokens`).
  - Normalized internal request/response/error/tool-call models + `AiProviderMode` (`CLOUD`, `LOCAL_NETWORK`, `ON_DEVICE`).
  - Adapters: `OpenAiCompatibleProvider` (OpenAI, OpenRouter, LM Studio, llama.cpp, vLLM, custom), `AnthropicProvider`, `GeminiProvider`, `OllamaProvider` (NDJSON streaming), and `OnDeviceStubProvider` (honest `isAvailable = false`, capability flags false, clear unsupported reason).
  - Bounded exponential backoff retry (429 / 5xx only, respecting `Retry-After`), timeouts, capability-degradation helper (e.g., JSON-in-prompt fallback when `toolCalling == false`).
  - `DeviceResourceInspector`: reads `ActivityManager.MemoryInfo` + `StatFs` to warn before heavy local/on-device configs.
- **S2 (Built directly into `:core:ai` alongside S1)**:
  - `AiApiKeyVault`: Android Keystore + Tink `AES256_GCM` encrypted storage (same pattern as `GitCredentialStore`, never logged).
  - `SafeHttpLogger` / `SecretRedactor`: redacts `Authorization`, `x-api-key`, `?key=`, bearer tokens, and scanned secrets from logs and outbound context.
  - `EndpointSecurityPolicy` + `network_security_config.xml`: enforce `https://` for cloud; allow `http://` only for user-configured local/LAN endpoints with explicit UI warning. *(Android platform note: keep `<base-config cleartextTrafficPermitted="false" />`; permit cleartext for `127.0.0.1`, `localhost`, `10.0.2.2`, and `.local` in `network_security_config.xml`, and enforce RFC1918/loopback checks in `EndpointSecurityPolicy` with zero certificate bypasses.)*
  - `SensitiveFileFilter` + `SecretScanner` (regex + Shannon entropy) + per-project allow/deny rules: default-deny `.env*`, `*.jks/keystore/pem/key/p12`, `local.properties`, `google-services.json`, `.git/`, `secrets*`, `id_rsa*`, and sensitive `.gitignore` entries.
  - `PathSafetyGuard`: canonical path resolution rejecting `..` and symlink escapes outside project root.
  - `CommandSafetyPolicy`: safe allowlist (`./gradlew`, `python`, `pytest`, etc. via arg arrays—never shell string concatenation) + destructive command pattern detector requiring explicit user approval.
  - `ToolCallValidator`: untrusted file/command/model text wrapped as data; tool invocations accepted only from structured output validated against JSON schema + allowlist.
  - Deliverable: `docs/ai/SECURITY.md` + MockWebServer, secret-scanner, redaction, path-traversal, command-policy, and prompt-injection tests.

### Stage S3: Context Engine (`:core:context`)
- Room database (`AiContextDatabase`) with FTS5 chunk table, file metadata (SHA-256 + mtime), and optional embedding float blobs.
- Incremental indexer on `Dispatchers.IO`/`Default`: respects `.gitignore` + S2 `SensitiveFileFilter`, streams files with max file-size (e.g., 512 KB) and max total-index caps, pauses on `PowerManager` thermal/battery-saver signals.
- Syntax-boundary chunker (`CodeChunker`): extracts classes/functions/imports/references for Kotlin, Java, Python, JS/TS, C/C++, Lua, JSON, Markdown (reusing `CodeLanguage` / `EditorSymbolExtractor` patterns).
- Retrieval: FTS5 keyword + symbol lookup primary; optional embedding similarity rerank if configured provider/endpoint supports embeddings, cleanly falling back to FTS5.
- `TokenBudgeter`: estimates tokens, packs top chunks within `maxContext - outputReserve`, and returns file attribution metadata (`IncludedContextFile`) for UI transparency.

### Stage S4: Chat + Editor Actions (`:core:ai-actions`, `:feature:ai-chat`, `:core:editor`, `:app`)
- Extend `CodeEditorController` with `getSelectionInfo()` (selected text, line/col range).
- Persist chat sessions & messages in Room; integrate AI Chat panel into IDE layout (accessible from `TopContextBar` / `CommandPalette` / `DualDetentBottomSheet` or side panel on wide screens), showing streaming tokens, Stop button, `CLOUD (provider)` vs `LOCAL` badge, first-cloud consent dialog, model/provider/mode picker, context chips (file, selection, project), included-files list, and token usage.
- Editor selection actions (`Explain`, `Refactor`, `Generate Docs`, `Convert Language`, `Generate Code`, `Ask`): code-changing actions render as S5 diff previews—never direct overwrites.

### Stage S5: Diff/Patch + Approval Flow (`:core:ai-actions`, `:feature:ai-chat`)
- Unified diff parser/generator (`UnifiedDiff`, `DiffHunk`), per-hunk accept/reject state, stale-patch detection (compare file SHA-256 before apply against proposal base hash).
- Atomic apply via `ProjectFileRepository` (supporting both `file://` and SAF URIs) with backup snapshot in app-private `ai_undo/` (and optional JGit stash/diff when repo initialized) for one-tap undo.

### Stage S6: AI Debugger (`:core:ai-actions`, `:feature:terminal`, `:app`)
- Hook into existing `MainUiState.terminalLines` / `runtimeProblems` / `ProblemLinkParser` output from Tier 1 (`NativeExecRunner`) and Tier 2 (`TermuxRunner`).
- Parse stack traces & compiler errors (`file:line`), pull surrounding source + context chunks, propose a patch → S5 approval → optional rerun via existing runner.

### Stage S7: Schema-Validated Agent Loop (`:core:ai-actions`, `:feature:ai-chat`)
- Orchestrator state machine: `Understand → Plan (shown to user) → Select Files → Propose Changes → Diff → Approval → Apply → Run Build/Tests → Analyze Failures → Retry (max N, user-configurable) → Summary`.
- Schema-validated tool registry (`search_code`, `read_file`, `list_dir`, `propose_edit`, `run_command` gated by S2 policy, `git_diff` via `GitRepository`).
- Hard limits: max iterations, max token/cost budget, wall-clock timeout, instant cancellation, and live activity log.

### Stage S8: Code Review & Test Generation (`:feature:ai-review`, `:core:ai-actions`)
- Review Git diffs (via `GitRepository.diff`) or selected files for bugs, security issues (injection, hardcoded secrets, insecure crypto/storage, unsafe WebView/intents/exported components), duplication, and performance; render structured Markdown report.
- Generate tests matching the project's language/framework, execute via existing Tier 1/Tier 2 runtime, parse failures, and report heuristic coverage gaps (explicitly labeled as heuristic).

### Stage S9: AI Settings UI (`:feature:ai-settings`, `:feature:settings`, `:app`)
- Provider CRUD/config UI, masked key entry, endpoint URL with HTTPS/LAN cleartext warning, model refresh & capability badges, Test Connection action, privacy controls (cloud consent reset, per-project allow/deny file rules, secret-redaction toggle, telemetry opt-in default off), and context index status/rebuild/clear.
- Finalize `docs/ai/STATUS.md` with verified implementation status, limitations, and cloud/local setup guide.
