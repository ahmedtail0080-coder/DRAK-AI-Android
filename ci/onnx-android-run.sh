#!/usr/bin/env bash
# Runs the Egyptian instrumented tests on the API 27 x86_64 emulator.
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
# Copy the WAV samples the real-audio test wrote (for listening) out of the debug app's private files dir.
# On Android 8.1 the shell user cannot read /sdcard/Android/data/<pkg>/, so run-as is used (debug build only).
# A missing WAV is reported, not fatal: the test itself is the gate.
mkdir -p wav-samples
echo "RUN_AS_ID: $("$ADB" shell run-as com.drak.ai id 2>&1 | tr -d '\r')"
echo "RUN_AS_FILES: $("$ADB" shell run-as com.drak.ai ls -la files 2>&1 | tr -d '\r' | tail -20)"
if "$ADB" shell run-as com.drak.ai cat files/dahrooga-own01-male-companion.wav > wav-samples/dahrooga-own01-male-companion.wav \
   && [ -s wav-samples/dahrooga-own01-male-companion.wav ] && [ "$(head -c4 wav-samples/dahrooga-own01-male-companion.wav)" = "RIFF" ]; then
  ls -l wav-samples
else
  rm -f wav-samples/dahrooga-own01-male-companion.wav
  echo "WAV_MISSING: could not copy dahrooga-own01-male-companion.wav with run-as"
fi
"$ADB" logcat -d -s DrakEspeak:* AndroidRuntime:E > companion-logcat.txt 2>&1 || true
tail -120 companion-logcat.txt
exit "$code"
