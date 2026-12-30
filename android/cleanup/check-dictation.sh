#!/usr/bin/env bash
# Run from anywhere. No microphone, personal audio, deployment or account needed.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
cd "$here/.."
./gradlew :app:testOptimizedUnitTest :app:assembleOptimized
for suite in cleanup/test_*.py cleanup/asr-lab/jni/test_*.py; do
    python3 -B "$suite"
done
bash cleanup/tagger/replay.sh
if [[ $# -eq 1 ]]; then
    bash cleanup/interop/test.sh "$1"
else
    echo 'Chuchu integration skipped. Pass the absolute path to its android directory to include it.'
fi
