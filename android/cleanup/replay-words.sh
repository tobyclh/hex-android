#!/usr/bin/env bash
# Uses the same Kotlin classes as the optimized APK. No device or microphone.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
classes="$root/app/build/tmp/kotlin-classes/optimized"
if [[ ! -d $classes ]]; then
    echo 'First run ./gradlew :app:compileOptimizedKotlin in android/' >&2
    exit 1
fi
kotlin=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" \
    -name 'kotlin-stdlib-[0-9]*.jar' ! -name '*sources*' ! -name '*javadoc*' | sort -V | tail -1)
exec java -Dfile.encoding=UTF-8 -cp "$classes:$kotlin" "$root/cleanup/ReplayWords.java" "$@"
