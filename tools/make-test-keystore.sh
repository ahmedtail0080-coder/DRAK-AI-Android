#!/usr/bin/env bash
# DRAK AI — one-time creation of the persistent TEST signing key, stored in GitHub Secrets, plus an ENCRYPTED recovery bundle.
# Works on Linux/macOS and (untested so far) on Termux. Run it yourself; nobody else should run it for you.
#
#   bash tools/make-test-keystore.sh --check                     check tools, login, permissions and the current GitHub state; creates NOTHING
#   bash tools/make-test-keystore.sh [path/to/key.jks]           create key + recovery bundle + secrets (only when NOTHING is configured yet)
#   bash tools/make-test-keystore.sh --restore bundle.enc out.jks   decrypt a recovery bundle on your own computer and verify it
#
# Replacing or rotating an existing key is intentionally NOT supported (--replace is disabled): `gh secret set` overwrites the old value
# and there is no safe way to put it back. If anything is already configured the script stops without changing anything.
# Guarantees: random password; key file mode 600; private temp dir mode 700; passwords only via files/stdin (never command-line arguments)
# and never printed; the encrypted recovery bundle is created and test-decrypted BEFORE anything is uploaded; if an upload fails, the
# secrets this run created are removed again (this run only ever creates, it never overwrites).
set -euo pipefail
set +x
umask 077

REPO="ahmedtail0080-coder/DRAK-AI-Android"
SECRETS=(DRAKAI_TEST_KEYSTORE_B64 DRAKAI_TEST_KEYSTORE_PASSWORD DRAKAI_TEST_KEY_ALIAS DRAKAI_TEST_KEY_PASSWORD)
VAR=DRAKAI_TEST_CERT_SHA256
ALIAS="drakai-test"
KEYSIZE="${DRAKAI_KEYSIZE:-4096}"
ITER=600000
MODE="create"; OUT=""; BUNDLE_IN=""
while [ $# -gt 0 ]; do case "$1" in
  --check) MODE="check" ;;
  --replace) echo "ERROR: --replace is disabled. Replacing the signing key could not be undone safely (the old secret values cannot be restored). Nothing was changed." >&2; exit 1 ;;
  --restore) MODE="restore"; BUNDLE_IN="${2:-}"; OUT="${3:-}"; shift 2 || true; shift || true; break ;;
  -h|--help) sed -n 2,16p "$0"; exit 0 ;;
  *) OUT="$1" ;;
esac; shift; done

die() { echo "ERROR: $*" >&2; exit 1; }
say() { echo "• $*"; }

