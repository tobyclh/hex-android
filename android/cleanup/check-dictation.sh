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

# Check the same file format used by Settings, with positive and negative examples.
fixture=$(mktemp)
trap 'rm -- "$fixture"' EXIT
cat > "$fixture" <<'JSON'
{"format":"hex.words","version":1,"vocabulary":[{"term":"CodeBook"}],
 "replacements":[{"heard":"edit the fax field","write":"edit the text field"}]}
JSON
printf '%s\t%s\n' 'code book' 'CodeBook' 'Edit the fax field.' 'Edit the text field.' \
    'Send the fax.' 'Send the fax.' 'Edit the fax fields.' 'Edit the fax fields.' \
    | bash cleanup/replay-words.sh "$fixture" --check
