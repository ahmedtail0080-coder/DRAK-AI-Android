#!/usr/bin/env bash
# DRAK AI — one-time creation of the persistent TEST signing key, stored in GitHub Secrets.
# Works on Linux/macOS and on Termux (Android 8.1+).  Run it yourself; nobody else should run it for you.
#
#   bash tools/make-test-keystore.sh --check      only checks tools, login, permissions and existing secrets; creates NOTHING
#   bash tools/make-test-keystore.sh              creates the key and the secrets (refuses if they already exist)
#   bash tools/make-test-keystore.sh --replace    replaces an existing key (asks you to type a confirmation; read the warning!)
#
# Guarantees: the key and password are random, live only in a private temp dir (mode 700) and in the keystore file (mode 600); the password
# is never given to a program as a command-line argument (only through files/stdin) and is never printed or logged; if any upload fails
# everything this run created on GitHub is removed again, so you are never left with half a configuration.
set -euo pipefail
set +x
umask 077

REPO="ahmedtail0080-coder/DRAK-AI-Android"
SECRETS=(DRAKAI_TEST_KEYSTORE_B64 DRAKAI_TEST_KEYSTORE_PASSWORD DRAKAI_TEST_KEY_ALIAS DRAKAI_TEST_KEY_PASSWORD)
VAR=DRAKAI_TEST_CERT_SHA256
ALIAS="drakai-test"
MODE="create"; OUT=""
for a in "$@"; do case "$a" in
  --check) MODE="check" ;; --replace) MODE="replace" ;;
  -h|--help) sed -n 2,13p "$0"; exit 0 ;;
  *) OUT="$a" ;;
esac; done
OUT="${OUT:-$HOME/drakai-test.jks}"

die() { echo "ERROR: $*" >&2; exit 1; }
say() { echo "• $*"; }

