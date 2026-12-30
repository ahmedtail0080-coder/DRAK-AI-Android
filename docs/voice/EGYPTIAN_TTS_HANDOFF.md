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

## 3. ONNX model availability and actual graph boundary

A mobile-oriented ONNX export is already published in the Egyptian model repository. The earlier notes incorrectly described it as a standalone neural vocoder. Source inspection of the merged `code/export_neural_onnx.py` shows that its `ExportableNeural.forward(tokens, stress, voice, speed)` includes the full trained acoustic path plus the neural waveform generator:

1. token/stress/voice embeddings and text encoder;
2. duration prediction and frame expansion;
3. prosody prediction;
4. acoustic stack;
5. mel head, ConvNeXt generator and inverse-STFT waveform synthesis.

Published artifact:
- `tiny-voca-neural-egyptian-fp32.onnx`, 27.3 MB;
- opset 17;
- standard real ONNX operations, no custom ONNX ops claimed by the exporter;
- inputs `tokens: int64[1,N]`, `stress: int64[1,N]`, `voice: int64[1]`, `speed: float32[1]`;
- outputs `audio: float32[1,samples]`, `durations: int64[1,N]`;
- dynamic axes for token count, output samples and durations.

The ONNX graph is **phoneme-sequence-to-waveform**, not raw-text-to-waveform. It contains the acoustic model and neural generator, but it does not contain the Egyptian/English text frontend that creates the 84-symbol token IDs and stress vector. DRAK does not need to re-export the acoustic model before starting Android integration; it must pin, checksum and verify the existing graph, then implement the missing frontend.

Source revision inspected: `608ae27657690b44f18559a44f68b743e7c5604e`. Exporter file was introduced in commit `715ae05`. The Hugging Face model-card sentence saying "no ONNX export is included" is stale/inconsistent with the current repository file list and merged exporter; use the actual committed artifact and source code as the technical reference.

The exporter discussion reports ARM64 performance and waveform parity for its benchmark input. Those measurements are not OPPO A3s measurements and must not be presented as target-device results.

References:
- Model card/file listing: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching
- Exporter source: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/export_neural_onnx.py
- Exporter discussion: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/discussions/1

## 4. Required architecture for DRAK

Keep the app runtime Kotlin/Android. No Python interpreter or PyTorch runtime in the shipped APK.

1. **Text frontend**
   - Implement or port the model's exact Egyptian normalizer/G2P and English code-switching behavior.
   - Match the model's 84-symbol inventory and token IDs exactly; never invent a new phoneme ordering.
   - Preserve Arabic diacritization, stress, gemination, Egyptian numbers and the `الـ` article behavior.
   - Build/port the required Cairene `arz` eSpeak fork for Android ARM64 if that remains the selected GPL-compliant route. Resolve GPL source/license obligations before distributing the binary. Stock eSpeak voice data is not a substitute.
2. **Existing acoustic ONNX graph**
   - Pin the Egyptian model revision and verify the published `tiny-voca-neural-egyptian-fp32.onnx` artifact SHA-256 before use.
   - Add a host-side contract/parity check against the exact checkpoint using tokens, stress and both voice IDs.
3. **Android ONNX runtime**
   - Integrate the full phoneme-to-waveform graph through ONNX Runtime Android after confirming the actual downloaded graph's input/output metadata and opset.
   - Start with CPU execution and one thread; profile FP32 and only then evaluate quantization/NNAPI on OPPO A3s. Published ARM64 numbers are not this phone's performance.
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
- **Step 4:** Added `docs/voice/EGYPTIAN_TTS_EXPORT_COMPATIBILITY_AUDIT.md` (commit `7b8c6703202d078bd783353fbc146ceb14d2a7f6`). This correctly shows that the unmodified English/source-filter exporter is not a drop-in loader for an Egyptian checkpoint; however, it is not the preferred route because the Egyptian neural repository already includes its own compatible full acoustic ONNX exporter and artifact.
- **Step 5:** Added `docs/voice/EGYPTIAN_TTS_FRONTEND_AUDIT.md` (commit `07419d41051c66653f8eaeb8d6862273bd6a5510`). Static inspection confirmed the official ONNX graph includes the text/acoustic predictor and neural generator, while the Egyptian/English frontend remains outside the graph. It documents the exact 84-symbol token boundary, `arz_frontend`, eSpeak-NG `arz`, Dizione, JNI/Kotlin split and parity tests.
- **Not done yet:** no TTS runtime code changed; no ONNX model or frontend assets added to the Android app; no Egyptian checkpoint loaded in the DRAK build environment; no end-to-end Android audio generated/scored; no APK built for this feature; no OPPO device test performed.

