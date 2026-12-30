#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
# Pin the desktop artifacts from src/dictation/cleanup/model.rs and
# src/transcription/models.rs. A failed download never replaces a good one.
out=app/build
mkdir -p "$out/taggerAssets/cleanup-v3"
verify() { printf '%s  %s\n' "$1" "$2" | sha256sum --check --status; }
fetch() (
    local path=$1 sha=$2 url=$3
    if [[ -s "$path" ]] && verify "$sha" "$path"; then exit 0; fi
    trap 'rm -f "$path.part"' EXIT
    curl --proto '=https' --proto-redir '=https' -fsSL --retry 3 "$url" -o "$path.part"
    verify "$sha" "$path.part" || { echo "Checksum mismatch for $path" >&2; exit 1; }
    mv "$path.part" "$path"
)
archive="$out/HexCleanupTagger-3-onnx.zip"
fetch "$archive" e8e468e3e36b45a0c62f6aab136a49ecb0de451e43690f02bffe5303140c42ce \
    https://github.com/anomalyco/hex/releases/download/model-cleanup-tagger-3/HexCleanupTagger-3-onnx.zip
for file in runtime.json tokenizer.json cleanup_tagger_v3.int8.onnx; do
    unzip -p "$archive" "cleanup-v3/$file" > "$out/taggerAssets/cleanup-v3/$file"
done
vad=silero-vad-v6.2-F32.gguf
fetch "$out/taggerAssets/$vad" 0d871a800c420fdd5d1b17a3aea4296d1c39608f0ff4a9295eb76457eb1c88e6 \
    "https://huggingface.co/handy-computer/silero-vad-v6.2-gguf/resolve/a9b2d61c20ae4ddf3644edb34969e8185a485448/$vad"
