#!/usr/bin/env bash
# usage: ci/verify-signature.sh app.apk [expected_cert_sha256]
# Verifies the APK signature with apksigner, prints SIGNER_CERT_SHA256=<hex>, and exits non-zero if verification fails or the certificate
# differs from the expected (reference) digest.
set -uo pipefail
APK="$1"; EXPECTED="${2:-}"
APKSIGNER="${APKSIGNER:-$(ls "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)}"
OUT="$("$APKSIGNER" verify --verbose --print-certs "$APK" 2>&1)" || { echo "$OUT" | head -20; echo "SIGNATURE_VERIFY=FAILED"; exit 2; }
echo "$OUT" | grep -E "^Verifies|Verified using|Number of signers"
CERT="$(echo "$OUT" | grep -iE 'certificate SHA-256 digest' | head -1 | sed -E 's/.*digest:? *//' | tr 'A-F' 'a-f' | tr -d ' :\r')"
[ -n "$CERT" ] || { echo "$OUT" | head -30; echo "SIGNATURE_VERIFY=NO_CERT"; exit 2; }
echo "SIGNATURE_VERIFY=OK"; echo "SIGNER_CERT_SHA256=$CERT"
if [ -n "$EXPECTED" ]; then
  EXP="$(echo "$EXPECTED" | tr 'A-F' 'a-f' | tr -d ': ')"
  [ "$CERT" = "$EXP" ] || { echo "CERT_MATCH=MISMATCH (expected $EXP)"; exit 3; }
  echo "CERT_MATCH=OK"
fi
