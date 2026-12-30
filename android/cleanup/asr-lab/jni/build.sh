#!/usr/bin/env bash
set -euo pipefail
lab=$(cd "$(dirname "$0")/.." && pwd)
app=$(cd "$lab/../../app" && pwd)
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/27.0.12077973}"
mkdir -p "$app/build/qasr"
cd "$app/build/qasr"
# Both targets regenerate the pinned source tree.
exec 9>native-build.lock
flock 9
rev=6dcc586e5073fd6e85ee5728e75f0903d6c70c6c
if ! test -d asr;then
    git clone --no-checkout https://github.com/predict-woo/qwen3-asr.cpp asr
    git -C asr checkout --detach "$rev"
fi
test "$(git -C asr rev-parse HEAD)" = "$rev"
git -C asr submodule update --init --depth 1
test "$(git -C asr/ggml rev-parse HEAD)" = 9be313313c8ecb9488911bd64550190e3ed80f38
# Only generated sources under app/build are patched.
mkdir -p source
git -C asr archive HEAD |tar xf - -C source
git -C asr/ggml archive HEAD |tar xf - -C source/ggml
for patch in "$lab/android.patch" "$lab/jni/app.patch" "$lab/jni/incremental.patch" "$lab/jni/stages.patch" "$app/src/main/cpp/ggml-no-debugger.patch";do
    patch -s -d source -p1 -F0 <"$patch"
done
out=out
opts=(-DGGML_VULKAN=OFF)
if [[ ${1:-} == --vulkan-lab ]]; then
    out=vk
    patch -s -d source -p1 -F0 < "$lab/jni/mobile-vulkan.patch"
    glslc -O --target-env=vulkan1.2 "$lab/jni/hex_mm.comp" -o hex_mm.spv
    shaders=source/ggml/src/ggml-vulkan
    xxd -i -n hex_mm hex_mm.spv | sed -e 's/^unsigned char/alignas(4) extern const unsigned char/' \
        -e 's/^unsigned int/extern const unsigned int/' > "$shaders/hex.cpp"
    echo 'target_sources(ggml-vulkan PRIVATE hex.cpp)' >> "$shaders/CMakeLists.txt"
    sdk=$(realpath "${VULKAN_SDK:?Set VULKAN_SDK to a prefix with Vulkan and SPIR-V headers}")
    opts=(-DGGML_VULKAN=ON "-DVulkan_GLSLC_EXECUTABLE=$(command -v glslc)"
          "-DVulkan_INCLUDE_DIR=$sdk/include" "-DCMAKE_CXX_FLAGS=-I$sdk/include"
          "-DSPIRV-Headers_DIR=$sdk/share/cmake/SPIRV-Headers")
fi
cmake -S "$lab/jni" -B "$out" "${opts[@]}" -G Ninja -DASR="$PWD/source" \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
    -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+i8mm+fp16 -DGGML_OPENMP=OFF \
    -DGGML_CPU_REPACK=ON -DQWEN3_ASR_TEST=OFF -DQWEN3_ASR_TIMING=OFF -DCMAKE_BUILD_TYPE=Release
cmake --build "$out" --target hexqwen -j6
cmake -DNM="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm" -DLIB="$PWD/$out/libhexqwen.so" -P "$app/src/main/cpp/check-imports.cmake"
# Keep the experiment out of the APK even when run after a regular build.
if [[ $out == vk ]]; then
    "$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" -o vk/bench.so vk/libhexqwen.so
    sha256sum vk/bench.so
    exit 0
fi
install -D out/libhexqwen.so "$app/build/qwenJni/arm64-v8a/libhexqwen.so"