# ---- 1. tools -------------------------------------------------------------------------------------------------------------------------
missing=()
for t in gh keytool openssl base64 tr awk; do command -v "$t" >/dev/null 2>&1 || missing+=("$t"); done
if [ ${#missing[@]} -gt 0 ]; then
  echo "Missing tools: ${missing[*]}" >&2
  echo "Termux: pkg update && pkg install gh openjdk-17 openssl-tool coreutils gawk" >&2
  echo "Linux/macOS: install the GitHub CLI (gh), a JDK (keytool) and openssl." >&2
  exit 1
fi
say "tools found: gh, keytool, openssl, base64"

# ---- 2. GitHub login and permissions (read-only checks) ----------------------------------------------------------------------------------
gh auth status >/dev/null 2>&1 || die "not logged in to GitHub. Run: gh auth login   (choose GitHub.com, HTTPS, and log in with the browser/device code)"
ADMIN="$(gh api "repos/$REPO" --jq '.permissions.admin' 2>/dev/null || true)"
[ "$ADMIN" = "true" ] || die "your GitHub account does not have admin permission on $REPO (needed to write Actions secrets). Log in as the repository owner."
gh secret list -R "$REPO" >/dev/null 2>&1 || die "your login cannot manage secrets of $REPO. If you use a token, it needs the 'repo' scope (classic) or Secrets+Variables read/write (fine-grained)."
gh variable list -R "$REPO" >/dev/null 2>&1 || die "your login cannot manage variables of $REPO (same permission as above)."
say "logged in with enough permission on $REPO"

# ---- 3. existing configuration -----------------------------------------------------------------------------------------------------------
names() { gh secret list -R "$REPO" 2>/dev/null | awk '{print $1}'; gh variable list -R "$REPO" 2>/dev/null | awk '{print $1}'; }
EXIST="$(names || true)"
found=()
for n in "${SECRETS[@]}" "$VAR"; do printf '%s\n' "$EXIST" | grep -qx "$n" && found+=("$n") || true; done
if [ ${#found[@]} -gt 0 ]; then
  say "already configured on GitHub: ${found[*]}"
  if [ "$MODE" != "replace" ]; then
    [ "$MODE" = "check" ] && { say "check finished: a key already exists; nothing was changed."; exit 0; }
    die "a signing key is already configured. Replacing it makes every APK built so far (with the old key) impossible to update in place. Nothing was changed. To replace it on purpose run again with --replace."
  fi
  echo
  echo "WARNING: you are about to REPLACE the signing key. Phones with an app installed from the old key will refuse updates (Android"
  echo "signature mismatch) until you use the separate test package or uninstall (which deletes app data)."
  [ -r /dev/tty ] || die "--replace needs an interactive terminal for the confirmation."
  printf 'Type exactly  REPLACE KEY  to continue: ' >/dev/tty
  read -r ANS </dev/tty
  [ "$ANS" = "REPLACE KEY" ] || die "confirmation not given. Nothing was changed."
elif [ "$MODE" = "replace" ]; then
  die "--replace was given but no key is configured; run without --replace."
fi
[ "$MODE" = "check" ] && { say "check finished: everything is ready. Nothing was created. Run the script without --check to create the key."; exit 0; }

# ---- 4. output file ----------------------------------------------------------------------------------------------------------------------
[ -e "$OUT" ] && die "$OUT already exists; it is never overwritten. Choose another path: bash $0 /path/new.jks"
OUTDIR="$(dirname "$OUT")"; [ -d "$OUTDIR" ] && [ -w "$OUTDIR" ] || die "cannot write to $OUTDIR"

# ---- 5. generate (private temp dir; password only in files) --------------------------------------------------------------------------------
WORK="$(mktemp -d "${TMPDIR:-/tmp}/drakai-key.XXXXXX")"; chmod 700 "$WORK"
CREATED_SECRETS=(); CREATED_VAR=0; OK=0
cleanup() {
  rc=$?
  if [ "$OK" != "1" ]; then
    # undo anything this run created on GitHub, and the unused local key, so no misleading partial setup remains
    for n in "${CREATED_SECRETS[@]:-}"; do [ -n "$n" ] && gh secret delete "$n" -R "$REPO" >/dev/null 2>&1 || true; done
    [ "$CREATED_VAR" = "1" ] && gh variable delete "$VAR" -R "$REPO" >/dev/null 2>&1 || true
    rm -f "$OUT"
    [ $rc -ne 0 ] && echo "FAILED. Whatever this run had already uploaded was removed again, so no half-finished (mixed) signing setup remains; the build will simply report BLOCKED until you retry." >&2
  fi
  [ -d "$WORK" ] && { for f in "$WORK"/*; do [ -f "$f" ] && { shred -u "$f" 2>/dev/null || rm -f "$f"; }; done; rmdir "$WORK" 2>/dev/null || true; }
  exit $rc
}
trap cleanup EXIT INT TERM HUP

openssl rand -base64 36 | tr -d '=+/\n' | cut -c1-32 > "$WORK/pw"; chmod 600 "$WORK/pw"
[ "$(wc -c < "$WORK/pw")" -ge 24 ] || die "could not generate a strong password"
keytool -J-Duser.language=en -genkeypair -keystore "$OUT" -alias "$ALIAS" -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass:file "$WORK/pw" -keypass:file "$WORK/pw" -dname "CN=DRAK AI test key, O=owner" >/dev/null 2>"$WORK/err" || { cat "$WORK/err" >&2; die "keytool failed"; }
chmod 600 "$OUT"
CERT="$(keytool -J-Duser.language=en -list -v -keystore "$OUT" -alias "$ALIAS" -storepass:file "$WORK/pw" 2>/dev/null | awk -F'SHA256: ' '/SHA256:/{print $2; exit}' | tr -d ': \r' | tr 'A-F' 'a-f')"
printf '%s' "$CERT" | grep -Eq '^[0-9a-f]{64}$' || die "could not read the certificate fingerprint"
base64 < "$OUT" | tr -d '\n' > "$WORK/b64"
printf %s "$ALIAS" > "$WORK/alias"
say "key created (file mode 600): $OUT"

# ---- 6. upload (values go through stdin only) ----------------------------------------------------------------------------------------------
put() { # name file
  gh secret set "$1" -R "$REPO" < "$2" >/dev/null 2>&1 || die "uploading $1 failed (network/permission). Rolling back."
  CREATED_SECRETS+=("$1")
}
put DRAKAI_TEST_KEYSTORE_B64 "$WORK/b64"
put DRAKAI_TEST_KEYSTORE_PASSWORD "$WORK/pw"
put DRAKAI_TEST_KEY_ALIAS "$WORK/alias"
put DRAKAI_TEST_KEY_PASSWORD "$WORK/pw"
gh variable set "$VAR" -R "$REPO" --body "$CERT" >/dev/null 2>&1 || die "setting $VAR failed. Rolling back."
CREATED_VAR=1

# ---- 7. verify what GitHub reports (names only; secret values cannot be read back) --------------------------------------------------
NOW="$(gh secret list -R "$REPO" 2>/dev/null | awk '{print $1}' || true)"
for n in "${SECRETS[@]}"; do printf '%s\n' "$NOW" | grep -qx "$n" || die "secret $n is not listed after upload. Rolling back."; done
[ "$(gh variable get "$VAR" -R "$REPO" 2>/dev/null || true)" = "$CERT" ] || die "$VAR does not match after upload. Rolling back."
OK=1
echo
echo "DONE. 4 secrets and 1 variable are set on $REPO."
echo "Certificate SHA-256 (public, not secret): $CERT"
echo "Keystore file: $OUT"
echo "NOW: copy that file to a safe place outside the repository (it cannot be recovered from GitHub). In Termux:"
echo "  termux-setup-storage   (once, allow the permission)   then   cp \"$OUT\" ~/storage/shared/Download/drakai-test.jks"
echo "Then tell Claude the setup is complete."
