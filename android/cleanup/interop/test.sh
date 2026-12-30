#!/usr/bin/env bash
# Run Hex's production input adapter against Chuchu's Android InputConnection.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
hex=$(cd "$here/../.." && pwd)
chuchu=$(cd "${1:?Pass the Chuchu android directory}" && pwd)
src="$hex/app/src/main/java/ly/anoma/hex/keyboard"
out="$hex/build/interop"
mkdir -p "$out"
cp "$src"/{KeyboardTextTarget,LiveDraft,Insertion}.kt "$here/HexChuchuTest.kt" "$out/"
cd "$chuchu"
./gradlew -I "$here/tests.gradle" -PhexTestSource="$out" \
    :app:testDebugUnitTest --tests '*ui.terminal.*'
