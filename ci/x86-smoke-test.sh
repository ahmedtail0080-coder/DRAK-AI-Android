#!/usr/bin/env bash
# x86_64 emulator SMOKE test with a DEBUG APK (x86_64 native libs included).
# This is NOT the release upgrade test; the release ARM64 APK is tested on an arm64 emulator by
# ci/install-test.sh. Usage: x86-smoke-test.sh DEBUG_APK
# Prints X86_SMOKE_* lines. Install errors are printed verbatim and never guessed.
set -u
APK="$1"; PKG=com.drak.ai; rc=0
fail() { echo "X86_SMOKE_FAIL: $*"; rc=1; }
adb wait-for-device; adb shell getprop sys.boot_completed | grep -q 1 || sleep 20
echo "device: sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r') abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
adb uninstall $PKG >/dev/null 2>&1
out=$(adb install "$APK" 2>&1); echo "debug install: $out"
echo "$out" | grep -q Success || { fail "install: $out"; echo "X86_SMOKE_RESULT=FAIL"; exit 1; }
adb logcat -c
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 15
adb shell pidof $PKG >/dev/null 2>&1 || fail "process not alive after launch"
if adb logcat -d | grep -A3 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then
  adb logcat -d | grep -B1 -A12 "FATAL EXCEPTION" | head -30
  fail "crash after launch"
else
  echo "no crash for $PKG after launch"
fi
adb uninstall $PKG >/dev/null 2>&1
[ $rc -eq 0 ] && echo "X86_SMOKE_RESULT=PASS" || echo "X86_SMOKE_RESULT=FAIL"
exit $rc
