# Egyptian voice: training path, Python frontend parity and readiness (2027-01-01)

Branch: `work/egyptian-tts-end-to-end-2026-12-31`. This work branch contains Python tooling/tests/docs plus a guarded Android TTS route. No change has been made to `main` or `drak-ai-continue`. The ONNX model is stored outside the APK; no physical OPPO A3s test or production release has been completed. No model was trained, and no paid service or GPU was used.

## 1. Bottom line

- **The training gate remains closed.** Eligible licensed human dialogue recordings: **0**. The only WAV supplied so far is synthetic output from the existing model; it is never admitted as training data.
- **Readiness: 40%** by the weighted estimate in section 6. This measures completed engineering prerequisites, not voice naturalness or training success.
- **Python frontend mirror is now implemented and golden-checked.** It mirrors Kotlin normalization, phrase splitting, Arabic/English run classification, IPA phone tokenization, stress, optional article phones and token assembly against the existing checkpoint inventory.
- **Important boundary:** the Python mirror does not convert raw Arabic text into IPA. Arabic G2P remains a separate pinned eSpeak-NG \`arz\` stage. English G2P/Dizione orchestration is not complete.
- **No training was run.** The official pinned PyTorch checkpoint has now been fetched, strictly loaded with its frontend fingerprint check, and numerically compared with ONNX on CPU for both voice IDs. This proves inference parity, not a working training recipe, owner-voice adaptation, or naturalness.

## 2. Pipeline map: what exists and what is missing

| Stage | Exists (file, evidence) | Missing / boundary |
|---|---|---|
| **Audio validation** | \`tools/egyptian_tts/dataset_wav.py\`: 16-bit PCM, minimum rate, clipping, DC, clicks, silence and length checks. | No qualified source recordings yet. Any film audio needs verified rights and source provenance before it can pass the gate. |
| **Transcript** | \`docs/voice/recording-kit/egyptian_recording_prompts.csv\`: 289 prompts, validated with 0 hard errors and 50 native-speaker review warnings. | Transcript must be checked against the actual dialogue/audio. Subtitle text alone is not a verified transcript. |
| **Normalization / phrase split / runs** | \`tools/egyptian_tts/frontend_parity.py\` mirrors \`EgyptianTextFrontend.kt\`. Checked against all 30 frontend-stage golden rows: 43 phrases and 58 runs. | It is a Python mirror of existing behavior, not a new Egyptian text-normalization/G2P model. |
| **IPA / G2P** | Pinned CI reference-source job fetches the immutable upstream revision and builds the Cairene eSpeak reference. \`generate_arabic_ipa_golden.py\` generates the 48 Arabic-run golden vectors. | A generic, approved bulk-IPA generation step for arbitrary private dataset transcripts still needs to be finalized. No guessed IPA is allowed. Contextual lexical/gender handling and complete English Dizione flow remain gaps. |
| **Tokens / stress** | \`EgyptianSymbolInventory.kt\` remains the source of the 84 checkpoint symbols. \`frontend_parity.py\` reads that inventory dynamically and mirrors longest-match phone tokenization, combining marks, length/gemination, primary/secondary stress, punctuation, optional flags and assembly. | No model training tensors or differentiable training implementation yet. |
| **Tokenizer parity evidence** | \`test_frontend_parity.py\` checks all 30 normalize/split/run vectors and Arabic-only owner reference outputs when IPA is available. \`test_golden_stress.py\` now decodes and checks exact phone identity, word boundaries and stress against all 48 pinned IPA runs (1,080 phones), not only phone counts. | Full raw-text → IPA parity still depends on the separate pinned G2P and is not claimed here. |
| **Dataset gate / adapter** | \`dataset_manifest.py\` requires a passing WAV, \`human_recording\`, speaker ID, human-verified transcript, licence and consent references, and no byte-identical duplicate. \`dataset_split.py\` has deterministic speaker/text split and leakage checks. \`dataset_adapter.py\` rechecks the actual WAV hash/size/format and manifest gate, blocks protected evaluation sentences, validates pinned IPA provenance and transcript/run alignment, and emits symbol/token/stress/optional arrays. | It does not produce waveform tensors or train a model. It accepts Arabic runs only until English Dizione is integrated. No eligible recordings exist. |
| **Training** | No training loop is present. | PyTorch model classes/checkpoint must be fetched from the pinned source, loaded strictly, and proven against ONNX before fine-tuning can be claimed. |

**Do not start a new TTS engine.** Keep the current Kotlin frontend → separate G2P companion/reference → ONNX inference path while the training and quality gaps are addressed.

## 3. Python frontend implementation and proof

The new \`tools/egyptian_tts/frontend_parity.py\` mirrors only deterministic frontend stages that have a reference:

1. NFC normalization and the current protected-number / punctuation / hyphen / tatweel rules.
2. Phrase splitting and Arabic/English run classification, including article-prefix state.
3. Longest-match IPA tokenization using checkpoint phones only (IDs 12–83), including Unicode combining categories Mn/Mc/Me, explicit unknown-phone grouping, length mark handling and stress values 0/1/2.
4. Optional English article phones and full BOS/space/punctuation/EOS token assembly.

The legacy \`golden_ipa_to_onnx.py\` CLI and function shapes are preserved, but now delegate to this single implementation so the old approximate tokenizer cannot drift separately.

The tests are intentionally grounded in checked-in references:

- All **30** pinned text-frontend rows compare normalization, phrase text, punctuation, run type, run text and article metadata. Expected corpus shape: **43 phrases / 58 runs**.
- All **48** pinned IPA rows compare decoded phone-symbol identity, word segmentation and stress. Total checked phones: **1,080**. Secondary stress is additionally checked with a dedicated parity-only case because the golden corpus contains no secondary-stress example.
- Arabic-only owner fixtures compare the complete symbols, token IDs, stress IDs and optional flags for the sentences that have IPA reference runs. The mixed English/Arabic owner sentence is intentionally not treated as full parity because its Dizione stage is separate.

A pinned golden pass is strong regression evidence for the covered fixtures. It is not proof that all arbitrary inputs, upstream G2P behavior, or synthesized audio are correct.

## 4. Dataset adapter and eligibility controls

\`tools/egyptian_tts/dataset_adapter.py\` is an adapter, not a phonemizer or trainer. It consumes:

- a JSONL manifest already produced by the training gate;
- an IPA JSONL file from a named G2P engine with an immutable hexadecimal source revision;
- phrase/run IPA entries whose text exactly matches the transcript-derived Kotlin-compatible runs.

Before emitting model inputs, it:

- re-opens the WAV and checks its current SHA-256, byte length, validator verdict, 24 kHz / mono / 16-bit format;
- reruns the eligibility gate against the current file facts and manifest metadata;
- rejects duplicate manifest filenames, duplicate audio content, unsafe relative paths, missing IPA, wrong transcript hashes, mismatched phrase/run order, unknown model phones, and English runs that still need Dizione;
- refuses any transcript containing a complete protected evaluation-corpus or owner-reference sentence;
- emits the exact 84-symbol mapping, \`token_ids\`, \`stress_ids\`, \`optional_flags\`, and provenance. The audio remains a relative path; the adapter does not rewrite or resample audio.

The IPA revision must be a 7–64 character hexadecimal immutable identifier. A branch name such as \`main\` or a label such as \`latest\` is not accepted as provenance.

### Film dialogue is not yet an admitted source type

The user has proposed Egyptian film dialogue as an alternative to making new recordings. The current code deliberately does **not** allow a movie clip to bypass the \`human_recording\` gate by being mislabeled. A future \`licensed_film_dialogue\` source type needs a separate, reviewed provenance schema for the audiovisual master, distribution/use rights, performer/voice rights, source version, speaker attribution, extraction edits and any applicable restrictions. A public upload or subtitle file is not proof of training permission. Until that gate is implemented and the necessary permissions are documented, such audio remains excluded. This does not prevent building the ingestion workflow; it prevents premature training.

## 5. ONNX and training feasibility

Model file: \`tiny-voca-neural-egyptian-fp32.onnx\`, 27,285,164 bytes, SHA-256 \`f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64\`. Producer: PyTorch. Opset 17.

- Operators: **1,539**; initializers: **226**; float32 parameters: **5,731,159** (about 5.7 M); weight bytes: about 22.9 MB.
- Inputs: \`tokens\` and \`stress\` int64 \`[1,n_tokens]\`, \`voice\` int64 \`[1]\`, \`speed\` float32 \`[1]\`.
- Outputs: \`audio\` float32 waveform and \`durations\` int64 \`[batch,n_tokens]\`.
- The model has been smoke-tested through ONNX Runtime on CPU for both voice IDs. This proves inference execution and finite output only, not naturalness.
- The PyTorch checkpoint is now available and passes the official strict loader (`tvn.load(..., check_frontend=True)`) with 5,731,159 parameters. Four same-token comparisons (two real-text inputs × male/female voices) match ONNX durations exactly; waveform SNR is 101.194–105.987 dB and maximum absolute error is below 8.7e-6.
- This is **inference parity only**. The pinned Egyptian source snapshot does not provide a verified training entry point/objective for this custom NeuralVocoder. The generic Tiny-Voca trainer must not be assumed compatible. No optimizer step, fine-tuning, or CPU overfit has been run; no GPU has been used or approved.

The pinned source and separate checkpoint-fetch workflows both succeeded; strict PyTorch loading and numerical ONNX parity are recorded in section 8. This proves the checkpoint's inference path only; it does not prove that a compatible training recipe exists or that training works.

## 6. Quality test harness

Implemented: \`tools/egyptian_tts/voice_quality_metrics.py\` and \`test_voice_quality_metrics.py\`. These metrics consume an ASR transcript supplied by an external recognizer; ASR is not connected.

| Check | Rule | Status |
|---|---|---|
| Character error rate (ASR vs reference text) | pass ≤ 0.15, review ≤ 0.30, fail above | Implemented; provisional thresholds, ASR not connected. |
| Dialect drift | MSA marker found in ASR text | Implemented as a heuristic hard-fail list. |
| Duration vs human reference | candidate/reference in [0.70, 1.40] | Implemented; provisional. |
| Audio facts | clipping, silence, DC, clicks | Implemented in WAV validator. |
| Pitch contour, stress placement, pause length | compare to human reference | Not built; requires an approved pitch tracker. |
| Human listening | blinded MOS/ABX by native Egyptian raters | Protocol only; no audio set or raters yet. |

No statement that the voice is natural or complete is justified until native listeners evaluate it and the output is tested on the OPPO A3s (Android 8.1 / API 27).

## 7. Readiness calculation

Each component is scored by the fraction of its required deliverables that exist and have relevant tests. Weights reflect how much each gap blocks a useful trained voice. This is an engineering judgement, not a measured probability.

| Component | Weight | Score | Points | Basis |
|---|---:|---:|---:|---|
| Qualified source audio / dialogue rights | 30% | 0% | 0.0 | No eligible recordings; no cleared film dialogue package. |
| Data collection kit and templates | 10% | 85% | 8.5 | 289 prompts and templates exist; 50 prompts still need native review; consent template not legally reviewed. |
| Data tooling | 10% | 90% | 9.0 | Validator, manifest gate, split and adapter exist; only generated fixtures have been exercised. |
| Frontend / dataset preparation path | 15% | 70% | 10.5 | Python parity for normalize/split/IPA tokenization/assembly is golden-checked; bulk G2P and English Dizione are incomplete. |
| Base ONNX inference model | 10% | 70% | 7.0 | CPU inference works; naturalness and device performance not measured. |
| Training feasibility | 15% | 10% | 1.5 | Strict checkpoint load and inference parity now pass; a compatible training recipe and actual CPU overfit remain unproven. |
| Evaluation | 10% | 30% | 3.0 | Metrics and corpus exist; no ASR connection, human reference listening or native rating. |
| **Total** | **100%** | | **40.0%** | |

## 8. Latest CI status — run 53195028119 (2027-01-01)

Code under test: commit `af4e10ab80f9cc5b8663dbb98407643d5d2d9968` on this work branch.

- Repository TTS Python suite: **174 tests, 0 failures, 1 skip**. The only skip is the optional ONNX graph-summary test, which requires a local `DRAK_ONNX_MODEL` path. The suite includes the actual dataset adapter/manifest/WAV validators, the 30 frontend-stage vectors, 48 IPA vectors / 1,080 phones, owner fixtures, checkpoint fetch tests, and quality-metric tests.
- Android unit tests: **542 total, 540 passed, 0 failed, 2 skipped**; 71 suites. Lint, LLM tests (41), dependency audit and unsigned Release compilation passed.
- The pinned PyTorch checkpoint job passed: exact 23,005,283-byte download and SHA-256 verification; official strict state-dict load and frontend fingerprint passed; parameter count 5,731,159; four PyTorch/ONNX comparisons passed for both speaker IDs and Arabic/code-switched test text.
- The Android Egyptian synthesis/playback instrumentation suite passed on API **27, 29 and 34**: each emulator ran 10 tests with 0 failures and 0 skips. API 27 executes the waveform checks in app-private storage; API 29/34 also exported CI-only WAV review artifacts. These are synthetic outputs from the pretrained model, not owner recordings.
- The x86_64 API 27 debug smoke job passed. The Cairene eSpeak JNI arm64-v8a build and separate companion APK build also passed.
- The only failed job was the separate **Release arm64-v8a install/upgrade on API 27** job. It failed during runner preflight because no ARM64 emulator package was available; emulator launch and installation were skipped. This means the Release ARM64 install is **not tested**, not that the app crashed.
- Run result: overall workflow conclusion is **failure solely because of that blocked Release ARM64 job**. The other listed jobs completed successfully.

Checkpoint artifact `egyptian-pytorch-checkpoint-verified` (artifact ID `18423213756`) was uploaded with one-day retention. The checkpoint is not committed to Git. See [the run and logs](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/53195028119).
## 9. What is still needed

1. A source package with legally sufficient rights for model training. If film dialogue is chosen, obtain documented permission covering the relevant audiovisual audio and performer/voice use; keep originals and rights documents in private storage.
2. Speaker attribution or diarization checked by a native Egyptian reviewer, plus a transcript checked against the actual audio. Subtitle files alone are not sufficient.
3. Native review of the 50 prompt warnings and the normalization rules.
4. A generic pinned Arabic G2P data-preparation command for arbitrary transcripts. It must be run from the pinned source and report exact revision and output hashes; it must not invent IPA.
5. Completion of English Dizione-to-IPA and mixed Arabic/English orchestration if such lines are in the source data.
6. Identify and pin a **compatible training recipe/entry point** for the custom Egyptian NeuralVocoder. The checkpoint fetch, strict load and PyTorch/ONNX inference parity are already complete; they do not establish trainability.
7. A private storage location for source clips, manifests, rights records and any diarization/transcription data. Do not put copyrighted film audio or private audio into the public repository.
8. Owner approval before adding ASR/pitch dependencies or using any GPU/paid compute.

## 10. Next technical sequence

1. Complete the Android English/code-switch path before claiming full conversational coverage. `DizioneUnknownWordG2P.kt` is only the unknown-word spelling-to-CMU model; it is **not** the full Dizione frontend. Android currently rejects English runs explicitly. The missing pieces include lexicon/known-word handling, normalization, abbreviations, morphology, homographs, phrase rules and CMU-to-IPA conversion.
2. Complete and verify the remaining Arabic sentence-level G2P/post-processing path. The current eSpeak companion handles raw `arz` plus the ported word-level rules, but contextual lexicon/gender/homograph handling, additional sandhi and some shortening rules remain unported. Generate IPA only from the pinned source; never guess phones.
3. Keep the existing owner recording intake private. Eligible consented human recordings remain **0**. The owner must complete the project-specific consent/licence scope, then each original clip needs a transcript verified against the audio, speaker attribution, WAV validation and a passing dataset manifest/adapter row.
4. Inspect and pin an actually compatible training objective/implementation for this custom checkpoint. Do not use the generic Tiny-Voca trainer without proving architecture and loss compatibility.
5. Only after steps 3–4 pass, produce feature/annotation tensors through the approved adapter and run a bounded CPU overfit experiment. No synthetic model output may be used as training data; no GPU or paid compute without explicit approval.
6. Add human listening/native Egyptian evaluation, pitch/stress/pause measurements and code-switch evaluation. The current numeric waveform checks prove non-silence/reference-statistics, not naturalness.
7. Complete physical installation, performance, thermal/memory and playback tests on the OPPO A3s (Android 8.1/API 27, arm64). Emulator success is not a substitute. Review the separate GPL-3.0 eSpeak companion distribution/licensing before production delivery.
8. Keep PR #30 Draft and do not merge or alter `main` / `drak-ai-continue` without explicit owner approval.
## 11. Not done

- No human or licensed-film dialogue has been admitted; eligible rows remain zero.
- No bulk dataset G2P generation or English Dizione completion has been claimed.
- No model training, optimizer step, CPU overfit, or ONNX-to-PyTorch conversion was run. The official PyTorch checkpoint **was** strictly loaded and passed inference parity against ONNX.
- A guarded Android route exists on this work branch, but no production model replacement/release or physical OPPO A3s validation is complete. No GPU or paid service was used.
- No claim that the voice sounds natural or is ready for the OPPO A3s.


## Update — verified Android route and current limits (2027-01-01)

The work branch contains an Android route through `ReplySpeaker` → `EgyptianVoiceRoute` → `EgyptianTtsEngine`. The Egyptian route is gated by the separately installed, same-signature eSpeak companion and the externally stored model. `EgyptianModelStore` keeps the runtime copy outside the APK and can mirror a verified copy to the owner's selected SD folder. This is app-code integration on the work branch, not proof of a production-ready release or a physical-device test.

The current Android pipeline can synthesize **Arabic-only** runs through the companion and ONNX. It deliberately returns an explicit unsupported result for English runs because the complete Dizione path is not integrated. The Android engine currently selects the checkpoint's male voice. The base checkpoint is pretrained; it has **not** been fine-tuned to the owner's recordings and is not an owner-voice clone.

The API 27/29/34 CI audio tests synthesize the OWN01 text through the companion and ONNX and check a non-silent finite waveform, sample rate, length, peak/RMS versus the pinned model-reference fixture, and successful AudioTrack completion. They do not include a human recording, native-listener score, naturalness proof, or OPPO A3s measurement.

The 40.0% weighted readiness figure above is the earlier estimate made before the checkpoint strict-load/parity result. It is retained as a historical baseline, not presented as a freshly recalculated current percentage. Training remains gated at zero eligible owner recordings.

## Update — pinned PyTorch checkpoint source discovered (2027-01-01)

The source-only CI artifact did not include the `.pt` file because the existing source fetch allow-list explicitly excludes weights. The official Hugging Face model repository does publish `tiny-voca-neural-egyptian-code-switching.pt` at the project's pinned revision `608ae27657690b44f18559a44f68b743e7c5604e`. The publisher-listed SHA-256 is `a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344`; the Xet object hash is `26ff0df96c81713a90d5a0f10652b7e880eb2c4206ade48b2bd98d64f7b615fe`. These values are recorded in `EGYPTIAN_TTS_ASSET_MANIFEST.md`.

The new `fetch_checkpoint.py` downloads that one exact revision and fails closed on missing file, size-bound failure, digest mismatch or changed bytes during copy. The new `verify_checkpoint.py` calls the official upstream `tvn.load(..., check_frontend=True)` strict loader and compares PyTorch outputs with the already-pinned ONNX graph for the same real-text phoneme IDs, stress, speed and both speaker IDs. A dedicated CI job runs this verification and uploads the weights as a one-day artifact only; it never commits the checkpoint.

**This initial checkpoint-discovery note is superseded by the completed verification in section 8.** The exact pinned checkpoint was downloaded, its SHA-256 was verified, the official upstream strict state-dict/frontend loader passed, and PyTorch/ONNX numerical parity passed for both speaker IDs. This remains inference verification only; no training, fine-tuning, or owner-voice adaptation has occurred. Eligible human-recording rows remain zero.

The complete repository TTS Python suite on the verified run passed **174 tests, 0 failures, 1 optional skip**. The skip is the ONNX graph-summary test that requires a local `DRAK_ONNX_MODEL` path. The Android unit-test summary was 542 total, 540 passed, 0 failed and 2 skipped. The latest run and exact limitations are documented in section 8.
The preceding full Python suite passed **167 tests, 0 failures, 1 skipped**, including 16 dataset-adapter tests against the repository's real validators. The new checkpoint-fetch tests and verification job are additional gates and will be recorded separately.
