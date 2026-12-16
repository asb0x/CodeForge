# Contributing to CodeForge

Thank you for contributing to CodeForge!

## Development Setup
1. Install JDK 21, Android SDK (`compileSdk 36`, `build-tools 36.1.0`, `ndk 28.2.13676358`), and `cmake`/`ninja`.
2. Ensure `local.properties` points `sdk.dir` to your Android SDK.
3. Run verification before opening a pull request:
   ```bash
   ./gradlew assembleDebug lint testDebugUnitTest
   ```

## Module Boundaries
- `:feature:*` modules must **never** depend on another `:feature:*` module (enforced by root `build.gradle.kts`).
- Keep `sora-editor` unmodified as a Maven dependency to preserve LGPL-2.1 compliance.
- Follow conventional commits (`feat:`, `fix:`, `build:`, `docs:`, `test:`).
