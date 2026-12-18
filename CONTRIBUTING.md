# Contributing to CodeForge

Thank you for contributing to CodeForge!

## Development Setup
1. Install JDK 21, Android SDK (`compileSdk 36`, `build-tools 36.1.0`, `ndk 28.2.13676358`), and `cmake`/`ninja`.
2. Ensure `local.properties` points `sdk.dir` to your Android SDK (or export `ANDROID_HOME`).
3. Run verification before opening a pull request:
   ```bash
   ./gradlew assembleDebug test lint :app:auditManifestPermissions
   ```

## Module Boundaries & Standards
- `:feature:*` modules must **never** depend on another `:feature:*` module (enforced by root `build.gradle.kts`).
- Keep `sora-editor` unmodified as a Maven dependency to preserve LGPL-2.1 compliance.
- Follow the AI workspace architecture and security invariants documented in [docs/ai/PLAN.md](docs/ai/PLAN.md) and [docs/ai/SECURITY.md](docs/ai/SECURITY.md).
- Follow conventional commits (`feat:`, `fix:`, `build:`, `docs:`, `test:`).
