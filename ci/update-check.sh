#!/usr/bin/env bash
# Runs on an emulator. Args: apk_signed_A1 apk_signed_A2 apk_signed_B. Shows that an update with the SAME certificate keeps app data and
# an update with a DIFFERENT certificate is refused by Android (the exact problem the persistent key fixes).
set -uo pipefail
A1="$1"; A2="$2"; B="$3"; PKG=com.drak.ai
adb install -r "$A1" || { echo "UPDATE_CHECK=FAIL install A1"; exit 1; }
adb shell "run-as $PKG sh -c 'mkdir -p files; echo kept-data > files/marker.txt'" || { echo "UPDATE_CHECK=FAIL write marker"; exit 1; }
adb install -r "$A2" || { echo "UPDATE_CHECK=FAIL same-cert update refused"; exit 1; }
[ "$(adb shell "run-as $PKG cat files/marker.txt" | tr -d '\r')" = "kept-data" ] || { echo "UPDATE_CHECK=FAIL data lost after same-cert update"; exit 1; }
echo "UPDATE_CHECK same-cert update: data kept = OK"
OUT="$(adb install -r "$B" 2>&1)"; echo "$OUT"
echo "$OUT" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE" || { echo "UPDATE_CHECK=FAIL different cert was not refused"; exit 1; }
[ "$(adb shell "run-as $PKG cat files/marker.txt" | tr -d '\r')" = "kept-data" ] || { echo "UPDATE_CHECK=FAIL data changed"; exit 1; }
echo "UPDATE_CHECK different-cert update refused, data untouched = OK"
echo "UPDATE_CHECK=PASS"
