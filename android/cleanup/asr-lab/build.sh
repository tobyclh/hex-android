#!/usr/bin/env bash
# Run outside the repo, in a directory dedicated to the experiment.
set -eu
lab=$(cd "$(dirname "$0")" && pwd)
rev=6dcc586e5073fd6e85ee5728e75f0903d6c70c6c
if [ ! -d asr ]; then
    git clone --no-checkout https://github.com/predict-woo/qwen3-asr.cpp asr
    git -C asr checkout --detach "$rev"
    git -C asr submodule update --init --depth 1
fi
test "$(git -C asr rev-parse HEAD)" = "$rev"
test "$(git -C asr/ggml rev-parse HEAD)" = 9be313313c8ecb9488911bd64550190e3ed80f38
if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -z "${ANDROID_HOME:-}" ];then export ANDROID_HOME="$HOME/Android/Sdk";fi
if ! git -C asr apply --reverse --check "$lab/android.patch" 2>/dev/null; then
    git -C asr apply "$lab/android.patch"
fi
ndk=${ANDROID_NDK_HOME:-${ANDROID_HOME:?}/ndk/27.0.12077973}
bin=$ndk/toolchains/llvm/prebuilt/linux-x86_64
cmake -S asr -B arm -G Ninja -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared \
    -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+i8mm -DGGML_OPENMP=OFF \
    -DQWEN3_ASR_TEST=OFF -DCMAKE_BUILD_TYPE=Release -DGGML_BUILD_TESTS=OFF -DGGML_BUILD_EXAMPLES=OFF "$@"
cmake --build arm --target qwen3-asr -j6
mkdir -p pack
cp arm/*.so "$bin/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" pack/
"$bin/bin/aarch64-linux-android28-clang++" -O3 -std=c++20 -Iasr/include -Iasr/src -Iasr/ggml/include -Iasr/ggml/src "$lab/bench.cpp" -Larm -lqwen3-asr -o pack/bench
"$bin/bin/llvm-strip" pack/bench pack/*.so
