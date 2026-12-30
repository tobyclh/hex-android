#!/usr/bin/env bash
# Run in the same scratch directory as ../build.sh.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/27.0.12077973}
bin=$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin
cc=$bin/aarch64-linux-android29-clang
mkdir -p pack deps
url=https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.40
curl -fsSL "$url/sherpa-onnx-v1.12.40-android.tar.bz2" | tar xj -C deps
curl -fsSL https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v1.12.40/sherpa-onnx/c-api/c-api.h >deps/c-api.h
for h in onnxruntime_c_api.h onnxruntime_ep_c_api.h;do
    curl -fsSL "https://raw.githubusercontent.com/microsoft/onnxruntime/v1.24.3/include/onnxruntime/core/session/$h" >"deps/$h"
done
cp deps/jniLibs/arm64-v8a/{libonnxruntime,libsherpa-onnx-c-api}.so pack/
"$cc" "$here/devices.c" -lneuralnetworks -o pack/devices
"$cc" -Ideps "$here/probe.c" -Lpack -lonnxruntime -o pack/probe
"$cc" -Ideps "$here/step.c" -Lpack -lonnxruntime -o pack/step
"${cc}++" -Ideps -std=c++17 -O3 "$here/nemo.cpp" -Lpack -lsherpa-onnx-c-api -o pack/ntest
mkdir -p pack/nemo
model=sherpa-onnx-nemotron-speech-streaming-en-0.6b-560ms-int8-2026-04-25
curl -fLsS "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$model.tar.bz2" -o deps/nemo.tar.bz2
echo "78e2b79fcf7271553a74402a76b771b09ea40117a39566a79f52235b23db6358  deps/nemo.tar.bz2" | sha256sum -c -
tar xjf deps/nemo.tar.bz2 -C pack/nemo --strip-components=1
