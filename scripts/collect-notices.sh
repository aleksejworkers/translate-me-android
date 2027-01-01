#!/usr/bin/env bash
# Rebuilds the licence texts shown in the app. Run after changing a library, then commit the result.
# Needs the sources from fetch-native.sh and Rust. NTgCalls brings its own list inside the APK.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/versions.env
out=app/src/main/assets/licenses
third=native/third_party
marian=$third/bergamot-translator/3rd_party/marian-dev
mkdir -p "$out"
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT

add() { # name, then files
  local name=$1; shift
  printf '\n\n=== %s ===\n\n' "$name" >> "$tmp"
  for file in "$@"; do [ -s "$file" ] || { echo "$name: no $file" >&2; exit 1; }; cat "$file" >> "$tmp"; done
}
web() { # name, repository, revision, then paths
  local name=$1 repo=$2 rev=$3; shift 3
  printf '\n\n=== %s ===\n\n' "$name" >> "$tmp"
  for path in "$@"; do curl -fsSL --retry 3 "https://raw.githubusercontent.com/$repo/$rev/$path" >> "$tmp"; done
}

cp LICENSE "$out/GPL-3.0.txt"

# Recognition. The licence of tinyasr itself is GPL-3.0-or-later.
cargo metadata --locked --format-version 1 --filter-platform aarch64-linux-android --manifest-path native/asr/Cargo.toml |
  python3 -c '
import glob, json, os, sys
for p in sorted(json.load(sys.stdin)["packages"], key=lambda p: p["name"]):
    if p["source"]:
        files = sorted(f for f in glob.glob(os.path.dirname(p["manifest_path"]) + "/*") if os.path.basename(f).upper().startswith(("LICENSE", "COPYING", "COPYRIGHT", "UNLICENSE")))
        print(p["name"], p["version"], p["license"], sep=" ", end="\t")
        print(*files, sep="\t")' |
  while IFS=$'\t' read -r name files; do
    if [ -z "$files" ]; then printf '\n\n=== Rust: %s ===\n' "$name" >> "$tmp"; echo "no licence file: $name" >&2; continue; fi
    IFS=$'\t' read -ra list <<< "$files"
    add "Rust: $name" "${list[@]}"
  done

# Translation.
add "bergamot-translator" "$third/bergamot-translator/LICENSE"
add "ssplit-cpp" "$third/bergamot-translator/3rd_party/ssplit-cpp/LICENSE.md"
add "PCRE2" "$third/bergamot-translator/3rd_party/ssplit-cpp/src/3rd-party/pcre2-10.39/COPYING"
web "PCRE2 licence" PCRE2Project/pcre2 pcre2-10.39 LICENCE
add "Marian" "$marian/LICENSE.md"
for name in ruy ruy/third_party/cpuinfo pathie-cpp spdlog yaml-cpp sentencepiece sentencepiece/third_party/absl \
  sentencepiece/third_party/darts_clone sentencepiece/third_party/protobuf-lite sentencepiece/third_party/esaxx \
  intgemm phf CLI faiss zstr cnpy mio simd_utils; do
  add "$name" "$marian/src/3rd_party/$name/LICENSE"
done

# Voices. Revisions come from the cmake directory of sherpa-onnx.
web "sherpa-onnx $SHERPA_VERSION" k2-fsa/sherpa-onnx "v$SHERPA_VERSION" LICENSE
web "ONNX Runtime 1.28.2" microsoft/onnxruntime v1.28.2 LICENSE ThirdPartyNotices.txt
web "espeak-ng (GPL-3.0-or-later)" csukuangfj/espeak-ng ed530aa113046142eb5115cf2fc9157854d0ffe1 COPYING.APACHE COPYING.BSD2 COPYING.UCD
web "piper-phonemize" csukuangfj/piper-phonemize f3ff95afc03640bc1399e113e83361192a2fafb4 LICENSE.md
web "OpenFst" csukuangfj/openfst v1.8.5-2026-07-09 COPYING
web "kaldi-native-fbank" csukuangfj/kaldi-native-fbank v1.22.3 LICENSE
web "kaldi-decoder" k2-fsa/kaldi-decoder v0.3.0 LICENSE
web "hclust-cpp" csukuangfj/hclust-cpp 2026-02-25 LICENSE
web "simple-sentencepiece" pkufool/simple-sentencepiece v0.7 LICENSE
web "nlohmann/json" nlohmann/json v3.12.0 LICENSE.MIT
web "Silero VAD" snakers4/silero-vad master LICENSE

# Calls.
web "TDLib" tdlib/td "$TDLIB_COMMIT" LICENSE_1_0.txt
web "OpenSSL" openssl/openssl "$OPENSSL_COMMIT" LICENSE.txt
web "Shizuku API" RikkaApps/Shizuku-API master LICENSE
web "LLVM libc++" llvm/llvm-project llvmorg-19.1.0 libcxx/LICENSE.TXT

web "Geologica font" google/fonts main ofl/geologica/OFL.txt

cat >> "$tmp" <<'EOF'


=== AndroidX, Jetpack Compose, Kotlin, Kotlin Coroutines, Apache Commons, Guava ListenableFuture, JSpecify ===

Apache License 2.0. Its full text is above, under sherpa-onnx.


=== Voices and models (downloaded separately) ===

Speech recognition: TinyASR models, GPL-3.0-or-later.
Translation: Mozilla translation models, Mozilla Public License 2.0. Its text is above, under bergamot-translator.
Translation between Russian and Ukrainian: opus-mt-tc-big-zle-zle by the Language Technology Research Group at the University of Helsinki (OPUS-MT), Apache License 2.0. Its text is above, under sherpa-onnx. Changed: compressed to 8 bits, one vocabulary for both sides.
Voices, made with Piper:
English: kristin, LibriVox recordings, public domain.
Russian: denis, dataset CC0, trained from the rdh voice, CC0.
German: thorsten, dataset CC0, trained from the rdh voice, CC0.
Polish: gosia, dataset CC0, trained from hifi_tts_92.
Ukrainian: ukrainian_tts, speaker Tetiana, dataset CC0. Its stress dictionary is made from the English Wiktionary (extracted by kaikki.org) and the Ukrainian Wiktionary (extracted by accentuk-api), by the contributors of Wiktionary, Creative Commons Attribution-ShareAlike 4.0 (creativecommons.org/licenses/by-sa/4.0). Changed: only the position of the stress is kept.
hifi_tts_92 is the voice of Cori Samuel, reader 92 of the Hi-Fi Multi-Speaker English TTS Dataset by NVIDIA Corporation (openslr.org/109), Creative Commons Attribution 4.0 (creativecommons.org/licenses/by/4.0). The voices were changed: trained on other recordings and compressed.
EOF
sed 's/\r$//; s/\f//g' "$tmp" | sed '1,2d' > "$out/NOTICES.txt"
wc -c "$out"/*
