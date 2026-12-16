#!/usr/bin/env bash
set -euo pipefail

OUT_DIR="${1:-store-listing/screenshots}"
mkdir -p "$OUT_DIR"

echo "Launching CodeForge for screenshot capture..."
adb shell am start -n io.codeforge.android/.MainActivity
sleep 2
adb exec-out screencap -p > "$OUT_DIR/01-editor.png"
echo "Saved $OUT_DIR/01-editor.png"
