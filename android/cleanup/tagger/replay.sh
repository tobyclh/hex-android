#!/usr/bin/env bash
# Build just the private Termux replay files from the signed optimized APK.
# No audio, recordings, model imported by the user or signing key is copied.
set -euo pipefail
cd "$(dirname "$0")/../.."
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
tools="$sdk/build-tools/36.0.0"
android="$sdk/platforms/android-36/android.jar"
apk=app/build/outputs/apk/optimized/app-optimized.apk
out=app/build/prose-replay
classes=app/build/tmp/kotlin-classes/optimized
kotlin=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" \
    -name 'kotlin-stdlib-[0-9]*.jar' ! -name '*sources*' ! -name '*javadoc*' | sort -V | tail -1)
mkdir -p "$out/cleanup-v3" "$out/classes"
"$tools/apksigner" verify "$apk"
javac --release 17 -cp "$classes:$kotlin:$android" -d "$out/classes" \
    cleanup/tagger/ReplayProse.java cleanup/asr-lab/jni/Replay.java cleanup/asr-lab/jni/CorpusReplay.java
# The optimized app renames Kotlin's singleton field. Include the JNI
# declaration from this same variant ahead of the app dex in the runner.
"$tools/d8" --min-api 31 --lib "$android" --classpath "$kotlin" --classpath "$classes" \
    --output "$out/replay.jar" "$out/classes/ReplayProse.class" "$out/classes/Replay.class" "$out/classes/CorpusReplay.class" \
    "$classes/ly/anoma/hex/speech/Parakeet.class"
python3 - "$apk" "$out" <<'PY'
from pathlib import Path
import re
import sys
from zipfile import ZipFile, ZIP_DEFLATED

out = Path(sys.argv[2])
with ZipFile(sys.argv[1]) as apk:
    with ZipFile(out / 'app-code.jar', 'w', compression=ZIP_DEFLATED) as code:
        for path in apk.namelist():
            if re.fullmatch(r'classes\d*\.dex', path):
                code.writestr(path, apk.read(path))
    for lib in ('hexenglish', 'hexqwen', 'hextagger'):
        name = f'lib{lib}.so'
        (out / name).write_bytes(apk.read('lib/arm64-v8a/' + name))
    for name in ('cleanup-v3/runtime.json', 'cleanup-v3/tokenizer.json',
                 'cleanup-v3/cleanup_tagger_v3.int8.onnx', 'silero-vad-v6.2-F32.gguf'):
        (out / name).write_bytes(apk.read('assets/' + name))
PY
cd "$out"
sha256sum app-code.jar replay.jar libhex{english,qwen,tagger}.so cleanup-v3/* silero-vad-v6.2-F32.gguf
