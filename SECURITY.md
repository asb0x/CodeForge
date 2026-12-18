# Security Policy

## Reporting a Vulnerability
If you discover a security issue in CodeForge (for example, path traversal in the `127.0.0.1` web preview server, Keystore credential handling, native runner sandboxing, AI prompt-injection bypasses, or secret leakage), please report it privately through GitHub Security Advisories rather than opening a public issue.

## Security Model
- **Tier 1 Sandbox:** Local native runners execute with a cleared environment (`PATH` empty, `TMPDIR` inside app cache) and a 5 MB output cap + configurable timeout.
- **Tier 3 Preview Server:** Binds exclusively to `127.0.0.1` and blocks non-loopback navigation inside the preview `WebView`.
- **Encrypted Credentials:** Android Keystore (via Google Tink AES-256-GCM) encrypts stored Git Personal Access Tokens (`GitCredentialStore`) and AI Provider API Keys (`AiApiKeyVault`).
- **AI Privacy & Transport:**
  - HTTPS is enforced for all cloud providers; cleartext `http://` is permitted only for explicit local/loopback endpoints with a visible warning and never bypasses TLS certificates.
  - Cloud AI requires explicit first-use consent (`cloudConsentGranted`) and displays a `CLOUD (<provider>)` vs `LOCAL` badge on every request.
  - `SensitiveFileFilter` default-denies `.env*`, keystores, `.pem`/`.key`/`.p12`, `local.properties`, `google-services.json`, `.git/`, and sensitive `.gitignore` rules; `SecretScanner` redacts matched credentials and high-entropy secrets before context leaves the device.
- **Agent & Patch Safety:**
  - Untrusted repository files and command output are isolated in `<untrusted_data>` blocks; tool calls come solely from schema-validated structured model outputs.
  - `PathSafetyGuard` rejects `..` and symlink escapes outside the project root; `CommandSafetyPolicy` forbids shell string concatenation and gates non-allowlisted or destructive commands behind explicit user approval.
  - File edits always preview as unified diffs with SHA-256 stale-patch checks and one-tap undo snapshots.
- **Minimal Permissions:** No `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, or broad external storage permissions are requested (enforced by `:app:auditManifestPermissions`).

For the full AI threat model and mitigations, see [docs/ai/SECURITY.md](docs/ai/SECURITY.md).
