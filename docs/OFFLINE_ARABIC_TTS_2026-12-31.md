# Offline Arabic TTS selection — 2026-12-31

## Change

The Android TTS adapter now selects a voice only when Android reports it as an embedded voice that does not require a network connection and does not advertise `KEY_FEATURE_NOT_INSTALLED`.

Selection order:
1. Probe the exact `ar-EG` locale and accept only an offline Egyptian voice.
2. If no installed offline `ar-EG` voice is available, probe generic `ar`.
3. For generic Arabic, prefer a language-only `ar` voice; otherwise select the highest-quality installed offline Arabic voice reported by the engine.
4. Never silently label another regional Arabic voice as Egyptian. Never accept an online-only or not-yet-installed voice as the local/offline voice.

The selector is isolated in `OfflineTtsVoiceSelector` so its matching and fallback rules can be tested without an Android TTS engine.

## Compatibility

Android documents `Voice`, `getVoices()`, `isNetworkConnectionRequired`, and `setVoice()` from API 21. Android documents `KEY_FEATURE_NOT_INSTALLED` as an indicator that additional voice data may be required. DRAK AI's minimum is API 27, so this selection path does not require raising minSdk.

## Automated coverage

Eight JVM tests cover exact Egyptian selection, network-only rejection, pending-download rejection, generic-locale preference, regional fallback, no cross-country Egyptian match, language mismatch, and invalid locale handling.

## Remaining acceptance work

- Run the GitHub build and API 27/29/34 emulator workflows on the resulting commit.
- Verify the installed TTS engine and actual offline playback on the physical OPPO A3s.
- Measure intelligibility, Egyptian pronunciation, startup delay, RAM, and battery on that phone.
- This change does **not** bundle a new Egyptian neural voice, ONNX runtime, or model weights. A custom ONNX voice remains a separate integration task requiring the exact model file, its input/output contract, and its required frontend/vocoder assets.
