#!/usr/bin/env bash
# Runs the Egyptian instrumented tests on the selected Android API x86_64 emulator.
# Installs the separate eSpeak companion APK first, so the companion IPC test can bind to it.
# A missing companion makes EspeakCompanionIpcTest fail; nothing here skips silently.
set -o pipefail
ADB="${ANDROID_HOME:?}/platform-tools/adb"
test -s companion/espeak-companion-debug.apk
"$ADB" install -r companion/espeak-companion-debug.apk
"$ADB" shell pm list packages | grep -q 'package:com.drak.ai.espeak'
"$ADB" shell rm -f /sdcard/Download/dahrooga-own01-male-companion.wav || true
"$ADB" shell rm -f /sdcard/Download/dahrooga-prod-* || true
./gradlew :app:connectedDebugAndroidTest --no-daemon \
  -Pandroid.testInstrumentationRunnerArguments.class=com.drak.ai.voice.egyptian.EgyptianOnnxModelSmokeTest,com.drak.ai.voice.egyptian.EgyptianTtsEngineInstrumentedTest,com.drak.ai.voice.egyptian.EspeakCompanionIpcTest,com.drak.ai.voice.egyptian.EgyptianRealAudioTest,com.drak.ai.voice.egyptian.ProductionSentencesCiTest \
  2>&1 | tee onnx-android-smoke.log
code=${PIPESTATUS[0]}

# On API 27 the test still synthesizes and validates the PCM/WAV in app-private storage,
# but MediaStore.Downloads is not available. Collect the shared listening artifact on API 29+.
mkdir -p wav-samples
wav_ok=0
WAV_NAME=dahrooga-own01-male-companion.wav
WAV_LOCAL="wav-samples/$WAV_NAME"
REMOTE_WAV="/sdcard/Download/$WAV_NAME"
RIFF_HEX=52494646
valid_wav() {
  test -s "$WAV_LOCAL" &&
  [ "$(od -An -t x1 -N4 "$WAV_LOCAL" | tr -d ' \\n')" = "$RIFF_HEX" ]
}
API_LEVEL=$("$ADB" shell getprop ro.build.version.sdk | tr -d '\\r')
echo "== Android API level: $API_LEVEL"
if [[ "$API_LEVEL" =~ ^[0-9]+$ ]] && [ "$API_LEVEL" -lt 29 ]; then
  echo "WAV_ARTIFACT=NOT_COLLECTED api_level=$API_LEVEL reason=MediaStore_Downloads_unavailable; in-app waveform assertions still run"
  wav_ok=1
else
  echo "== Pull temporary MediaStore WAV exported by instrumentation"
  if "$ADB" pull "$REMOTE_WAV" "$WAV_LOCAL" && valid_wav; then
    wav_ok=1
    echo "WAV_ARTIFACT=OK method=instrumentation-mediastore-downloads path=$WAV_LOCAL bytes=$(stat -c %s "$WAV_LOCAL")"
    "$ADB" shell rm -f "$REMOTE_WAV" || true
  else
    echo "::error::WAV_EXPORT_FAILED: no non-empty RIFF WAV was exported to $REMOTE_WAV"
    "$ADB" shell ls -l /sdcard/Download/ || true
    "$ADB" logcat -d -s DrakEgyptianTts:I AndroidRuntime:E || true
  fi
fi
ls -l wav-samples
# Production sentences (ProductionSentencesCiTest): pulled from MediaStore Downloads on API 29+ only.
if [[ "$API_LEVEL" =~ ^[0-9]+$ ]] && [ "$API_LEVEL" -ge 29 ]; then
  mkdir -p wav-samples/production
  "$ADB" shell ls /sdcard/Download/ | tr -d '\r' | grep '^dahrooga-prod-' > prod-files.txt || true
  while read -r f; do
    if "$ADB" pull "/sdcard/Download/$f" "wav-samples/production/$f"; then
      echo "PROD_ARTIFACT=OK file=$f bytes=$(stat -c %s "wav-samples/production/$f")"
    else
      echo "::error::PROD_EXPORT_MISSING file=$f"
    fi
    "$ADB" shell rm -f "/sdcard/Download/$f" || true
  done < prod-files.txt
  ls -l wav-samples/production || true
else
  echo "PROD_ARTIFACT=NOT_COLLECTED api_level=$API_LEVEL reason=MediaStore_Downloads_unavailable"
fi
"$ADB" logcat -d -s DrakEspeak:* AndroidRuntime:E > companion-logcat.txt 2>&1 || true
tail -120 companion-logcat.txt
if [ "$code" -ne 0 ]; then exit "$code"; fi
if [ "$wav_ok" -ne 1 ]; then exit 1; fi
exit 0
