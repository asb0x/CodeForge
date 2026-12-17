#!/usr/bin/env bash
set -euo pipefail

# Reproducible cross-compile script for CodeForge Tier 1 standalone interpreter executables.
# Compiles MicroPython, QuickJS, TinyCC, and Lua 5.4 as PIE executables named lib<name>_exec.so
# with 16 KB ELF page-size alignment (-Wl,-z,max-page-size=16384) using Android NDK r28+.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
BUILD_WORK="${BUILD_WORK:-/tmp/codeforge-native-build}"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
NDK_DIR="${NDK_DIR:-$ANDROID_HOME/ndk/28.2.13676358}"
TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin"
API_LEVEL=26

OUT_BASE="${OUT_BASE:-$ROOT_DIR/app/src/main/jniLibs}"
# When targeting dynamic feature modules instead of base, override OUT_BASE per module.

if [[ ! -d "$TOOLCHAIN" ]]; then
  echo "ERROR: Android NDK toolchain not found at $TOOLCHAIN" >&2
  exit 1
fi

mkdir -p "$BUILD_WORK/src" "$OUT_BASE/arm64-v8a" "$OUT_BASE/x86_64"

fetch_if_missing() {
  local url="$1"
  local archive="$2"
  if [[ ! -f "$BUILD_WORK/$archive" ]]; then
    echo "Fetching $url..."
    curl -fsSL "$url" -o "$BUILD_WORK/$archive"
  fi
}

# 1. Lua 5.4.7 (MIT)
fetch_if_missing "https://www.lua.org/ftp/lua-5.4.7.tar.gz" "lua-5.4.7.tar.gz"
rm -rf "$BUILD_WORK/src/lua-5.4.7"
tar -xzf "$BUILD_WORK/lua-5.4.7.tar.gz" -C "$BUILD_WORK/src"

# 2. QuickJS 2024-01-13 (MIT)
fetch_if_missing "https://bellard.org/quickjs/quickjs-2024-01-13.tar.xz" "quickjs-2024-01-13.tar.xz"
rm -rf "$BUILD_WORK/src/quickjs-2024-01-13"
tar -xJf "$BUILD_WORK/quickjs-2024-01-13.tar.xz" -C "$BUILD_WORK/src"

# 3. MicroPython v1.24.1 (MIT)
fetch_if_missing "https://github.com/micropython/micropython/releases/download/v1.24.1/micropython-1.24.1.tar.xz" "micropython-1.24.1.tar.xz"
rm -rf "$BUILD_WORK/src/micropython-1.24.1"
tar -xJf "$BUILD_WORK/micropython-1.24.1.tar.xz" -C "$BUILD_WORK/src"

# 4. TinyCC (LGPL-2.1)
if [[ ! -d "$BUILD_WORK/src/tinycc" ]]; then
  git clone --depth 1 https://repo.or.cz/tinycc.git "$BUILD_WORK/src/tinycc"
fi

