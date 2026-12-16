# Security Policy

## Reporting a Vulnerability
If you discover a security issue in CodeForge (for example, path traversal in the `127.0.0.1` web preview server, Keystore credential handling, or native runner sandboxing), please report it privately through GitHub Security Advisories rather than opening a public issue.

## Security Model
- Tier 1 runners execute with a cleared environment (`PATH` empty, `TMPDIR` inside app cache) and a 5 MB output cap + configurable timeout.
- Tier 3 preview server binds exclusively to `127.0.0.1` and blocks non-loopback navigation inside the preview `WebView`.
- Android Keystore (via Google Tink AES-256-GCM) encrypts stored Git Personal Access Tokens.
- No `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, or broad external storage permissions are requested.
