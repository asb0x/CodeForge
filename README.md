# CodeForge: Fast Code & IDE

Ultra-fast, lightweight, open-source offline code editor and local IDE for Android, built with Kotlin and Jetpack Compose.

## Features
- **High-performance editor viewport:** Powered by `sora-editor` with Tree-sitter (Python, C, C++, JSON) and TextMate grammars, sticky scroll, code folding, bracket-pair colorization, regex find & replace, multi-cursor, magnifier, and pinch-to-zoom (`JetBrains Mono` & `Inter`).
- **Ergonomic mobile UI:**
  - 38 dp `TopContextBar` with project breadcrumb, modified dot, Git branch pill, and `⌘K` palette button.
  - 42 dp **Smart Symbol Rail** above the IME that reorders keys by language and supports horizontal swipe-to-move-cursor with haptic line ticks.
  - **Command Palette (`⌘K`)** anchored above the IME with upward-stacking fuzzy results for commands, files, symbols (`@`), and go-to-line (`:`).
  - Non-modal **Dual-Detent Bottom Sheet** (`38%` peek / `88%` expanded) with `Terminal | Output | Problems | Preview`.
  - Draggable corner-snap **Floating Run Pill** with live execution timer and status feedback.
- **Three Selectable Themes:** Catppuccin Mocha, Tokyo Night, and AMOLED Black (WCAG AA ≥ 4.5:1 text contrast).
- **Three Execution Tiers:**
  1. **Tier 1 (Local Native Sandbox):** Executes packaged `lib<name>_exec.so` binaries (MicroPython, QuickJS, TinyCC `-run`, Lua 5.4) from `applicationInfo.nativeLibraryDir` with isolated temp staging, 5 MB output cap, and configurable timeout.
  2. **Tier 2 (Termux Bridge):** Optional `com.termux.RUN_COMMAND` integration with `PendingIntent` result receiver.
  3. **Tier 3 (Web Live Preview):** Embedded Ktor CIO HTTP server bound strictly to `127.0.0.1` with SSE live reload.
- **Built-in Git Client:** JGit (`init`, `status`, `diff`, `add`, `commit`, `branch`, `checkout`, `clone`, `pull`, `push`, `log`) with Android Keystore-backed Tink encryption for HTTPS tokens.
- **Privacy First:** Zero ads, zero accounts, zero analytics, and no broad storage permissions (`MANAGE_EXTERNAL_STORAGE` is never requested).

## Architecture

```mermaid
flowchart TD
    APP[":app (MainActivity, EditorScreen, OnboardingScreen)"]
    APP --> FEAT_EXP[":feature:explorer"]
    APP --> FEAT_TERM[":feature:terminal"]
    APP --> FEAT_PAL[":feature:palette"]
    APP --> FEAT_SET[":feature:settings"]
    APP -. "Play Feature Delivery" .-> DYN[":dynamic:runtime_{python,js,c,lua}"]

    FEAT_EXP --> CORE_ST[":core:storage"]
    FEAT_EXP --> CORE_GIT[":core:git"]
    FEAT_EXP --> CORE_ED[":core:editor"]
    FEAT_TERM --> CORE_RT[":core:runtime"]
    FEAT_SET --> CORE_RT
    FEAT_SET --> CORE_GIT

    CORE_ED --> CORE_DS[":core:designsystem"]
    CORE_RT --> CORE_ST
    CORE_GIT --> CORE_ST
    CORE_ST --> CORE_COM[":core:common"]
```

## Build Instructions

```bash
# Verify build and unit tests
./gradlew assembleDebug testDebugUnitTest

# Run lint checks
./gradlew lint

# Build Tier 1 native executables (requires Android NDK r28+)
./tools/native-build/build_all.sh

# Measure base AAB size with bundletool
./gradlew :app:bundleRelease
bundletool build-apks --bundle=app/build/outputs/bundle/release/app-release.aab --output=/tmp/codeforge.apks
bundletool get-size total --apks=/tmp/codeforge.apks
```

## Known Limitations & Design Notes
- **Android 10+ W^X Enforcement:** Apps targeting API 29+ cannot execute binaries written to `filesDir`/`cacheDir`. Tier 1 binaries must be shipped as `lib<name>_exec.so` inside `jniLibs/` and TinyCC runs C code in memory (`-run`).
- **Dynamic Feature Native Libs Fallback (Verified via `bundletool --local-testing` on Android 15 `CPH2467`):** `PackageBundleTask` requires all dynamic modules containing `.so` libraries to match all ABIs of `base`, and `bundletool --local-testing` did not mount split native libraries under `applicationInfo.nativeLibraryDir` (`files/splitcompat/` empty; `Module installed (binary missing)`). Per the fallback design, the four compact Tier 1 interpreters (MicroPython `594 KB`, QuickJS `986 KB`, TinyCC `474 KB`, Lua 5.4 `265 KB` on `arm64-v8a`) are bundled directly in `base`, yielding an R8-minified base APK delivery size of `6,043,030` bytes min (~5.76 MiB) / `7,348,814` bytes max (~7.01 MiB) — well under the 15 MB limit.
- **SAF Staging:** Storage Access Framework URIs are not POSIX file paths, so Tier 1 execution and JGit stage SAF trees into app-private storage and present a diff prompt before syncing generated files back.

## Screenshots
Capture script placeholder: run `./tools/capture-screenshots.sh` with a connected device after installing debug build.

## License
Apache-2.0. See [LICENSE](LICENSE), [NOTICE](NOTICE), and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