## 6A. Implementation follow-up — 2026-12-30

The Kotlin frontend primitive layer received three follow-up commits after the first CI run:

- `57022e34705e9731746044141ec120ae9be67089`: `runs()` now normalizes its input before token classification, and adjacent run text uses Kotlin interpolation instead of the accidentally escaped literal string.
- `73c9a0efdfb0fb40be899d886f6bbcd349b838b7`: corrected two inconsistent test expectations. Arabic article assimilation is attached as `والكتاب`; assembled token streams include both `<bos>` and `<eos>`.
- `dbe1c8c7d64bcee5556c99170e62ab326c71fe19`: preserve the tatweel marker in the Arabic definite-article form `الـ` while continuing to strip ordinary tatweel; corrected an interpolated validation message.
- `f3587b1fb53e28092373604d896b94976d7c6a82`: also preserve the marker after the `لل` article form.
- `b4f7f3093a7dea3f9f6bf96b025b18ade91f8cc9`: add a regression test for `للـ كتاب` producing `للكتاب`.

**Verification caveat:** the last recorded Actions run is still the pre-fix run `52782235255` on commit `b1ccb8abca5b97eea900e6dc8e438dcb9853bfa3`, where 504/510 unit tests passed and six frontend tests failed. No Actions workflow run or commit status was returned for the follow-up commits through the connected GitHub interface as of this update. Therefore, the fixes are pushed but **not yet CI-verified**. Do not mark this frontend step complete until the latest branch head is tested. Re-run the full unit suite (including the six affected cases), lint, release-variant compilation, dependency audit, and the API 27/29/34 emulator checks against the current head.

The six original failures were:  English hyphen/internal-dot normalization; number attachment to English/Arabic runs; protected numeric separators and English decimal expansion; unknown-IPA reporting; and Arabic article attachment. The source changes address the observed defects and align the two stale expectations; a separate regression case now covers the `للـ` form. Only a fresh run can confirm the combined result.

## 6B. Longest-match IPA parsing — 2026-12-30

### Prior CI result confirmed

For head `81f0cc9110972eb54bce0421da20d244c0d95837`, GitHub Actions completed all gates successfully:

- Workflow `52800514660`: build job succeeded. **511/511** unit tests passed (0 failed, 0 skipped), lint passed, DRAK LLM fixture tests passed, Release variant compilation passed, and the OSV dependency audit passed.
- Workflow `52800514666`: emulator tests passed on API 27, 29 and 34.
- The same build run's APK job, published-artifact verification and API 27 install/upgrade job all succeeded. The generated artifact `drakai-release-apk` is artifact ID `18263051096` (8,868,676 bytes); side-by-side test APKs are artifact ID `18263015512`.
- Important signing scope: the workflow signed these deliverables using the configured persistent **test** key and verified against its reference test-certificate digest. The workflow-dispatch GitHub Release publishing step was skipped. This does not prove a separate production release key was used, and no physical OPPO A3s test was performed.

### Implementation commits for the next frontend primitive

- `aa89c2de1027936f331bf1484e7f01c3b3b36924`: replace the character-by-character IPA scan with longest-match parsing over the checkpoint's exact phone symbols. This keeps multi-code-point checkpoint phones intact and attaches primary/secondary stress to the next vowel token.
- `cdbf88503623e6353918031e64549d7154daa23e`: expose the pinned consonant (IDs 12–43) and vowel/diphthong (IDs 44–83) ranges in the symbol inventory for explicit parser behavior.
- `509a6c76cb95ace5fd1d5f48d94b93b1b8138d64`: add regression tests for every multi-code-point inventory phone, affricate gemination, stress across consonants and combining diacritics.
- `0e2693e78f311c3202e8a6dabe948a0c84217a78`: make consonant gemination duplication null-safe.
- `40182af212bfc08ff51818d5db4f89e34dedc474`: correct the combining-mark fixture to use a real Unicode combining character.

