#!/usr/bin/env bash
# Fails unless the APK is signed with the one key of this project. Usage: check-signature.sh APK
set -euo pipefail
# Fingerprint of the certificate. It is public: every APK contains it.
expected=43ed0594bc4c090c261799c17fab0b7b93f1ace8186830f6d34d92d3046b63c6
tools=$(ls -d "${ANDROID_HOME:?set ANDROID_HOME}"/build-tools/* | sort -V | tail -1)
actual=$("$tools/apksigner" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
if [ "$actual" != "$expected" ]; then
  echo "$1: wrong signature ${actual:-none}, it would not install as an update. See docs/SIGNING.md" >&2
  exit 1
fi
echo "signature is right"
