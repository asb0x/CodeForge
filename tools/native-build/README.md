# CodeForge Tier 1 Native Interpreter Builds

Reproducible cross-compilation scripts for the four Tier 1 standalone executables packaged as
`lib<name>_exec.so` under `jniLibs/<abi>/` so Android allows direct execution from
`applicationInfo.nativeLibraryDir` (`useLegacyPackaging = true`, `extractNativeLibs = true`).

## Upstream Versions & Licenses

| Binary | Upstream Project | Version | License | Notes |
|---|---|---|---|---|
| `libpython_exec.so` | MicroPython (`ports/unix` minimal) | `v1.24.1` | MIT | Compact Python 3 runtime (~450 KB stripped) |
| `libquickjs_exec.so` | QuickJS (`qjs`) | `2024-01-13` | MIT | Full ES2023 engine (~650 KB stripped) |
| `libtcc_exec.so` | TinyCC (`tcc -run`) | `mob` / `0.9.28rc` | LGPL-2.1 | In-memory C compilation (`-run`), no writable-dir `exec()` |
| `liblua_exec.so` | Lua | `5.4.7` | MIT | Official Lua 5.4 interpreter (~260 KB stripped) |

## ABI & 16 KB Page-Size Alignment

All binaries are compiled with Android NDK r28c (`28.2.13676358`) targeting API 26 (`minSdk 26`)
with `-fPIE -pie -Wl,-z,max-page-size=16384` for Android 15+ 16 KB page-size compatibility.
Supported ABIs: `arm64-v8a` (devices) and `x86_64` (emulators).

## Usage

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
./tools/native-build/build_all.sh
```
