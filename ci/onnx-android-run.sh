#!/usr/bin/env bash
# Runs the Egyptian instrumented tests on the selected Android API x86_64 emulator.
# Installs the separate eSpeak companion APK first, so the companion IPC test can bind to it.
# A missing companion makes EspeakCompanionIpcTest fail; nothing here skips silently.
set -o pipefail
ADB="${ANDROID_HOME:?}/platform-tools/adb"
test -s companion/espeak-companion-debug.apk
"$ADB" install -r companion/espeak-companion-debug.apk
"$ADB" shell pm list packages | grep -q 'package:com.drak.ai.espeak'
./gradlew :app:connectedDebugAndroidTest --no-daemon \
  -Pandroid.testInstrumentationRunnerArguments.class=com.drak.ai.voice.egyptian.EgyptianOnnxModelSmokeTest,com.drak.ai.voice.egyptian.EgyptianTtsEngineInstrumentedTest,com.drak.ai.voice.egyptian.EspeakCompanionIpcTest,com.drak.ai.voice.egyptian.EgyptianRealAudioTest \
  2>&1 | tee onnx-android-smoke.log
code=${PIPESTATUS[0]}
# Pull the WAV samples the real-audio test wrote to Downloads (for listening). The test runs before
# connectedDebugAndroidTest uninstalls the app, so the file stays on the emulator's shared storage.
# A missing WAV is reported, not fatal: the test itself is the gate.
mkdir -p wav-samples
"$ADB" pull /sdcard/Download/dahrooga-own01-male-companion.wav wav-samples/ || echo "WAV_MISSING: dahrooga-own01-male-companion.wav not on device"
ls -l wav-samples
"$ADB" logcat -d -s DrakEspeak:* AndroidRuntime:E > companion-logcat.txt 2>&1 || true
tail -120 companion-logcat.txt
exit "$code"
