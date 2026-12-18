# Google Play Store Listing — CodeForge

## App Title (26 / 30 chars)
```
CodeForge: Fast Code & IDE
```

## Short Description (78 / 80 chars)
```
Offline code editor & AI IDE: Python, C, JS, Lua, HTML. Git, diff review, local.
```

## Full Description
CodeForge is an ultra-fast, lightweight IDE, code editor, and AI engineering workspace built natively for Android with Jetpack Compose. Write, navigate, run, review, and commit code directly on your phone or tablet—with zero ads, zero accounts, and privacy-first controls.

### Built for Speed & Finger-First Coding
- **Native Code Viewport:** Powered by sora-editor with Tree-sitter and TextMate syntax highlighting, sticky scroll, code folding, bracket-pair colorization, multi-cursor editing, regex find & replace, and pinch-to-zoom typography (JetBrains Mono & Inter).
- **Smart Symbol Rail:** Language-aware quick keys (`TAB`, `{}`, `()`, `[]`, `:`, `;`, `->`, `Undo`, `Redo`) positioned right above your keyboard, plus horizontal swipe-to-move-cursor with subtle haptic feedback.
- **Command Palette (`⌘K`):** Bottom-anchored fuzzy search for commands, AI actions, project files, symbols (`@`), and go-to-line (`:`)—ranked upward right next to your thumb.

### Integrated AI Engineering Workspace (Cloud + Local)
- **Bring Your Own Model:** Connect local servers (Ollama, LM Studio, llama.cpp, vLLM) or cloud APIs (OpenAI, Anthropic, Google Gemini, OpenRouter) with Android Keystore-encrypted API keys and visible `CLOUD` vs `LOCAL` badges.
- **Context-Aware Chat & Selection Actions:** Incremental on-device FTS5 project indexing with `Explain`, `Refactor`, `Generate Docs`, `Convert Language`, and `Generate Code`.
- **Safe Diffs, Debugger & Agent:** Every edit previews as a hunk-selectable unified diff with stale-file detection and one-tap undo. Diagnose runtime errors (`Fix AI`), run bounded agent workflows with explicit command approval, and generate unit tests & security reviews.

### Offline Execution & Local Dev Tools
- **Local Interpreters:** Run Python, C (TinyCC in-memory `-run`), JavaScript (QuickJS), and Lua directly inside an isolated sandboxed working directory with configurable timeout, 5 MB output protection, and full ANSI color terminal rendering.
- **Web Live Preview:** Serve HTML, CSS, and JS projects from a loopback-only (`127.0.0.1`) server with automatic live reload as you save.
- **Optional Termux Bridge:** Connect to an existing Termux installation via `RUN_COMMAND` for full `clang`, `python3`, or `node` toolchains when you need system packages.
- **Built-in Git Client:** Initialize repositories, inspect diffs, stage and commit changes, switch branches, and pull or push over HTTPS with Android Keystore-encrypted credentials.

### Open Source & Respectful of Your Privacy
- Opens folders safely via Android Storage Access Framework (SAF)—no broad `MANAGE_EXTERNAL_STORAGE` permission requested.
- Default-deny filtering for `.env`, keystores, `.git/`, and secrets plus automatic secret redaction before prompts leave your device.
- Choose between Catppuccin Mocha, Tokyo Night, and AMOLED Black themes.
- Licensed under Apache-2.0.
