# Egyptian offline TTS — engineering handoff

**Status date:** 2026-12-30  
**App branch baseline:** `drak-ai-continue` at `e2bb74f5fc568d912523e752ca018b0388a0a3a0`  
**Work branch:** `claude/egyptian-tts-step-1-architecture-2026-12-30`  
**Target device:** OPPO A3s CPH1803, Android 8.1 / API 27, Snapdragon 450, 2 GB RAM.  
**Owner requirement:** Dahrooga must speak natural Egyptian Arabic (Cairene/Egyptian colloquial), and the final local voice must work offline from inside DRAK. Do not silently substitute MSA, Jordanian, Saudi or the device's generic Arabic voice and call it Egyptian.

## 1. What is in the app today

Inspected on the baseline branch:

- `app/src/main/java/com/drak/ai/voice/ReplySpeaker.kt`
  - `ReplySpeaker` currently wraps Android platform `TextToSpeech`.
  - Startup probes `Locale("ar", "EG")`; a country-level locale match is labelled Egyptian, otherwise it falls back to generic `ar`. A locale match is not a guarantee of a neural Cairene voice, so keep this as a legacy fallback only and report the actual voice accurately.
  - There is an optional OpenAI TTS route (`gpt-4o-mini-tts`, `nova`) gated by the owner's existing setting/key. It is not offline and may incur API cost.
  - `speakLocalOnly()` still means platform TTS, not an embedded DRAK model.
- `app/src/main/java/com/drak/ai/voice/AndroidSpeech.kt` is speech recognition (STT), not TTS. It depends on the phone's recognition service.
- `app/src/main/java/com/drak/ai/voice/VoiceChannel.kt` contains an OpenAI-backed meeting participant TTS/STT channel; this is also cloud-based.
- `app/src/main/java/com/drak/ai/core/DrakApp.kt` wires the singleton speaker as `ReplySpeaker(app, core, { keys.openAiKey }, { db.getSetting("voice.cloud") == "1" })`.
- `app/build.gradle.kts` currently has `minSdk = 27`. Do not raise it.
- SD-card access already uses Storage Access Framework in `storage/SdMemoryService.kt` and `storage/SafBlobStore.kt`. The chosen tree URI is persisted under `sd.tree`; reuse a user-selected SAF folder for model storage rather than requesting broad storage permissions.

## 2. Egyptian model candidate and verified source facts

Candidate: [oddadmix/tiny-voca-neural-egyptian-code-switching](https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching)

Facts stated by the model card:

- 5,731,159 parameters; PyTorch checkpoint is about 23 MB.
- Two synthetic voices: `arzcs_male` and `arzcs_female`.
- Input is Egyptian Arabic script plus English-in-Latin-script code switching.
- The Egyptian frontend is `arz_frontend`: normalization, Egyptian lexicon, homographs, gendered address handling and G2P; it drives a fork of eSpeak NG with a Cairene `arz` voice. English segments use `dizione`.
- Weights and Python code are Apache-2.0. The included eSpeak NG `arz` fork is GPL-3.0. Audit all bundled assets/licenses before distributing them inside the APK.
- The voices are synthetic; disclose this where appropriate.
- Known quality limitations include some English article/code-switch edge cases, occasional long pauses and some unresolved ambiguous undiacritized words.

Official model card: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching

## 3. Critical ONNX distinction — do not skip this

There is a merged Hugging Face change that adds:

- Exporter commit: `a564d6b761d347053c801a5ceb3437d10785b549`
- ONNX file commit: `80ec5c9a0297ea6c03c41e5eb78ef979c4b20b37`
- Artifact: `tiny-voca-neural-egyptian-fp32.onnx`, 27.3 MB.

The exporter change explicitly describes the exported graph as `NeuralVocoder` + ConvNeXt/Vocos waveform generator. It does **not** establish that the complete text-to-speech pipeline is exported. The source model's normal inference path still includes the acoustic/text model and the Arabic/English frontend. Therefore:

**Do not wire this one ONNX file as if it accepts raw Arabic text or represents the complete TTS model.** Inspect its actual input/output tensor contract and source inference code. The next engineering task is to export/port the remaining acoustic model and frontend, or build a validated split pipeline whose outputs are tensor-compatible with this vocoder.

The merged PR discussion reports ARM64 benchmarks for the vocoder test: FP32 ONNX 27.3 MB, 88.8 ms at one thread and 41.1 ms at four threads for its stated test input, with exact tested duration parity and 99.8 dB waveform SNR. These are not measurements on the OPPO A3s and must not be presented as device results.

References:
- Exporter discussion: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/discussions/1
- Exporter commit: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/commit/a564d6b761d347053c801a5ceb3437d10785b549
- ONNX artifact commit: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/commit/80ec5c9a0297ea6c03c41e5eb78ef979c4b20b37

## 4. Required architecture for DRAK

Keep the app runtime Kotlin/Android. No Python interpreter or PyTorch runtime in the shipped APK.

1. **Text frontend**
   - Implement or port the model's exact Egyptian normalizer/G2P and English code-switching behavior.
   - Match the model's 84-symbol inventory and token IDs exactly; never invent a new phoneme ordering.
   - Preserve Arabic diacritization, stress, gemination, Egyptian numbers and the `الـ` article behavior.
   - Build/port the required Cairene `arz` eSpeak fork for Android ARM64 if that remains the selected GPL-compliant route. Resolve GPL source/license obligations before distributing the binary. Stock eSpeak voice data is not a substitute.
