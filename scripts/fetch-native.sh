#!/usr/bin/env bash
# Downloads native sources at pinned commits and the sherpa-onnx AAR.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/versions.env
root=$PWD
third=native/third_party
mkdir -p "$third" app/libs

fetch() { # name url commit [sparse paths...]
  local dir="$third/$1" url=$2 commit=$3
  shift 3
  [ "$(git -C "$dir" rev-parse HEAD 2>/dev/null || true)" = "$commit" ] && [ -f "$dir/.fetched" ] && return
  rm -rf "$dir"
  git init -q "$dir"
  git -C "$dir" remote add origin "$url"
  if [ $# -gt 0 ]; then git -C "$dir" sparse-checkout set --no-cone "$@"; fi
  git -C "$dir" fetch -q --depth 1 --filter=blob:none origin "$commit"
  git -C "$dir" checkout -q FETCH_HEAD
}

# The tinyasr repository holds >1 GB of models: take only the sources.
fetch tinyasr https://github.com/dkaraush/tinyasr "$TINYASR_COMMIT" /src/ /include/ /Cargo.toml /README.md /LICENSE
touch "$third/tinyasr/.fetched"

berg="$third/bergamot-translator"
fetch bergamot-translator https://github.com/niedev/bergamot-translator "$BERGAMOT_COMMIT"
if [ ! -f "$berg/.fetched" ]; then
  git -C "$berg" submodule update -q --init --depth 1 --jobs 4 3rd_party/marian-dev 3rd_party/ssplit-cpp
  git -C "$berg/3rd_party/marian-dev" submodule update -q --init --depth 1 --jobs 4 \
    src/3rd_party/sentencepiece src/3rd_party/intgemm src/3rd_party/ruy src/3rd_party/simd_utils
  git -C "$berg/3rd_party/marian-dev/src/3rd_party/ruy" submodule update -q --init --depth 1 third_party/cpuinfo || true
  touch "$berg/.fetched"
fi
# The engine keeps two extra copies of every model in memory, see docs/TECH_ANALYSIS.md.
apply_patch() { # directory name
  local patch="$root/native/patches/$2.patch"
  git -C "$1" apply --reverse --check "$patch" 2>/dev/null || git -C "$1" apply "$patch"
}
apply_patch "$berg" bergamot-translator
apply_patch "$berg/3rd_party/marian-dev" marian-dev

aar="app/libs/sherpa-onnx-$SHERPA_VERSION.aar"
check() { echo "$SHERPA_SHA256  $1" | sha256sum -c --quiet - 2>/dev/null; }
if ! { [ -f "$aar" ] && check "$aar"; }; then
  curl -fsSL --retry 3 -o "$aar.part" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$SHERPA_VERSION/sherpa-onnx-static-link-onnxruntime-$SHERPA_VERSION.aar"
  check "$aar.part" || { echo "sherpa-onnx AAR: SHA-256 mismatch" >&2; exit 1; }
  mv "$aar.part" "$aar"
fi
