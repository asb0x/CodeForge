# Privacy Policy — CodeForge

**Effective Date:** December 18, 2026

CodeForge is an open-source offline-capable code editor, local IDE, and optional AI engineering workspace. Your privacy is fundamental to its design:

1. **No Developer Data Collection:** CodeForge does not run developer-controlled analytics, advertising SDKs, or mandatory accounts. Optional AI telemetry toggles default to **off**.
2. **Local Storage & SAF:** Project files, local context indexes (Room/FTS), and chat history are stored solely on your device via Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) or app-private storage (`filesDir`/`cacheDir`).
3. **Encrypted Credentials:** Git Personal Access Tokens and AI Provider API Keys are encrypted locally using Android Keystore-backed AES-256-GCM (Google Tink) and are transmitted only to the endpoint you configure.
4. **User-Configured AI Providers:**
   - **Local Network AI (Ollama / LM Studio / llama.cpp):** Prompts and snippets stay on your loopback/local network endpoint.
   - **Cloud AI Providers:** Require your explicit first-use consent (`Allow Cloud AI`) and display a visible `CLOUD` badge. Sensitive files (`.env*`, keystores, `.git/`, `local.properties`, secrets) are excluded by default, and detected secrets are redacted before sending.
5. **Local Web Preview:** The built-in HTML preview server binds exclusively to `127.0.0.1` (loopback) and is never exposed to the local network or internet.

Contact: open an issue at the project's public GitHub repository.
