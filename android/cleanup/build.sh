#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=app/build/holiday
args=()
if [[ ${1:-} != host ]]; then
 args+=(-DCMAKE_TOOLCHAIN_FILE="${ANDROID_HOME:?}/ndk/27.0.12077973/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static)
 out+=-android
fi
cmake -S cleanup -B "$out" -G Ninja -DCMAKE_BUILD_TYPE=Release "${args[@]}"
cmake --build "$out" -j 6 --target holiday
if [[ $out == *-android ]]; then
 install -D "$out/libholiday.so" app/build/holidayJni/arm64-v8a/libholiday.so
fi
