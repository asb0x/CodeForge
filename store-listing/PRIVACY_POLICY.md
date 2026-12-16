# Privacy Policy — CodeForge

**Effective Date:** December 17, 2026

CodeForge is an open-source offline code editor and local IDE. Your privacy is fundamental to its design:

1. **No Data Collection:** CodeForge does not collect, store, sell, or transmit personal information, source code, usage analytics, crash telemetry, or advertising identifiers.
2. **Local Storage & SAF:** Project files are accessed solely via Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) or app-private storage (`filesDir`/`cacheDir`) for temporary execution staging and unsaved draft recovery.
3. **Credentials:** If you choose to save a Git Personal Access Token, it is encrypted locally using Android Keystore-backed AES-256-GCM (Google Tink) and never leaves your device except when you explicitly execute a Git `clone`, `pull`, or `push` against the remote URL you configured.
4. **Local Web Preview:** The built-in HTML preview server binds exclusively to `127.0.0.1` (loopback) and is never exposed to the local network or internet.
5. **No Third-Party Tracking:** CodeForge contains no ads and no third-party analytics SDKs.

Contact: open an issue at the project's public GitHub repository.
