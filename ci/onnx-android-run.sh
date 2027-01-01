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

# The test writes the WAV to app-private filesDir. Export it directly through run-as
# over adb's binary exec-out channel: no shared Downloads directory, storage permission,
# shell redirection on emulated storage, or app-visible public file is required.
mkdir -p wav-samples
wav_ok=0
APP_ID=com.drak.ai
WAV_NAME=dahrooga-own01-male-companion.wav
WAV_LOCAL="wav-samples/$WAV_NAME"
APP_DATA=$("$ADB" shell run-as "$APP_ID" pwd 2>/dev/null | tr -d '\r')
if [ -n "$APP_DATA" ] &&
   "$ADB" exec-out run-as "$APP_ID" cat "$APP_DATA/files/$WAV_NAME" > "$WAV_LOCAL" &&
   test -s "$WAV_LOCAL" &&
   [ "$(od -An -t x1 -N4 "$WAV_LOCAL" | tr -d ' \n')" = "52494646" ]; then
  wav_ok=1
  echo "WAV_ARTIFACT=OK path=$WAV_LOCAL bytes=$(stat -c %s "$WAV_LOCAL")"
else
  rm -f "$WAV_LOCAL"
  echo "::error::WAV_ARTIFACT_MISSING_OR_INVALID: could not export a non-empty RIFF sample from app-private storage"
fi
ls -l wav-samples
"$ADB" logcat -d -s DrakEspeak:* AndroidRuntime:E > companion-logcat.txt 2>&1 || true
tail -120 companion-logcat.txt
if [ "$code" -ne 0 ]; then exit "$code"; fi
if [ "$wav_ok" -ne 1 ]; then exit 1; fi
exit 0