The parser matches the longest exact inventory entry first (including diphthongs, affricates, r-coloured vowels and syllabic consonants). A separate `ː` duplicates a recognized consonant; long-vowel symbols such as `aː` are matched as one checkpoint token. Stress markers remain pending across consonants and attach to the next recognized vowel/diphthong. Unrecognized bases with combining marks stay together for explicit `<unk>` reporting.

**Verification status:** these new commits are pushed but not yet CI-verified at the time of this handoff update. This is still a frontend primitive, not Python-reference parity: generate gold IPA/token/stress fixtures from the pinned Python implementation and compare exact vectors before claiming parity or connecting ONNX Runtime. Re-run unit tests, lint, Release compile, OSV audit and API 27/29/34 emulator tests against the latest branch head.

## 6C. Pinned ONNX asset verification utility — 2026-12-30

Added developer-side tooling under tools/egyptian_tts/:

- verify_model_asset.py downloads only the immutable upstream revision recorded above.
- It streams bounded chunks, applies a 40 MiB ceiling, computes SHA-256, rejects empty/oversized/non-HTTPS responses, and uses a temporary sibling file plus atomic replacement only after the digest matches.
- A failed or interrupted download does not replace an existing destination and removes the partial file.
- --verify-existing checks a file that is already present without downloading again.
- Optional --inspect-onnx uses Python ONNX Runtime to inspect the model's expected input/output names, tensor types and ranks. It opens the graph but deliberately does not run inference or generate audio.
- Default output is under build/egyptian-tts/, which is already Git-ignored; weights are not committed and are not added to the APK.

Commands:

    python3 tools/egyptian_tts/verify_model_asset.py
    python3 tools/egyptian_tts/verify_model_asset.py --verify-existing build/egyptian-tts/tiny-voca-neural-egyptian-fp32.onnx

The script's expected digest is the publisher-reported value from the pinned asset manifest. No local model download/checksum or ONNX graph inspection is claimed in this change. The helper is intended to make that verification reproducible in a network-enabled build environment.

**Local deterministic verification:** 9/9 standard-library unit tests passed. Tests cover immutable revision pinning, successful streamed download, atomic replacement, checksum mismatch, size ceilings, HTTP failure, empty content, verification of an existing artifact and HTTPS-only URLs. No external network or downloaded model is used by these tests.

**Boundary unchanged:** this utility is not an Android speech engine. The 84-symbol Kotlin frontend still lacks exact Python-reference parity, Arabic Cairene eSpeak JNI, and English Dizione integration. Do not add ONNX Runtime to the Android app or claim Egyptian offline speech until those are completed and parity-tested. The next implementation milestone remains the exact reference frontend and golden token/stress fixtures.

## 6D. CI-hosted download and ONNX graph inspection — 2026-12-30

The developer machine used for this session has no DNS/network route to Hugging Face, so a local download could not be performed here. To avoid asking the owner to download a model manually, GitHub Actions has a separate job named "Download and verify pinned Egyptian ONNX asset":

1. It installs the pinned Python ONNX Runtime inspection dependency.
2. It downloads the model from the immutable upstream revision and verifies the SHA-256 digest before finalizing the file.
3. It opens the graph with ONNX Runtime CPU and validates the four expected input names/types/ranks and two output names/types/ranks against the exporter contract.
4. It uploads the model plus ASSET_INFO.txt and ASSET_VERIFY.json as a temporary artifact named `egyptian-tts-onnx-verified` with a 7-day retention.
5. The model is not committed to Git and is not bundled into the Android APK.

The job is deliberately independent from Android build/emulator jobs. A source, checksum, ONNX parse or graph-contract problem is visible as a separate failed job rather than altering the base app's build behavior.

**Owner handoff:** only treat the asset as downloaded and verified after this job succeeds and the artifact is present. Then download the workflow artifact from the matching run if local access is needed. A successful download/checksum/graph inspection still does not establish working TTS; exact text frontend parity, Android ONNX inference integration and API 27/OPPO A3s audio validation remain separate requirements.

## 6E. Owner-supplied ONNX asset received and locally fingerprinted — 2026-12-30

