#!/usr/bin/env bash
# Install/upgrade test on a running emulator. Usage: install-test.sh BASELINE_APK NEW_APK
# 1) fresh-install the BASELINE (the APK that failed on the owner's phone), launch it, plant a data marker
# 2) upgrade to NEW with `adb install -r` (no uninstall), verify marker survived, versionCode rose, app launches without a crash
# 3) uninstall and fresh-install NEW, launch it
# Prints INSTALL_TEST_* result lines and the raw installer messages (INSTALL_FAILED_* reasons are never guessed).
set -u
OLD="$1"; NEW="$2"; PKG=com.drak.ai; rc=0
fail() { echo "INSTALL_TEST_FAIL: $*"; rc=1; }
adb wait-for-device; adb shell getprop sys.boot_completed | grep -q 1 || sleep 20
echo "device: sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r') abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
launch() { adb logcat -c; adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 12
  adb shell pidof $PKG >/dev/null 2>&1 || fail "process not alive after launch ($1)"
  if adb logcat -d | grep -A3 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then adb logcat -d | grep -B1 -A12 "FATAL EXCEPTION" | head -30; fail "crash after launch ($1)"; else echo "no crash for $PKG ($1)"; fi; }
adb uninstall $PKG >/dev/null 2>&1
out=$(adb install "$OLD" 2>&1); echo "baseline install: $out"
echo "$out" | grep -q Success || { fail "baseline install: $out"; echo "INSTALL_TEST_RESULT=FAIL"; exit 1; }
launch baseline
vc_old=$(adb shell dumpsys package $PKG | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1)
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device
UID_APP=$(adb shell stat -c %u /data/data/$PKG | tr -d '\r')
adb shell "mkdir -p /data/data/$PKG/files && echo keep-me > /data/data/$PKG/files/upgrade_marker.txt && chown $UID_APP:$UID_APP /data/data/$PKG/files/upgrade_marker.txt"
out=$(adb install -r "$NEW" 2>&1); echo "upgrade install: $out"
echo "$out" | grep -q Success && echo "INSTALL_TEST_UPGRADE=OK" || fail "upgrade install: $out"
vc_new=$(adb shell dumpsys package $PKG | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1)
echo "versionCode $vc_old -> $vc_new"; [ "${vc_new:-0}" -gt "${vc_old:-0}" ] || fail "versionCode did not increase"
adb shell cat /data/data/$PKG/files/upgrade_marker.txt 2>/dev/null | grep -q keep-me && echo "INSTALL_TEST_DATA_KEPT=OK" || fail "user data lost during upgrade"
launch upgraded
adb shell dumpsys package $PKG | grep -iE "versionName|signatures|signing|minSdk|primaryCpuAbi" | head -6
adb uninstall $PKG >/dev/null 2>&1
out=$(adb install "$NEW" 2>&1); echo "fresh install: $out"
echo "$out" | grep -q Success && echo "INSTALL_TEST_FRESH=OK" || fail "fresh install: $out"
launch fresh
[ $rc -eq 0 ] && echo "INSTALL_TEST_RESULT=PASS" || echo "INSTALL_TEST_RESULT=FAIL"
exit $rc
