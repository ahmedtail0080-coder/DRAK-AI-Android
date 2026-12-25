#!/usr/bin/env bash
# Runs instrumented tests, then always collects the DRAK_PERF lines; exits with the test result.
set -u
./gradlew :app:connectedDebugAndroidTest --no-daemon
code=$?
mkdir -p app/build/perf
adb logcat -d -s DRAK_PERF DRAK_TEST DRAK_UI > app/build/perf/perf.txt 2>&1 || true
adb shell getprop ro.build.version.release > app/build/perf/android_version.txt 2>&1 || true
cat app/build/perf/perf.txt
python3 ci/test-counts.py "instrumented-$(cat app/build/perf/android_version.txt | tr -d '\r\n')" app/build/outputs/androidTest-results || true
exit $code