The owner uploaded `tiny-voca-neural-egyptian-fp32.onnx` from the pinned Hugging Face URL. The exact uploaded file was inspected in the working environment:

- File size: **27,285,164 bytes**.
- SHA-256: `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64`.
- Result: **exact digest match** to the pinned publisher digest and immutable revision `608ae27657690b44f18559a44f68b743e7c5604e`.

A read-only ONNX Protobuf wire-level metadata pass extracted the graph contract from the uploaded bytes:

- Producer: PyTorch 2.15.0; ONNX IR version 8; default-domain opset 17.
- Inputs: `tokens: int64[1,n_tokens]`, `stress: int64[1,n_tokens]`, `voice: int64[1]`, `speed: float32[1]`.
- Outputs: `audio: float32[dynamic_audio_dim,n_samples]`, `durations: int64[dynamic_audio_dim,n_tokens]`.
- Graph: 1,539 nodes and 226 initializers; no external initializer data was declared.

**Important verification boundary:** this confirms the uploaded file's exact pinned SHA-256 and extracts its declared protobuf metadata. The local environment could not resolve package hosts, so Python ONNX Runtime could not be installed here. Therefore this is **not** yet an ONNX Runtime session-open result, ONNX checker result, model inference, waveform, or speech-quality test. The existing CI job in section 6D still needs to complete successfully (or a network-enabled environment must run the verifier with `--inspect-onnx`) to provide the official Runtime contract check.

The model file remains outside Git and outside the APK. Do not commit this 27 MB binary to the application repository. The next implementation work remains exact frontend parity (including 84-symbol ID and stress fixtures), then CPU ONNX Runtime integration behind the TTS engine seam. Do not claim that DRAK can speak with this model until the frontend and runtime are integrated and end-to-end audio has been validated on API 27 and the OPPO A3s.

## 6F. Pinned Python frontend source acquisition — 2026-12-30

The ONNX model file is now owner-supplied and its exact SHA-256 is verified (section 6E). The next dependency for a truthful Kotlin port is the matching Python reference source, not another hand-written approximation.

Added `tools/egyptian_tts/fetch_reference_source.py` to fetch the exact upstream revision `608ae27657690b44f18559a44f68b743e7c5604e`. It requests only:

- `code/**`, including `arz_frontend`, `tiny_voca`, `tiny_voca_neural.py`, and Dizione;
- `phonemizer/**` and its phonemizer data/license files;
- `espeak-ng-arz.tar.gz`, the GPL-3.0 Cairene eSpeak-NG fork source;
- `README.md` and `config.json`.

The helper validates the presence of the required source components and generates a deterministic sorted file manifest with byte sizes and SHA-256 hashes. It removes Hugging Face local-download bookkeeping before manifesting. Six standard-library unit tests cover required-path validation, missing components, sorted checksum manifest generation, cache exclusion, provenance output, the pinned snapshot-download call, and protection against overwriting a non-empty output directory.

A separate GitHub Actions job installs `huggingface_hub==2.8.0`, fetches the immutable source snapshot, and uploads `egyptian-tts-reference-source` for 7 days. This avoids committing upstream source archives or GPL source into the Android app repo. The artifact is a source-inspection handoff only; it does not run G2P, compile JNI, execute ONNX, or generate speech.

**Local verification:** the four new source-bundle tests pass. The full suite (including the existing model-asset tests) is still required in Actions. The Actions run is not complete until the artifact is visible and the source manifest is inspected.

**Next exact implementation milestone after source artifact retrieval:**
1. Inspect and map the pinned `arz_frontend`, Dizione, and `tiny_voca` text orchestration APIs.
2. Run the official Python reference on the existing 30-sentence corpus and save golden per-run IPA, token IDs, and stress IDs for both voice IDs where the frontend is speaker-independent.
3. Port the reference steps in dependency order, preserving Arabic normalizer/lexicon/homograph/gender rules, the Cairene eSpeak fork, and Dizione English G2P.
4. Add strict Kotlin-vs-Python vector tests. Do not claim parity from Kotlin-only unit tests or from inventory round-trip tests.
5. Only after exact frontend parity, add Android ONNX Runtime CPU inference and wire it to `ReplySpeaker`.

