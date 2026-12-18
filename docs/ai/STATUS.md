# CodeForge AI Engineering Workspace — Status & Configuration Guide

## 1. Implementation Status

| Stage / Component | Status | Evidence & Notes |
|---|---|---|
| **S1: Provider Layer (`:core:ai`)** | **Implemented** | `AiProvider`, `AiCapabilities`, `OpenAiCompatibleProvider`, `AnthropicProvider`, `GeminiProvider`, `OllamaProvider`, `CapabilityAdapter`, `StreamingHttpExecutor` (OkHttp SSE/NDJSON + bounded retry on 429/5xx + cancellation closes HTTP call), `DeviceResourceInspector`, `AiConfigRepository`. |
| **S1: On-Device Inference** | **Stub / Unsupported (Intentional)** | `OnDeviceStubProvider` reports all capabilities `false` and returns `AiError.Unsupported` (no fake inference). |
| **S2: Security & Privacy (`:core:ai`)** | **Implemented** | `AiApiKeyVault` (Tink `AES256_GCM` + Android Keystore), `SecretRedactor`, `SafeHttpLoggingInterceptor`, `SecretScanner` (regex + Shannon entropy), `SensitiveFileFilter` (+ per-project allow/deny rules), `EndpointSecurityPolicy`, `PathSafetyGuard`, `CommandSafetyPolicy`, `PromptGuard`, `ToolCallValidator`, `docs/ai/SECURITY.md`. |
| **S3: Context Engine (`:core:context`)** | **Implemented** | `ProjectContextManager` (incremental SHA-256 + mtime + `FileObserver` + low-memory/power-save/thermal pause), `CodeChunker`, `AiContextDatabase` (Room + FTS5 with FTS4 fallback), `ContextRetriever`, `HttpAiEmbeddingClient`, `TokenBudgeter`. |
| **S4: Chat + Editor Actions (`:feature:ai-chat`, `:core:ai-actions`)** | **Implemented** | `AiChatPanel`, `AiWorkspaceViewModel`, `AiChatDatabase`/`RoomChatHistoryStore`, `AiChatUseCase`, selection actions (`Explain`, `Refactor`, `Generate Docs`, `Convert Language`, `Generate Code`, `Ask`) via `CodeEditorController.selectionInfo()`. |
| **S5: Diff/Patch + Approval (`:core:ai-actions`, `:feature:ai-chat`)** | **Implemented** | `UnifiedDiffEngine`, `PatchDiffReviewCard` (per-hunk accept/reject), `PatchApplier` (SHA-256 stale detection, atomic move/SAF write, `UndoSnapshot` restore). |
| **S6: AI Debugger (`:core:ai-actions`, `:feature:terminal`)** | **Implemented** | `TraceAndErrorParser`, `AiDebuggerUseCase`, "Fix AI" / "Diagnose & Fix Last Error" triggers in `DualDetentBottomSheet` + `⌘K` palette. |
| **S7: Autonomous Agent (`:core:ai-actions`, `:feature:ai-chat`)** | **Implemented** | `AiAgentOrchestrator`, `AgentToolExecutor` (`search_code`, `read_file`, `list_dir`, `propose_edit`, policy-gated `run_command`, `git_diff`), `AgentPanelContent` (plan display, activity log, diff & command approval gates, iteration/token/timeout limits). |
| **S8: Code Review & Tests (`:feature:ai-review`, `:core:ai-actions`)** | **Implemented** | `StaticReviewAnalyzer` (security pre-scan + heuristic coverage gap analyzer), `AiReviewAndTestUseCase`, `AiReviewScreen` (Markdown report + test generation + runner execution). |
| **S9: AI Settings UI (`:feature:ai-settings`)** | **Implemented** | `AiSettingsScreen`, `AiSettingsViewModel` (provider config, masked Keystore keys, test connection, model refresh, capabilities & RAM/storage warnings, privacy toggles/rules, index rebuild/clear). |

## 2. Known Limitations & Unverified Items
- **On-device LLM weights**: No local GGUF/MediaPipe runtime is bundled; `OnDeviceStubProvider` honestly reports unsupported.
- **Android `network_security_config.xml` & LAN IPs**: Global cleartext remains disabled (`cleartextTrafficPermitted="false"`). Cleartext `http://` is whitelisted in XML for `127.0.0.1`, `localhost`, `10.0.2.2`, and `.local`. Targeting raw RFC1918 LAN IPs without TLS requires either serving HTTPS on the LAN host or forwarding via `adb reverse` / SSH to `127.0.0.1`.
- **Coverage reporting**: Test coverage reporting in `:feature:ai-review` is explicitly **heuristic** (static symbol/identifier matching against generated tests, not runtime bytecode/line instrumentation).
- **UI & Device E2E**: Unit tests and Android Lint passed across all modules on JVM, while `androidTest` instrumentation suites and live end-to-end calls against real cloud/Ollama endpoints on a physical device remain unverified in this headless environment.
- **Detekt / Ktlint**: Plugins are declared `apply false` in root `build.gradle.kts` and not applied to subprojects.

## 3. How to Configure Cloud & Local Models

### Cloud Models (OpenAI, Anthropic, Gemini, OpenRouter)
1. Open **Settings → Configure AI Models & Privacy** (or `⌘K` → **AI: Models, Keys & Privacy Settings**).
2. Select a cloud preset (`OpenAI`, `Anthropic`, `Google Gemini`, or `OpenRouter`).
3. Verify the `https://` endpoint and model ID (e.g., `gpt-4o-mini`, `claude-sonnet-4-20250514`, `gemini-2.5-flash`).
4. Paste your API key into the masked **API Key** field and tap **Save** (stored encrypted in Android Keystore via Tink).
5. Tap **Test** to verify connectivity or **Models** to fetch the live model list.
6. On first cloud prompt, review and accept the **Cloud AI Privacy Consent** dialog. Every cloud request displays an amber `CLOUD · <Provider>` badge.

### Local / Self-Hosted Models (Ollama, LM Studio, llama.cpp server, vLLM)
1. Start your local server on your host or Termux:
   - **Ollama**: `ollama serve` (default `http://127.0.0.1:11434`, e.g., `qwen2.5-coder:7b`)
   - **LM Studio / llama.cpp / vLLM**: start OpenAI-compatible server (default `http://127.0.0.1:1234/v1`)
   - If running on a workstation over USB, forward port to the device with `adb reverse tcp:11434 tcp:11434` so CodeForge reaches it cleanly at `http://127.0.0.1:11434`.
2. In **AI Models & Privacy**, select `Ollama (Local)` or `LM Studio / llama.cpp`.
3. Set the endpoint and model ID, tap **Save**, and tap **Test** / **Models**.
4. Review the **Capabilities & Device Resources** card (RAM/storage warnings appear automatically if a model size exceeds device memory). Local requests display a green `LOCAL` badge and require no cloud consent.
