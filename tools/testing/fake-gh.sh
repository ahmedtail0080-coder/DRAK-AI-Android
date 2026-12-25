#!/usr/bin/env bash
# Fake GitHub CLI used ONLY by tests of tools/make-test-keystore.sh. It never talks to the network. State lives in $FAKE_GH_STATE.
# Env: FAKE_GH_LOG (file), FAKE_GH_ADMIN (true/false), FAKE_GH_FAIL_SET_AT (n: the n-th `secret set` fails), FAKE_GH_FAIL_VAR (1: `variable set` fails)
set -u
S="${FAKE_GH_STATE:?}"; mkdir -p "$S/secrets" "$S/vars"
echo "gh $*" >> "${FAKE_GH_LOG:?}"
cmd="$1"; shift
case "$cmd" in
  auth) exit 0 ;;
  api) echo "${FAKE_GH_ADMIN:-true}"; exit 0 ;;
  secret|variable)
    sub="$1"; shift; name="${1:-}"; dir="$S/secrets"; [ "$cmd" = "variable" ] && dir="$S/vars"
    case "$sub" in
      list) for f in "$dir"/*; do [ -f "$f" ] && printf '%s\t2026-01-01\n' "$(basename "$f")"; done; exit 0 ;;
      get) [ -f "$dir/$name" ] && { cat "$dir/$name"; exit 0; } || exit 1 ;;
      delete) rm -f "$dir/$name"; exit 0 ;;
      set)
        if [ "$cmd" = "secret" ]; then
          n=$(( $(cat "$S/setcount" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$S/setcount"
          [ "${FAKE_GH_FAIL_SET_AT:-0}" = "$n" ] && { cat >/dev/null; echo "simulated upload failure" >&2; exit 1; }
          cat > "$dir/$name"; exit 0
        else
          [ "${FAKE_GH_FAIL_VAR:-0}" = "1" ] && { echo "simulated failure" >&2; exit 1; }
          while [ $# -gt 0 ]; do [ "$1" = "--body" ] && { printf %s "$2" > "$dir/$name"; exit 0; }; shift; done; exit 1
        fi ;;
    esac ;;
esac
exit 0