# ---- tools: every command this script really uses ---------------------------------------------------------------------------------------
NEEDED=(gh keytool openssl base64 tr awk mktemp chmod wc cut grep sed tar dirname head cat rm cmp)
[ "$MODE" = "restore" ] && NEEDED=(keytool openssl tr awk mktemp chmod wc grep sed tar dirname head cat rm cmp)
missing=()
for t in "${NEEDED[@]}"; do command -v "$t" >/dev/null 2>&1 || missing+=("$t"); done
if [ ${#missing[@]} -gt 0 ]; then
  echo "Missing tools: ${missing[*]}" >&2
  echo "Termux: pkg update && pkg install gh openjdk-17 openssl-tool coreutils gawk grep sed tar diffutils curl" >&2
  echo "Linux/macOS: install the GitHub CLI (gh), a JDK (keytool), openssl and the usual coreutils." >&2
  exit 1
fi

WORK="$(mktemp -d "${TMPDIR:-/tmp}/drakai-key.XXXXXX")"; chmod 700 "$WORK"
CREATED_SECRETS=(); CREATED_VAR=0; OK=0; CLEAN_OUT=""; CLEAN_BUNDLE=""
cleanup() {
  rc=$?
  if [ "$OK" != "1" ]; then
    for n in "${CREATED_SECRETS[@]:-}"; do [ -n "$n" ] && gh secret delete "$n" -R "$REPO" >/dev/null 2>&1 || true; done
    [ "$CREATED_VAR" = "1" ] && gh variable delete "$VAR" -R "$REPO" >/dev/null 2>&1 || true
    [ -n "$CLEAN_OUT" ] && rm -f "$CLEAN_OUT" "$CLEAN_OUT.credentials"
    [ -n "$CLEAN_BUNDLE" ] && rm -f "$CLEAN_BUNDLE"
    if [ $rc -ne 0 ]; then
      if [ "$MODE" = "restore" ]; then echo "FAILED (exit $rc). Nothing was written." >&2
      elif [ ${#CREATED_SECRETS[@]} -gt 0 ] || [ "$CREATED_VAR" = "1" ]; then echo "FAILED (exit $rc). What this run created on GitHub was removed again; nothing pre-existing was touched." >&2
      else echo "FAILED (exit $rc). Nothing was changed on GitHub." >&2; fi
    fi
  fi
  if [ -d "$WORK" ]; then for f in "$WORK"/* "$WORK"/*/*; do [ -f "$f" ] && { shred -u "$f" 2>/dev/null || rm -f "$f"; }; done; rm -rf "$WORK"; fi
  exit $rc
}
trap cleanup EXIT INT TERM HUP

sha256f() { openssl dgst -sha256 "$1" | awk '{print $NF}'; }
fingerprint() { # keystore alias passfile
  keytool -J-Duser.language=en -list -v -keystore "$1" -alias "$2" -storepass:file "$3" 2>/dev/null | awk -F'SHA256: ' '/SHA256:/{print $2; exit}' | tr -d ': \r' | tr 'A-F' 'a-f'
}

# decrypt + verify a recovery bundle into $2 (a new dir). Needs the recovery password file $3. Prints the certificate fingerprint on success.
open_bundle() { # bundle destdir rpwfile
  openssl enc -d -aes-256-cbc -pbkdf2 -iter "$ITER" -in "$1" -out "$2/b.tar" -pass "file:$3" 2>/dev/null || return 1
  mkdir -p "$2/x"; tar -xf "$2/b.tar" -C "$2/x" 2>/dev/null || return 1
  for f in keystore.jks credentials.txt; do [ -f "$2/x/$f" ] || return 1; done
  while read -r h f; do [ "$(sha256f "$2/x/$f")" = "$h" ] || return 1; done < "$2/x/SHA256SUMS"
  local al sp fp rec
  al="$(sed -n 's/^alias=//p' "$2/x/credentials.txt")"; sp="$(sed -n 's/^store_password=//p' "$2/x/credentials.txt")"; rec="$(sed -n 's/^cert_sha256=//p' "$2/x/credentials.txt")"
  printf %s "$sp" > "$2/sp"; chmod 600 "$2/sp"
  fp="$(fingerprint "$2/x/keystore.jks" "$al" "$2/sp")"
  [ -n "$fp" ] && [ "$fp" = "$rec" ] || return 1
  printf %s "$fp"
}

# ---- restore mode: runs on your own computer, touches nothing on GitHub ---------------------------------------------------------------
if [ "$MODE" = "restore" ]; then
  [ -f "$BUNDLE_IN" ] || die "usage: $0 --restore bundle.enc out.jks"
  [ -n "$OUT" ] && [ ! -e "$OUT" ] && [ ! -e "$OUT.credentials" ] || die "choose a NEW output path (existing files are never overwritten)"
  if [ -n "${DRAKAI_RECOVERY_PASSWORD_FILE:-}" ]; then cat "$DRAKAI_RECOVERY_PASSWORD_FILE" > "$WORK/rpw"
  else
    [ -r /dev/tty ] || die "an interactive terminal is needed to ask for the recovery password."
    printf 'Recovery password (hidden): ' >&2; IFS= read -rs RP </dev/tty; echo >&2
    printf %s "$RP" > "$WORK/rpw"; unset RP
  fi
  chmod 600 "$WORK/rpw"
  FP="$(open_bundle "$BUNDLE_IN" "$WORK" "$WORK/rpw")" || die "could not open the bundle: wrong recovery password, damaged file, or altered content. Nothing was written."
  cat "$WORK/x/keystore.jks" > "$OUT"; chmod 600 "$OUT"
  cat "$WORK/x/credentials.txt" > "$OUT.credentials"; chmod 600 "$OUT.credentials"
  OK=1
  echo "Restored and verified. Certificate SHA-256: $FP"
  echo "Keystore: $OUT   Credentials (alias and passwords, mode 600): $OUT.credentials"
  exit 0
fi

# ---- GitHub login and permissions (read-only checks) --------------------------------------------------------------------------------------
gh auth status >/dev/null 2>&1 || die "not logged in to GitHub. Run: gh auth login   (GitHub.com, HTTPS, log in with the browser/device code)"
ADMIN="$(gh api "repos/$REPO" --jq '.permissions.admin' 2>/dev/null || true)"
[ "$ADMIN" = "true" ] || die "your GitHub account does not have admin permission on $REPO (needed to write Actions secrets). Log in as the repository owner."
gh secret list -R "$REPO" >/dev/null 2>&1 || die "your login cannot manage secrets of $REPO. A token needs the 'repo' scope (classic) or Secrets+Variables read/write (fine-grained)."
gh variable list -R "$REPO" >/dev/null 2>&1 || die "your login cannot manage variables of $REPO (same permission as above)."
say "tools found; logged in with enough permission on $REPO"

# ---- current state: none / partial / complete ---------------------------------------------------------------------------------------------
EXIST="$( { gh secret list -R "$REPO" 2>/dev/null | awk '{print $1}'; gh variable list -R "$REPO" 2>/dev/null | awk '{print $1}'; } || true)"
present=(); absent=()
for n in "${SECRETS[@]}" "$VAR"; do if printf '%s\n' "$EXIST" | grep -qx "$n"; then present+=("$n"); else absent+=("$n"); fi; done
if [ ${#present[@]} -eq 0 ]; then STATE="none"; elif [ ${#absent[@]} -eq 0 ]; then STATE="complete"; else STATE="partial"; fi
case "$STATE" in
  none) say "state: NONE — no signing configuration exists yet" ;;
  complete) say "state: COMPLETE — all of: ${present[*]} exist" ;;
  partial) say "state: PARTIAL — present: ${present[*]} ; missing: ${absent[*]}" ;;
esac
if [ "$MODE" = "check" ]; then
  [ "$STATE" = "partial" ] && { echo "CHECK FAILED: partial configuration. Nothing was changed. Decide by hand which of the listed items belong to you." >&2; exit 3; }
  [ "$STATE" = "complete" ] && say "check finished: already configured; creating is refused. Nothing was changed."
  [ "$STATE" = "none" ] && say "check finished: ready. Nothing was created."
  exit 0
fi
[ "$STATE" = "none" ] || die "signing configuration already exists ($STATE). This script never replaces or completes it. Nothing was changed."

# ---- output paths ---------------------------------------------------------------------------------------------------------------------------
OUT="${OUT:-$HOME/drakai-test.jks}"; BUNDLE="${OUT%.jks}-recovery.enc"
[ ! -e "$OUT" ] && [ ! -e "$BUNDLE" ] || die "$OUT or $BUNDLE already exists; existing files are never overwritten. Choose another path."
[ -d "$(dirname "$OUT")" ] && [ -w "$(dirname "$OUT")" ] || die "cannot write to $(dirname "$OUT")"

# ---- recovery password (chosen by you, separate from the key password) ----------------------------------------------------------------------
if [ -n "${DRAKAI_RECOVERY_PASSWORD_FILE:-}" ]; then cat "$DRAKAI_RECOVERY_PASSWORD_FILE" > "$WORK/rpw"
else
  [ -r /dev/tty ] || die "an interactive terminal is needed to ask for the recovery password."
  printf 'Choose a RECOVERY password (12+ characters, different from anything else; store it in a password manager): ' >&2; IFS= read -rs P1 </dev/tty; echo >&2
  printf 'Repeat it: ' >&2; IFS= read -rs P2 </dev/tty; echo >&2
  [ "$P1" = "$P2" ] || die "the two recovery passwords differ"
  printf %s "$P1" > "$WORK/rpw"; unset P1 P2
fi
chmod 600 "$WORK/rpw"; [ "$(wc -c < "$WORK/rpw")" -ge 12 ] || die "the recovery password must be at least 12 characters"

# ---- generate the key -----------------------------------------------------------------------------------------------------------------------
CLEAN_OUT="$OUT"; CLEAN_BUNDLE="$BUNDLE"
openssl rand -base64 36 | tr -d '=+/\n' | cut -c1-32 > "$WORK/pw"; chmod 600 "$WORK/pw"
[ "$(wc -c < "$WORK/pw")" -ge 24 ] || die "could not generate a strong password"
keytool -J-Duser.language=en -genkeypair -keystore "$OUT" -alias "$ALIAS" -keyalg RSA -keysize "$KEYSIZE" -validity 10000 \
  -storepass:file "$WORK/pw" -keypass:file "$WORK/pw" -dname "CN=DRAK AI test key, O=owner" >/dev/null 2>"$WORK/err" || { cat "$WORK/err" >&2; die "keytool failed"; }
chmod 600 "$OUT"
CERT="$(fingerprint "$OUT" "$ALIAS" "$WORK/pw")"
printf '%s' "$CERT" | grep -Eq '^[0-9a-f]{64}$' || die "could not read the certificate fingerprint"
say "key created (file mode 600)"

# ---- encrypted recovery bundle: JKS + store password + key password + alias + certificate fingerprint -------------------------------------
mkdir -p "$WORK/pack"; chmod 700 "$WORK/pack"
cat "$OUT" > "$WORK/pack/keystore.jks"
{ echo "alias=$ALIAS"; echo "store_password=$(cat "$WORK/pw")"; echo "key_password=$(cat "$WORK/pw")"; echo "cert_sha256=$CERT"; echo "created=$(date -u +%Y-%m-%dT%H:%M:%SZ)"; } > "$WORK/pack/credentials.txt"
{ echo "$(sha256f "$WORK/pack/keystore.jks") keystore.jks"; echo "$(sha256f "$WORK/pack/credentials.txt") credentials.txt"; } > "$WORK/pack/SHA256SUMS"
tar -cf "$WORK/pack.tar" -C "$WORK/pack" keystore.jks credentials.txt SHA256SUMS
openssl enc -aes-256-cbc -pbkdf2 -iter "$ITER" -salt -in "$WORK/pack.tar" -out "$BUNDLE" -pass "file:$WORK/rpw" 2>/dev/null || die "could not encrypt the recovery bundle"
chmod 600 "$BUNDLE"
mkdir -p "$WORK/verify"; chmod 700 "$WORK/verify"
BFP="$(open_bundle "$BUNDLE" "$WORK/verify" "$WORK/rpw")" || die "the recovery bundle failed its own test-decryption; nothing was uploaded"
[ "$BFP" = "$CERT" ] && cmp -s "$WORK/verify/x/keystore.jks" "$OUT" || die "the recovery bundle does not match the key; nothing was uploaded"
say "recovery bundle created and test-decrypted OK (AES-256-CBC, PBKDF2-SHA256, $ITER iterations)"
base64 < "$OUT" | tr -d '\n' > "$WORK/b64"
printf %s "$ALIAS" > "$WORK/alias"

# ---- upload (values go through stdin only) -------------------------------------------------------------------------------------------------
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

# ---- verify what GitHub reports (names only; secret values cannot be read back) ----------------------------------------------------------
NOW="$(gh secret list -R "$REPO" 2>/dev/null | awk '{print $1}' || true)"
for n in "${SECRETS[@]}"; do printf '%s\n' "$NOW" | grep -qx "$n" || die "secret $n is not listed after upload. Rolling back."; done
[ "$(gh variable get "$VAR" -R "$REPO" 2>/dev/null || true)" = "$CERT" ] || die "$VAR does not match after upload. Rolling back."
OK=1
echo
echo "DONE. 4 secrets and 1 variable are set on $REPO."
echo "Certificate SHA-256 (public, not secret): $CERT"
echo "Recovery bundle (encrypted): $BUNDLE"
echo "NOW: copy ONLY the encrypted bundle to a safe place of your own (PC, password-manager attachment, private cloud) and keep the recovery"
echo "password separately. Do not put the plain .jks ($OUT) in a shared folder such as Download. Then tell Claude the setup is complete."
