#!/usr/bin/env bash
# Builds TDLib (libtdjsonjava.so) for arm64-v8a. Takes long; needs gperf, perl, make, ninja and a host C++ compiler.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/versions.env
ndk="${ANDROID_NDK_HOME_PINNED:-${ANDROID_HOME:?set ANDROID_HOME}/ndk/$NDK_VERSION}"
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
root=$PWD
third=$root/native/third_party
work=$root/native/telegram/build
out=$root/app/src/main/jniLibs/arm64-v8a
mkdir -p "$third" "$work" "$out"

fetch() { # name url ref commit
  local dir="$third/$1"
  if [ "$(git -C "$dir" rev-parse HEAD 2>/dev/null || true)" != "$4" ]; then
    rm -rf "$dir"
    git init -q "$dir"
    git -C "$dir" fetch -q --depth 1 "$2" "$3"
    git -C "$dir" checkout -q FETCH_HEAD
  fi
  [ "$(git -C "$dir" rev-parse HEAD)" = "$4" ] || { echo "$1: unexpected commit" >&2; exit 1; }
}
fetch td https://github.com/tdlib/td "$TDLIB_COMMIT" "$TDLIB_COMMIT"
fetch openssl https://github.com/openssl/openssl "refs/tags/$OPENSSL_TAG" "$OPENSSL_COMMIT"

ssl="$work/openssl-$OPENSSL_TAG"
if [ ! -f "$ssl/lib/libcrypto.a" ]; then
  mkdir -p "$work/openssl-build"
  (
    cd "$work/openssl-build"
    export ANDROID_NDK_ROOT="$ndk" PATH="$bin:$PATH"
    "$third/openssl/Configure" android-arm64 no-shared no-tests no-apps no-docs no-legacy -D__ANDROID_API__="$MIN_SDK" \
      -ffunction-sections -fdata-sections --prefix="$ssl" --libdir=lib
    make -s -j"$(nproc)" build_libs
    make -s install_dev
  ) > "$work/openssl.log" 2>&1 || { tail -30 "$work/openssl.log" >&2; exit 1; }
fi

# Full link-time optimization of TDLib takes 10 GB of memory and more; the thin one does with far less.
sed -i 's/ -flto -Oz/ -flto=thin -Oz/' "$third/td/example/android/CMakeLists.txt"

# TDLib generates part of its sources with host tools first.
example="$third/td/example/android"
cmake -S "$example" -B "$work/host" -GNinja -DTD_ANDROID_JSON_JAVA=ON -DTD_GENERATE_SOURCE_FILES=ON
cmake --build "$work/host"

cmake -S "$example" -B "$work/arm64" -GNinja \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM="android-$MIN_SDK" -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=RelWithDebInfo -DTD_ENABLE_PCH=ON -DTD_ANDROID_JSON_JAVA=ON \
  -DOPENSSL_ROOT_DIR="$ssl" -DOPENSSL_USE_STATIC_LIBS=ON
cmake --build "$work/arm64" --target tdjni
cp "$work/arm64/libtdjsonjava.so" "$out/"

if "$bin/llvm-readelf" -lW "$out/libtdjsonjava.so" | awk '$1=="LOAD" && $NF!="0x4000" {bad=1} END {exit !bad}'; then
  echo "libtdjsonjava.so: not aligned to 16 KB" >&2; exit 1
fi