build_for_abi() {
  local abi="$1"
  local target_triple="$2"
  local cc="$TOOLCHAIN/${target_triple}${API_LEVEL}-clang"
  local ar="$TOOLCHAIN/llvm-ar"
  local strip="$TOOLCHAIN/llvm-strip"
  local cflags="-O2 -fPIE -fPIC -D__ANDROID_API__=${API_LEVEL}"
  local ldflags="-pie -Wl,-z,max-page-size=16384"

  echo "=== Building Tier 1 interpreters for $abi ==="

  # Lua 5.4
  local lua_dir="$BUILD_WORK/src/lua-5.4.7/src"
  make -C "$lua_dir" clean >/dev/null 2>&1 || true
  local lua_objs=()
  for cfile in "$lua_dir"/*.c; do
    base="$(basename "$cfile")"
    if [[ "$base" == "luac.c" ]]; then continue; fi
    "$cc" $cflags -DLUA_USE_POSIX -c "$cfile" -o "$lua_dir/${base%.c}.o"
    lua_objs+=("$lua_dir/${base%.c}.o")
  done
  "$cc" $ldflags "${lua_objs[@]}" -lm -ldl -o "$OUT_BASE/$abi/liblua_exec.so"
  "$strip" "$OUT_BASE/$abi/liblua_exec.so"

  # QuickJS
  local qjs_dir="$BUILD_WORK/src/quickjs-2024-01-13"
  local qjs_out="$BUILD_WORK/qjs-$abi"
  mkdir -p "$qjs_out"
  local qjs_ver
  qjs_ver="$(cat "$qjs_dir/VERSION" | tr -d '\n')"
  local qjs_cflags="$cflags -D_GNU_SOURCE -DCONFIG_VERSION=\"$qjs_ver\" -DCONFIG_BIGNUM -I$qjs_dir"
  for src in quickjs.c libregexp.c libunicode.c cutils.c quickjs-libc.c libbf.c qjs.c; do
    "$cc" $qjs_cflags -c "$qjs_dir/$src" -o "$qjs_out/${src%.c}.o"
  done
  # Compile host qjsc once if missing to generate repl.c / qjscalc.c
  if [[ ! -x "$BUILD_WORK/host-qjsc" ]]; then
    cc -O2 -D_GNU_SOURCE -DCONFIG_VERSION="\"$qjs_ver\"" -DCONFIG_BIGNUM \
      "$qjs_dir/qjsc.c" "$qjs_dir/quickjs.c" "$qjs_dir/libregexp.c" "$qjs_dir/libunicode.c" \
      "$qjs_dir/cutils.c" "$qjs_dir/quickjs-libc.c" "$qjs_dir/libbf.c" -lm -ldl -lpthread -o "$BUILD_WORK/host-qjsc"
  fi
  if [[ ! -f "$qjs_dir/repl.c" ]]; then
    "$BUILD_WORK/host-qjsc" -c -o "$qjs_dir/repl.c" -m "$qjs_dir/repl.js"
    "$BUILD_WORK/host-qjsc" -fbignum -c -o "$qjs_dir/qjscalc.c" "$qjs_dir/qjscalc.js"
  fi
  "$cc" $qjs_cflags -c "$qjs_dir/repl.c" -o "$qjs_out/repl.o"
  "$cc" $qjs_cflags -c "$qjs_dir/qjscalc.c" -o "$qjs_out/qjscalc.o"
  "$cc" $ldflags "$qjs_out"/*.o -lm -ldl -o "$OUT_BASE/$abi/libquickjs_exec.so"
  "$strip" "$OUT_BASE/$abi/libquickjs_exec.so"

  # TinyCC (-run mode)
  local tcc_dir="$BUILD_WORK/src/tinycc"
  local tcc_build="$BUILD_WORK/tcc-$abi"
  rm -rf "$tcc_build" && mkdir -p "$tcc_build"
  local tcc_arch="arm64"
  if [[ "$abi" == "x86_64" ]]; then tcc_arch="x86_64"; fi
  cat > "$tcc_build/config.h" <<EOF
#define TCC_VERSION "0.9.28rc"
#define CONFIG_TCCDIR "/data/local/tmp"
#define CONFIG_TCC_PREDEFS 1
#define GCC_MAJOR 0
#define GCC_MINOR 0
#define ONE_SOURCE 1
EOF
  cc -DC2STR "$tcc_dir/conftest.c" -o "$tcc_build/c2str.exe"
  "$tcc_build/c2str.exe" "$tcc_dir/include/tccdefs.h" "$tcc_build/tccdefs_.h"
  "$cc" $cflags -DTCC_TARGET_${tcc_arch^^} -DCONFIG_TCC_PREDEFS=1 -DONE_SOURCE=1 -DCONFIG_TCC_STATIC \
    -I"$tcc_build" -I"$tcc_dir" \
    "$tcc_dir/tcc.c" $ldflags -lm -ldl -o "$OUT_BASE/$abi/libtcc_exec.so"
  "$strip" "$OUT_BASE/$abi/libtcc_exec.so"

  # Build TinyCC target runtime support (runmain.o, libtcc1.a) + empty libc.so ld script
  cc -O2 -DTCC_TARGET_${tcc_arch^^} -DCONFIG_TCC_PREDEFS=1 -DONE_SOURCE=1 -DCONFIG_TCC_STATIC \
    -I"$tcc_build" -I"$tcc_dir" \
    "$tcc_dir/tcc.c" -lm -ldl -o "$tcc_build/host-tcc"
  local tcc_lib_out="$ROOT_DIR/core/runtime/src/main/assets/tcc_lib/$abi"
  local tcc_inc_out="$ROOT_DIR/core/runtime/src/main/assets/tcc_include"
  rm -rf "$tcc_lib_out" && mkdir -p "$tcc_lib_out" "$tcc_build/libobj"
  cp -f "$tcc_dir/include/stdatomic.h" "$tcc_inc_out/stdatomic.h"
  local tcc_flags=(-B"$tcc_dir" -I"$tcc_inc_out" -I"$tcc_dir/include" -I"$tcc_build")
  "$tcc_build/host-tcc" "${tcc_flags[@]}" -c "$tcc_dir/lib/runmain.c" -o "$tcc_lib_out/runmain.o"
  local tcc_lib_srcs=(stdatomic.c atomic.S builtin.c alloca.S alloca-bt.S dsohandle.c)
  if [[ "$tcc_arch" == "arm64" ]]; then
    tcc_lib_srcs+=(lib-arm64.c armflush.c)
  else
    tcc_lib_srcs+=(libtcc1.c va_list.c)
  fi
  local tcc_objs=()
  for src in "${tcc_lib_srcs[@]}"; do
    local obj="$tcc_build/libobj/${src%.*}.o"
    "$tcc_build/host-tcc" "${tcc_flags[@]}" -c "$tcc_dir/lib/$src" -o "$obj"
    tcc_objs+=("$obj")
  done
  "$tcc_build/host-tcc" -ar rcs "$tcc_lib_out/libtcc1.a" "${tcc_objs[@]}"
  printf '/* GNU ld script — symbols resolved via RTLD_DEFAULT */\n' > "$tcc_lib_out/libc.so"

  # MicroPython (standard unix port with FPU/f-string/json/re/math, without libffi/ssl)
  local mpy_dir="$BUILD_WORK/src/micropython-1.24.1"
  rm -rf "$BUILD_WORK/mpy-$abi"
  make -C "$mpy_dir/mpy-cross" CFLAGS_EXTRA="-Wno-error" -j"$(nproc)" >/dev/null
  make -C "$mpy_dir/ports/unix" VARIANT=standard -j"$(nproc)" \
    CC="$cc" LD="$cc" STRIP="$strip" \
    CFLAGS_EXTRA="$cflags -DMICROPY_GCREGS_SETJMP=1 -DMICROPY_PY_FSTRINGS=1 -Wno-error" \
    LDFLAGS_EXTRA="$ldflags -lm -ldl" \
    MICROPY_PY_FFI=0 MICROPY_PY_BTREE=0 MICROPY_PY_SSL=0 MICROPY_PY_TERMIOS=0 MICROPY_USE_READLINE=0 MICROPY_PY_THREAD=0 \
    BUILD="$BUILD_WORK/mpy-$abi" >/dev/null
  cp "$BUILD_WORK/mpy-$abi/micropython" "$OUT_BASE/$abi/libpython_exec.so"
  "$strip" "$OUT_BASE/$abi/libpython_exec.so"
}

build_for_abi "arm64-v8a" "aarch64-linux-android"
build_for_abi "x86_64" "x86_64-linux-android"

echo "Built native executables:"
ls -lh "$OUT_BASE/arm64-v8a" "$OUT_BASE/x86_64"
