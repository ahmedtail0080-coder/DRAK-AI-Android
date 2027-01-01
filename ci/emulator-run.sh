#!/usr/bin/env bash
# Runs instrumented tests, then always collects the DRAK_PERF lines; exits with the test result.
set -u
# The Egyptian playback test needs the verified model in androidTest assets, which only the
# dedicated ONNX job adds (drakai-build.yml). It runs there strictly (fails, never skips).
./gradlew :app:connectedDebugAndroidTest --no-daemon -Pandroid.testInstrumentationRunnerArguments.notClass=com.drak.ai.voice.egyptian.EgyptianTtsEngineInstrumentedTest,com.drak.ai.voice.egyptian.EspeakCompanionIpcTest,com.drak.ai.voice.egyptian.EgyptianRealAudioTest
code=$?
mkdir -p app/build/perf
adb logcat -d -s DRAK_PERF DRAK_TEST DRAK_UI > app/build/perf/perf.txt 2>&1 || true
adb shell getprop ro.build.version.release > app/build/perf/android_version.txt 2>&1 || true
cat app/build/perf/perf.txt
python3 ci/test-counts.py "instrumented-$(cat app/build/perf/android_version.txt | tr -d '\r\n')" app/build/outputs/androidTest-results || true
exit $code