**Current boundary:** this is source-acquisition infrastructure, not a working Egyptian TTS engine. No raw-text-to-audio path exists in DRAK yet, and the owner’s OPPO A3s has not been tested.
## 6G. Native ONNX Runtime inference smoke — 2026-12-30

The owner-supplied ONNX file was executed locally through the system ONNX Runtime 1.21.0 shared library using its C API (API version 21). This avoided depending on Python package installation; it did not require any change to the Android app.

Session inspection returned the exact names:

- Inputs: \`tokens\`, \`stress\`, \`voice\`, \`speed\`.
- Outputs: \`audio\`, \`durations\`.

A CPU, one-intra-op-thread session successfully ran the synthetic four-token vector \`[BOS, /b/, /a/, EOS]\` with zero stress and speed 1.0 for both speaker IDs:

- Male (voice 0): float32 waveform shape \`[1, 12288]\`, 0.512 seconds at 24 kHz; all samples finite.
- Female (voice 1): float32 waveform shape \`[1, 7936]\`, about 0.331 seconds at 24 kHz; all samples finite.
- Both runs returned int64 duration tensors with shape \`[1, 4]\`.

The system shared-library run emitted duplicate operator-schema registration diagnostics on stderr, but session creation and both inference calls returned successfully and produced finite audio tensors. This does not replace the separate Python ONNX Runtime CI check.

Added \`tools/egyptian_tts/smoke_infer_onnx.py\` to make the smoke reproducible in CI. It opens the pinned model with Python ONNX Runtime CPU, validates the metadata, runs both voices on the synthetic phone sequence, checks waveform/duration tensor types and values, and writes \`INFERENCE_SMOKE.json\`. Three new unit tests cover both speaker IDs, non-finite waveform rejection, and negative-duration rejection. The CI asset job now installs pinned \`onnxruntime==1.20.1\` and \`numpy==1.26.4\`, runs this smoke, and includes the result JSON in the temporary asset artifact.

**Boundary:** this proves only phoneme-token-to-waveform execution. It does not prove that raw Egyptian text is normalized or phonemized correctly, that the frontend matches Python, that a natural Egyptian sentence sounds right, or that the ONNX engine is integrated in Android. API 27 and the OPPO A3s are not yet tested with the engine.

## 6H. First 30-sentence Python frontend reference baseline — 2026-12-30

The successful source artifact was downloaded and inspected locally. It contains 59 pinned source files at revision `608ae27657690b44f18559a44f68b743e7c5604e`, including every `arz_frontend` module, Dizione G2P and data, phonemizer tables/license notices, and the complete GPL-3.0 Cairene eSpeak-NG source archive.

The Cairene eSpeak source was built locally with CMake. Its `--voices` output listed `arz`. The pinned Tiny-Voca reference then generated baseline phoneme/token/stress/optional vectors for the 30 exact canonical test sentences:
- 30/30 cases processed;
- 1,414 total tokens including boundaries, spaces and punctuation;
- zero unknown phones;
- symbol, ID, stress and optional vectors aligned in length;
- mixed Arabic-English text handled through the official `arz_frontend` + eSpeak `arz` + Dizione path.

**Important baseline scope:** the generated-paradigm contextual lexicon dump was disabled for this first pass (`ARZ_LEXICON=off`) because its full generation exceeded the local execution limit. Shape-based gender rules and the eSpeak word dictionary remained active, but some homograph and contextual gender readings can differ from a full frontend run. This is a **shape-rules-only reference baseline**, not final Python reference parity and not a speech-quality result.

The corpus exposed a real input bug: the upstream run splitter recognized ASCII digits but silently skipped standalone Arabic-Indic numbers such as `١٠`. DRAK adds a narrow, deterministic adapter before the pinned frontend: map U+0660–U+0669 and U+06F0–U+06F9 to ASCII 0–9. EG27 now enters the model as `بكرة الساعة 10 الصبح...` and the reference reads ten as `ʕˈaʃara`. Kotlin uses the same normalization with regression tests for both ranges and English number attachment.

The reproducible generator is `tools/egyptian_tts/generate_reference_baseline.py`. GitHub Actions now builds the pinned Cairene eSpeak fork, regenerates the JSON fixture for all 30 cases, and publishes it as `egyptian-tts-reference-golden` (7-day artifact).

**Still not done:** no Kotlin-vs-Python vector diff has been completed; no complete Arabic G2P, contextual homograph/gender logic, Dizione engine or eSpeak JNI is integrated in Kotlin/Android. No raw-text ONNX inference, sentence waveform listening/scoring, Android ONNX Runtime integration, APK integration or OPPO A3s runtime test has been completed.

## 6I. CI correction — frontend-only import without PyTorch

The first CI attempt proved source acquisition and the GPL eSpeak native build both passed, but the 30-case generator failed before phonemization because `from tiny_voca import text` executes `tiny_voca/__init__.py`, which imports the unrelated PyTorch acoustic model. CI intentionally does not install PyTorch for a frontend-only vector task.

Corrected the generator to load the pinned `code/tiny_voca/text.py` module directly as a package submodule, preserving Python relative-import identity while bypassing the package initializer and acoustic model. Added a regression test whose synthetic package initializer deliberately raises, proving the frontend text module can be loaded without executing it.

**Verified locally after correction:** the full pinned frontend ran again successfully: 30/30 canonical sentences, 1,414 tokens, zero unknown phones, including Dizione English paths and the Cairene `arz` voice. This local baseline still runs with `ARZ_LEXICON=off`; generated context lexicon remains disabled.


## 6J. Cairene eSpeak JNI bridge and Android ARM64 build — 2026-12-30

Added a minimal JNI bridge under tools/egyptian_tts/android_jni/:

- CMake compiles the pinned eSpeak-ng source statically into libdrak_egyptian_espeak.so.
- Java-native methods initialize the data directory, select the exact arz voice, convert an Arabic-only run to IPA with espeak_TextToPhonemes, and shut down the global instance safely.
- A mutex serializes eSpeak global state; input length is bounded; clause output is copied before the eSpeak scratch buffer is reused; no audio playback API is called.

**Host proof completed locally:** the bridge was compiled as a JNI shared library against the pinned source and invoked from Java. It returned exact IPA ʔˈahlan bˈiːk for أهلا بيك, ʕˈaːmil at the start of عامل إيه النهارده؟, and a non-empty IPA sequence for ماتقلقش، هراجع الموضوع وأقولك اللي وصلت له.

A separate GitHub Actions job repeats the Java-to-JNI host smoke and then cross-compiles the shared library for **arm64-v8a / Android API 27** using NDK 29. It publishes the .so, pinned GPL source archive, COPYING notice, JNI C source, CMake instructions and SHA-256 as egyptian-espeak-jni-arm64.

**Boundary:** this JNI layer only turns an already prepared Arabic text run into IPA. It is not the full arz_frontend, does not resolve context/homographs/gender/numbers by itself, does not process English (Dizione must do that), does not call ONNX, does not produce audio and is not integrated into the app. eSpeak-linked code is GPL-3.0; full source and notice compliance must be maintained before distribution.

## 6N. Arabic IPA tokenizer golden-vector test — 2026-12-30

Added an exact reference fixture and Kotlin unit test for the IPA-tokenizer boundary:

- 30 canonical sentences produce 48 Arabic-only IPA runs.
- The fixture contains each original IPA string plus the reference word boundaries, phone symbols, and primary/secondary stress values.
- The model's exact 84-symbol inventory is checked for every emitted phone.
- The fixture is generated from the immutable model revision with the upstream ambiguous.tsv spelling readings enabled. The generated paradigm-context tag dump remains disabled because its build is too expensive for this deterministic CI step.
- The deterministic compressed fixture is 3,565 bytes (8,284 bytes uncompressed), with 1,080 Arabic phone tokens. Its SHA-256 is 772ccba7c7c1af660f336bc09d7145c7c02a5116a7675ed76b6733f69270ae1c.

Added:
- tools/egyptian_tts/generate_arabic_ipa_golden.py — deterministically regenerates the fixture from the pinned Python reference, Cairene eSpeak source/build and Dizione data.
- tools/egyptian_tts/test_generate_arabic_ipa_golden.py — three unit tests for the fixture encoder.
- app/src/test/resources/egyptian_arabic_ipa_golden.tsv.gz.b64 — the compressed Python reference vectors.
- app/src/test/java/com/drak/ai/EgyptianArabicIpaGoldenTest.kt — decompresses the vectors and compares Kotlin IPA tokenization for all 48 reference runs, including word boundaries and stress.
- CI regenerates the plain TSV from the pinned source, decompresses the committed Base64/GZIP resource, and compares the decoded bytes with cmp before publishing the plain TSV with the reference artifacts.

**Local verification:** the generator reproduced all 48 runs (30/30 sentences, 1,080 IPA phone tokens); its three Python encoder tests passed. The Kotlin JUnit test is wired into the normal app unit-test task, but its result must be read from the new Actions run before calling the Kotlin check CI-verified.

**Boundary:** this proves only the IPA-string-to-token/stress parser seam, if the Kotlin JUnit and CI fixture comparison pass. It does not establish complete text frontend parity: normalization, Arabic lexicon/homographs, context-sensitive gender/paradigm tags, phrase assembly, English Dizione full pipeline, ONNX inference from complete Egyptian text, waveform listening, Android app integration, or OPPO A3s performance are still outstanding.

## 6O. Python/Kotlin text-front-end stage differential — 2026-12-30

Added a second pinned reference fixture for the three early text stages, generated from the same immutable Tiny-Voca source:

- 30 canonical input sentences.
- 43 pause-delimited phrases.
- 58 language runs (Arabic or English).
- Per case: original input, Python-normalized input, phrase text/punctuation, run kind/text and optional written-article metadata.
- The fixture is 3,225 bytes as deterministic GZIP+Base64 (11,446 bytes uncompressed TSV), SHA-256 \`e052acd1c84f230da3c706ad0a2ae30f111b15b0ced0b6d29c3075ffab7ba4a5\`.

Added:
- \`tools/egyptian_tts/generate_frontend_stages_golden.py\` — runs the pinned Python normalize, split_phrases, and runs functions against the 30-case corpus.
- \`tools/egyptian_tts/test_generate_frontend_stages_golden.py\` — three tests for run serialization.
- \`app/src/test/resources/egyptian_frontend_stages_golden.tsv.gz.b64\` — compressed Python expected results.
- \`app/src/test/java/com/drak/ai/EgyptianFrontendStageGoldenTest.kt\` — JUnit comparison of Kotlin normalization, phrase segmentation, and Arabic/English run classification for every sentence.
- CI regenerates the plain TSV, decompresses the checked-in resource, and uses cmp to prevent drift. The generated TSV is published with the other short-lived reference artifacts.

**Local verification:** generator produces 30 cases, 43 phrases and 58 runs; all three Python helper tests pass. The Kotlin JUnit test and CI regeneration/cmp still need to pass on the latest branch head before this stage is marked green.

**Scope:** this checks normalization, punctuation segmentation, and run classification only. It does not verify the Arabic eSpeak G2P, contextual gender/homograph rules, English Dizione phoneme generation, token assembly, ONNX synthesis, Android audio or OPPO A3s performance.
## 7. Claude continuation instruction

Continue from this branch and this document. Do not restart the app project or alter unrelated features. The Egyptian neural repository already publishes the complete acoustic/generator ONNX graph; the remaining major component is the exact text frontend. First create a versioned 84-symbol ID table and gold fixtures from the pinned reference. Then port frontend orchestration, build the exact GPL Cairene eSpeak fork as Android ARM64 JNI with license/source compliance, and port/implement Dizione English G2P. Require exact token/stress-vector parity before adding ONNX Runtime to the app. Then integrate the model lifecycle, SD/app-private storage, offline synthesis and ReplySpeaker. Commit each independently testable stage, run focused tests/build checks, and update this handoff with exact commit IDs/results. Only after full end-to-end speech works on API 27 and the OPPO A3s should it be merged into `drak-ai-continue`.


The JNI initializer expects the exact data directory containing files such as phontab and phondata, rather than the parent build directory. Host CI uses build/egyptian-espeak-host/espeak-ng-data.


## 6K. Minimized eSpeak data bundle — 2026-12-30

The full eSpeak data directory contained roughly 70 MB of compiled files, mostly dictionaries for unrelated languages. A reduced data selection was manually built and validated with the Java/JNI bridge:
- core `phondata`, `phondata-manifest`, `phonindex`, `phontab`, `intonations`;
- Arabic and Cairene dictionaries `ar_dict` and `arz_dict`;
- language metadata `lang/sem/ar` and `lang/sem/arz`;
- shared voice profiles `voices/!v`.

This data subset initialized the native `arz` voice and returned IPA for Arabic host-smoke sentences. The compressed local package measured approximately 16 MB (41 MB uncompressed). English dictionaries are not included because English runs must go through Dizione.

Added `tools/egyptian_tts/package_espeak_data.py` and four standard-library tests. The tool copies only the required file set, emits a deterministic tar.gz, writes a per-file SHA-256 manifest and refuses incomplete input or a non-empty output directory. GitHub Actions tests the packager and runs Java/JNI smoke against the minimized data package itself before publishing it alongside the ARM64 library and GPL source.

**Boundary:** no data bundle has yet been integrated into Android or downloaded through the app's SAF/SD storage flow. The APK remains unchanged.


## 6L. Portable Dizione neural G2P weight export — 2026-12-30

Inspected the pinned Dizione G2P implementation. It is a pure-NumPy unknown-word model with 458,682 float32 parameters, width 64, two letter slots, and a two-layer bidirectional GRU (hidden size 127); the pinned config has `convs=0`. The compressed source weights are about 1.84 MB.

Added `tools/egyptian_tts/export_dizione_g2p.py` to export NPZ tensors in a fixed, versioned order into a little-endian float32 stream. Its manifest records every tensor's shape, offset, length and SHA-256, plus the configuration fingerprint. Four unit tests cover order/offsets, missing arrays, non-finite weights and output-directory protection.

Added `generate_dizione_g2p_vectors.py` to produce 22 pinned Python reference predictions (meeting, OpenAI, ChatGPT, iPhone, Android, Ahmed, Cairo and other unknown words). CI now publishes the portable weights/config/manifest and reference vectors as `dizione-english-g2p-portable` for 7 days.

**Boundary:** this export does not yet run inside Kotlin or Android. It only prepares the Dizione neural fallback. The dictionary, text normalization, phrase handling, homographs, morphology, aligner and CMU-to-IPA conversion remain separate parts of the Dizione pipeline.


The first export attempt correctly rejected an apparent output tensor mismatch: the G2P config lists 69 CMU phones but the trained projection has 70 output classes. Source inspection of Dizione's CTC decoder shows class 0 is the blank label and classes 1..69 map to the CMU phone list. Updated the expected projection shape to `(len(symbols)+1, 2*hidden)` and adjusted the synthetic fixture. This preserves the exact reference decoder contract rather than dropping or reshaping model weights.


## 6M. Kotlin Dizione unknown-word G2P implementation — 2026-12-30

Added app/src/main/java/com/drak/ai/voice/egyptian/DizioneUnknownWordG2P.kt. It mirrors the pinned code/dizione/g2p.py path:

- NFKD + lowercase spelling normalization, known-letter filtering and apostrophe trimming;
- two slot embeddings per letter;
- two bidirectional GRU layers using the checkpoint's reset/update/new gate ordering;
- output projection with the extra class-0 CTC blank;
- greedy CTC repeat/blank collapse to CMUdict symbols with stress digits;
- strict file, revision, config, parameter-count, tensor-order, tensor-shape, offsets, float32, per-tensor SHA-256 and whole-weight SHA-256 validation before inference.

Added DizioneUnknownWordG2PTest.kt, which loads the exact exported weight/config/manifest and compares Kotlin predictions against all records in the pinned Python reference JSON. It also checks non-Latin input returns no CMU phones. The test is skipped in ordinary app builds unless DRAK_DIZIONE_G2P_DIR is supplied.

A dedicated CI job, dizione-kotlin-parity, downloads the weight artifact produced by the Python reference job and runs this test on the repository's Android/Kotlin project.

**Boundary:** the Kotlin engine is a component-level unknown-word G2P implementation. It is not yet wired into the Dizione frontend or the app. The lexicon, text normalization, abbreviations, morphology, homographs, phrase rules and CMU-to-model-IPA conversion remain separate steps. Exact parity remains unconfirmed until the new CI job passes.
