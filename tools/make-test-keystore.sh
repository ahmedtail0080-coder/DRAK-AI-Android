#!/usr/bin/env bash
# Run ONCE on your own computer (needs: keytool, openssl, and the GitHub CLI `gh` logged in with access to the repo).
# Creates the persistent TEST signing key for DRAK AI debug/test APKs and stores it in GitHub Secrets. The key and password are created here
# and go only to GitHub Secrets; they are never printed. Do NOT commit the .jks and do NOT paste anything in chat.
# KEEP A BACKUP of the .jks somewhere safe (not the repository): losing it means later APKs can no longer update the installed app.
set -euo pipefail
REPO="ahmedtail0080-coder/DRAK-AI-Android"
OUT="${1:-$HOME/drakai-test.jks}"
[ -e "$OUT" ] && { echo "refusing to overwrite $OUT"; exit 1; }
command -v gh >/dev/null || { echo "install the GitHub CLI (gh) and run 'gh auth login' first"; exit 1; }
PASS="$(openssl rand -base64 24 | tr -d '=+/' | cut -c1-24)"
ALIAS="drakai-test"
keytool -genkeypair -keystore "$OUT" -alias "$ALIAS" -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$PASS" -keypass "$PASS" -dname "CN=DRAK AI test key, O=owner" >/dev/null
CERT="$(keytool -list -v -keystore "$OUT" -alias "$ALIAS" -storepass "$PASS" | awk -F'SHA256: ' '/SHA256:/{print $2}' | tr -d ':' | tr 'A-F' 'a-f')"
base64 "$OUT" | tr -d '\n' | gh secret set DRAKAI_TEST_KEYSTORE_B64 -R "$REPO"
printf %s "$PASS"  | gh secret set DRAKAI_TEST_KEYSTORE_PASSWORD -R "$REPO"
printf %s "$ALIAS" | gh secret set DRAKAI_TEST_KEY_ALIAS -R "$REPO"
printf %s "$PASS"  | gh secret set DRAKAI_TEST_KEY_PASSWORD -R "$REPO"
gh variable set DRAKAI_TEST_CERT_SHA256 -R "$REPO" --body "$CERT"
echo "Done. Keystore file: $OUT (back it up). Certificate SHA-256 (public): $CERT"
