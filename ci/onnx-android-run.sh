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

# The instrumented test writes only its synthetic reference WAV to the app-specific
# external Music directory. This directory is app-scoped (no broad storage permission).
# The adb shell user can collect it directly on API 27, 29 and 34 without run-as.
mkdir -p wav-samples
wav_ok=0
APP_ID=com.drak.ai
WAV_NAME=dahrooga-own01-male-companion.wav
WAV_LOCAL="wav-samples/$WAV_NAME"
EXTERNAL_STORAGE=$("$ADB" shell 'echo -n "$EXTERNAL_STORAGE"' | tr -d '\r')
if [ -z "$EXTERNAL_STORAGE" ]; then EXTERNAL_STORAGE=/sdcard; fi
WAV_REMOTE="$EXTERNAL_STORAGE/Android/data/$APP_ID/files/Music/$WAV_NAME"
echo "== Collect app-specific test WAV: $WAV_REMOTE"
if "$ADB" shell ls -l "$WAV_REMOTE" &&
   "$ADB" pull "$WAV_REMOTE" "$WAV_LOCAL" &&
   test -s "$WAV_LOCAL" &&
   [ "$(od -An -t x1 -N4 "$WAV_LOCAL" | tr -d ' \n')" = "52494646" ]; then
  wav_ok=1
  echo "WAV_ARTIFACT=OK path=$WAV_LOCAL bytes=$(stat -c %s "$WAV_LOCAL")"
else
  echo "::error::WAV_ARTIFACT_MISSING_OR_INVALID: app-specific test WAV could not be collected"
  rm -f "$WAV_LOCAL"
fi
ls -l wav-samples
"$ADB" logcat -d -s DrakEspeak:* AndroidRuntime:E > companion-logcat.txt 2>&1 || true
tail -120 companion-logcat.txt
if [ "$code" -ne 0 ]; then exit "$code"; fi
if [ "$wav_ok" -ne 1 ]; then exit 1; fi
exit 0