2. **Acoustic prediction**
   - Inspect checkpoint/config and source `tiny_voca_neural` / `tiny_voca` inference path.
   - Export the text/acoustic prediction path to ONNX (or another documented Android-compatible representation) and validate every tensor boundary against Python reference outputs.
3. **Waveform synthesis**
   - Integrate the matching ONNX vocoder with ONNX Runtime Android only after its real input/output tensor contract has been confirmed.
   - Prefer FP32 as a baseline; the published dynamic INT8 result was smaller but slower on the reported ARM64 test. Re-evaluate on the target device.
4. **Storage and lifecycle**
   - Store downloaded model assets in the app-private area or a user-selected SAF folder on SD; do not assume removable SD can be used as a normal filesystem path.
   - Use immutable revision URLs, SHA-256 verification, temporary files + atomic finalization, free-space checks, download progress, retry/resume and clear model-removal controls.
   - Avoid loading the model during app startup. Lazy-load on first speech, use one inference thread initially, release native/ORT resources on shutdown, and handle missing/unavailable SD storage without crashing.
5. **Speaker integration**
   - Keep `ReplySpeaker`'s public lifecycle/status contract and orb speaking callbacks intact, but add an explicit embedded Egyptian engine implementation behind the existing seam.
   - Arabic replies must not silently fall back to non-Egyptian output. When the Egyptian engine is unavailable, show text and a truthful status.
   - Keep cloud TTS optional and user-controlled; local/offline Egyptian is the default target.
   - Make `VoiceChannel` meeting participant audio a separate follow-up; do not accidentally route its OpenAI network implementation through the offline chat TTS.

## 5. Acceptance criteria before calling it complete

- [ ] Full end-to-end inference takes raw Egyptian Arabic text, not only mel tensors.
- [ ] At least 30 manually authored Egyptian test sentences covering colloquial forms, hamza/alef variants, ta marbuta, numbers, punctuation, names, English code-switching and ambiguous words.
- [ ] Compare phoneme IDs and acoustic/vocoder tensors between Python reference and Android implementation.
- [ ] Android instrumentation test verifies audio output and stop/cancel behavior on API 27.
- [ ] Device measurement on OPPO A3s: cold/warm model load, peak memory, CPU use, real-time factor, audio quality and thermal behavior.
- [ ] Airplane-mode test after model installation proves that synthesis makes no network request.
- [ ] Verify model/source checksums, licensing notices, storage fallback, corrupt download recovery and removable-SD removal/reinsert behavior.
- [ ] Release APK is signed with the owner's persistent release key and an install/upgrade check passes. Do not label a build "ready" based on unit tests alone.

## 6. Current milestone status

- **Step 1:** Architecture and source/license handoff documented in commit `81b6939640c4dad608666ebb20eedf5c5f3b47c3`.
- **Step 2:** Added the 30-sentence Egyptian regression corpus in `docs/voice/EGYPTIAN_TTS_TEST_CORPUS.md` (commit `9b87ffd14f232d75ede73e3406fea0a6903079fe`). It covers colloquial forms, negation, numbers, the `مية` homograph, Arabic-English code switching, names, commands and long mixed sentences.
- **Step 3:** Compared export strategies in `docs/voice/EGYPTIAN_TTS_EXPORT_PATHS.md` (initial commit `1877163adcb2734695fe2dd665ccf75b6843e507`, compatibility correction commit `9dbf080c315978cf4f67fdfb32e7a300f8a49ada`). The full source-filter ONNX wrapper in upstream Tiny-Voca is for its own English model and cannot load the Egyptian weights unchanged.
- **Step 4:** Added `docs/voice/EGYPTIAN_TTS_EXPORT_COMPATIBILITY_AUDIT.md` (commit `7b8c6703202d078bd783353fbc146ceb14d2a7f6`). Static code inspection pinned upstream Tiny-Voca at `e9965de36e9e869b2b25746736dfbfbc4cf47a79` and confirmed the direct compatibility blockers: 76 vs 84 symbols, English vs Egyptian frontend fingerprint, F2/M2 vs arzcs voices, and strict checkpoint validation. The next step must adapt the exporter to the Egyptian model's own source fork.
- **Not done yet:** no TTS runtime code changed, no ONNX model added to the Android app, no Egyptian checkpoint downloaded or loaded, no ONNX model generated, no APK built for this feature, no corpus audio generated/scored, and no OPPO device test performed.

## 7. Claude continuation instruction

Continue from this branch and this document. Do not restart the app project and do not alter unrelated features. First obtain the immutable Egyptian source-filter model revision and inspect its bundled `code/tiny_voca/` fork, checkpoint/config, symbol inventory and frontend. Adapt the full-graph source-filter ONNX exporter to those exact Egyptian model classes rather than using the English loader. Then validate against the Egyptian PyTorch reference and 30-sentence corpus. Commit each smallest independently testable stage to this branch, run focused tests/build checks, and update this handoff with exact commit IDs/results. Only after the entire end-to-end pipeline works should it be merged into `drak-ai-continue`. Never claim Egyptian offline speech is complete until the acceptance criteria above are satisfied.
