#!/usr/bin/env bash
# Builds libtranslate_asr.so and libtranslate_mt.so for arm64-v8a. Usage: build-native.sh [asr|mt]
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/versions.env
ndk="${ANDROID_NDK_HOME_PINNED:-${ANDROID_HOME:?set ANDROID_HOME}/ndk/$NDK_VERSION}"
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
out=app/src/main/jniLibs/arm64-v8a
mkdir -p "$out"

build_asr() {
  CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$bin/aarch64-linux-android$MIN_SDK-clang" \
    cargo build --release --locked --target aarch64-linux-android --manifest-path native/asr/Cargo.toml
  cp native/asr/target/aarch64-linux-android/release/libtranslate_asr.so "$out/"
}

build_mt() {
  cmake -S native/mt -B native/mt/build -GNinja \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM="android-$MIN_SDK" -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_ARCH=armv8-a -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_CXX_FLAGS=-w -DCMAKE_C_FLAGS=-w
  cmake --build native/mt/build --target translate_mt
  "$bin/llvm-strip" --strip-unneeded -o "$out/libtranslate_mt.so" native/mt/build/libtranslate_mt.so
}

case "${1:-all}" in
  asr) build_asr ;;
  mt) build_mt ;;
  all) build_asr; build_mt ;;
  *) echo "usage: $0 [asr|mt]" >&2; exit 2 ;;
esac

# Newer Android versions require 16 KB aligned segments.
for so in "$out"/libtranslate_*.so; do
  if "$bin/llvm-readelf" -lW "$so" | awk '$1=="LOAD" && $NF!="0x4000" {bad=1} END {exit !bad}'; then
    echo "$so: not aligned to 16 KB" >&2; exit 1
  fi
done
