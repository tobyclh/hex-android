#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
src=$(find app/.cxx/Debug -name whisper_cpp-src -type d -print -quit)
test -n "$src" || { echo "Build :app:assembleDebug first"; exit 1; }
cmake -S "$src" -B app/build/holiday-asr -G Ninja -DCMAKE_BUILD_TYPE=Release -DWHISPER_BUILD_TESTS=OFF
cmake --build app/build/holiday-asr --target whisper-cli -j6
