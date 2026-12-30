#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../../.."
src=cleanup/asr-lab/instrumentation
out=app/build/qwen-instrumentation
mkdir -p "$out"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
tools=$sdk/build-tools/36.0.0
boot=$sdk/platforms/android-36/android.jar
kotlin=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}"/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib -name 'kotlin-stdlib-[0-9]*.jar' ! -name '*sources*' ! -name '*javadoc*' |sort -V|tail -1)
javac --release 11 -cp "app/build/tmp/kotlin-classes/debug:$kotlin:$boot" -d "$out" "$src/CheckSpeech.java"
"$tools/d8" --min-api 31 --lib "$boot" --output "$out" "$out/ly/anoma/hex/asrtest/CheckSpeech.class"
"$tools/aapt" package -f -M "$src/AndroidManifest.xml" -I "$boot" -F "$out/check.apk"
(cd "$out" && "$tools/aapt" add check.apk classes.dex)
"$tools/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android "$out/check.apk"
"$tools/apksigner" verify "$out/check.apk"
