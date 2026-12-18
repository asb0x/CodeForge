# Third-Party Licenses & Notices

CodeForge is licensed under the **Apache License, Version 2.0**.

## Dynamically Linked LGPL Dependencies (Unmodified)
- **sora-editor** (`io.github.rosemoe:editor`, `language-textmate`, `language-treesitter`, `editor-lsp`, v0.24.6) — **LGPL-2.1**. Included unmodified as dynamic library dependencies; relinking instructions via Gradle are provided in `README.md`.
- **android-tree-sitter** (`com.itsaky.androidide.treesitter:*`, v4.3.3) — **LGPL-2.1**.

## Permissive & Compatible Libraries
| Dependency | Version | License |
|---|---|---|
| AndroidX Core, Activity, Lifecycle, Navigation, DataStore, DocumentFile, Room, SplashScreen, ProfileInstaller, Benchmark | Pinned in `gradle/libs.versions.toml` | Apache-2.0 |
| Jetpack Compose BOM | `2026.06.01` | Apache-2.0 |
| Dagger / Hilt | `2.61` | Apache-2.0 |
| Kotlin & Kotlinx Coroutines / Serialization | `2.4.21` / `1.11.0` / `1.13.0` | Apache-2.0 |
| OkHttp / OkHttp SSE / MockWebServer | `4.12.0` | Apache-2.0 |
| Ktor Server CIO | `3.6.2` | Apache-2.0 |
| Google Tink Android | `1.24.0` | Apache-2.0 |
| Google Play Feature Delivery KTX | `2.1.0` | Play Core Software Development Kit Terms / Apache-2.0 |
| Eclipse JGit | `7.8.1.202611041320-r` | EDL-1.0 (BSD-3-Clause) |
| JetBrains Mono Font | `2.304` (subsetted) | OFL-1.1 |
| Inter Font | `4.1` (subsetted) | OFL-1.1 |

## Tier 1 Native Executables (`/tools/native-build/`)
- **MicroPython** (`v1.24.1`) — MIT
- **QuickJS** (`2024-01-13`) — MIT
- **Lua** (`5.4.7`) — MIT
- **TinyCC** (`0.9.28rc`) — LGPL-2.1 (standalone binary invoked out-of-process via `ProcessBuilder`)
