#!/usr/bin/env bash
# Prepare an isolated app_process replay from a built Holiday APK and private recording.
set -euo pipefail
cd "$(dirname "$0")/../../.."
out=app/build/qwen-replay
mkdir -p "$out"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
kotlin=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}"/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib -name 'kotlin-stdlib-[0-9]*.jar' ! -name '*sources*' ! -name '*javadoc*' |sort -V|tail -1)
variant=${VARIANT:-optimized}
cp "app/build/outputs/apk/$variant/app-$variant.apk" "$out/Hex-Qwen.apk"
"$sdk/build-tools/36.0.0/apksigner" verify "$out/Hex-Qwen.apk"
unzip -p "$out/Hex-Qwen.apk" lib/arm64-v8a/libhexqwen.so >"$out/libhexqwen.so"
if [[ "${FAST_LIVE:-0}" == 1 ]]; then
    unzip -p "$out/Hex-Qwen.apk" lib/arm64-v8a/libhexenglish.so >"$out/libhexenglish.so"
    unzip -p "$out/Hex-Qwen.apk" assets/para110.gguf >"$out/para110.gguf"
    sha256sum "$out"/{libhexenglish.so,para110.gguf}
fi
javac --release 11 -cp "app/build/tmp/kotlin-classes/$variant:$kotlin" -d "$out" cleanup/asr-lab/jni/Replay.java
"$sdk/build-tools/36.0.0/d8" --min-api 31 --output "$out/replay.jar" "$out/Replay.class"
ffmpeg -v error -y -i "${AUDIO:?Set AUDIO to an absolute path}" -ac 1 -ar 16000 -f s16le "$out/input.raw"
sha256sum "$out"/{Hex-Qwen.apk,libhexqwen.so,replay.jar,input.raw}
