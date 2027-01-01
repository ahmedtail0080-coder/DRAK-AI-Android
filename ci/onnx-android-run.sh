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

# The instrumented test writes the synthetic WAV to the target app's private filesDir.
# Prefer a binary exec-out stream. If a runner's exec-out/run-as combination fails,
# use a shell-owned /data/local/tmp destination while run-as reads the private source.
# No shared-storage permission or app-visible public file is needed.
mkdir -p wav-samples
wav_ok=0
APP_ID=com.drak.ai
WAV_NAME=dahrooga-own01-male-companion.wav
WAV_LOCAL="wav-samples/$WAV_NAME"
RIFF_HEX=52494646
valid_wav() {
  test -s "$WAV_LOCAL" &&
  [ "$(od -An -t x1 -N4 "$WAV_LOCAL" | tr -d ' \n')" = "$RIFF_HEX" ]
}

echo "== Inspect app-private test output"
"$ADB" shell pm path "$APP_ID" || true
if "$ADB" shell run-as "$APP_ID" ls -l "files/$WAV_NAME"; then
  if "$ADB" exec-out run-as "$APP_ID" cat "files/$WAV_NAME" > "$WAV_LOCAL" && valid_wav; then
    wav_ok=1
    echo "WAV_ARTIFACT=OK method=exec-out-run-as path=$WAV_LOCAL bytes=$(stat -c %s "$WAV_LOCAL")"
  else
    echo "WAV_EXEC_OUT_FAILED; trying shell redirection to /data/local/tmp"
    rm -f "$WAV_LOCAL"
    REMOTE_WAV="/data/local/tmp/$WAV_NAME"
    if "$ADB" shell "run-as $APP_ID cat 'files/$WAV_NAME' > '$REMOTE_WAV'" &&
       "$ADB" pull "$REMOTE_WAV" "$WAV_LOCAL" &&
       valid_wav; then
      wav_ok=1
      echo "WAV_ARTIFACT=OK method=local-tmp-fallback path=$WAV_LOCAL bytes=$(stat -c %s "$WAV_LOCAL")"
      "$ADB" shell rm -f "$REMOTE_WAV" || true
    else
      echo "::error::WAV_EXPORT_FAILED: run-as could not stream a valid RIFF file via exec-out or local-tmp fallback"
      rm -f "$WAV_LOCAL"
    fi
  fi
else
  echo "::error::WAV_SOURCE_MISSING: test did not leave the WAV in app-private files/"
  "$ADB" shell run-as "$APP_ID" pwd || true
  "$ADB" shell run-as "$APP_ID" ls -la files/ || true
  "$ADB" logcat -d -s DrakEgyptianTts:I AndroidRuntime:E || true
fi
ls -l wav-samples
"$ADB" logcat -d -s DrakEspeak:* AndroidRuntime:E > companion-logcat.txt 2>&1 || true
tail -120 companion-logcat.txt
if [ "$code" -ne 0 ]; then exit "$code"; fi
if [ "$wav_ok" -ne 1 ]; then exit 1; fi
exit 0
