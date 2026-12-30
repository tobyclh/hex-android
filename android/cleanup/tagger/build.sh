#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
out="$PWD/app/build"
tools="${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/27.0.12077973}/toolchains/llvm/prebuilt/linux-x86_64/bin"
export RUSTUP_TOOLCHAIN="${HEX_TAGGER_TOOLCHAIN:-1.99.1}"
export CARGO_TARGET_DIR="$out/desktop-tagger"
export CC_aarch64_linux_android="$tools/aarch64-linux-android29-clang"
export CXX_aarch64_linux_android="$tools/aarch64-linux-android29-clang++"
export AR_aarch64_linux_android="$tools/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"
cd cleanup/tagger
cargo build --lib --locked --release -j 6 --target aarch64-linux-android
install -Dm644 "$CARGO_TARGET_DIR/aarch64-linux-android/release/libhextagger.so" \
    "$out/taggerJni/arm64-v8a/libhextagger.so"
