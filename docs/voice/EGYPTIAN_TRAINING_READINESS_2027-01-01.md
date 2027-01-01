# Egyptian voice: training path, Python frontend parity and readiness (2027-01-01)

Branch: \`work/egyptian-tts-end-to-end-2026-12-31\`. The work in this report changes only Python tooling, tests and documentation. No Android source, signing configuration, model file or application runtime was changed. No model was trained, and no paid service or GPU was used.

## 1. Bottom line

- **The training gate remains closed.** Eligible licensed human dialogue recordings: **0**. The only WAV supplied so far is synthetic output from the existing model; it is never admitted as training data.
- **Readiness: 40%** by the weighted estimate in section 6. This measures completed engineering prerequisites, not voice naturalness or training success.
- **Python frontend mirror is now implemented and golden-checked.** It mirrors Kotlin normalization, phrase splitting, Arabic/English run classification, IPA phone tokenization, stress, optional article phones and token assembly against the existing checkpoint inventory.
- **Important boundary:** the Python mirror does not convert raw Arabic text into IPA. Arabic G2P remains a separate pinned eSpeak-NG \`arz\` stage. English G2P/Dizione orchestration is not complete.
- **No training was run.** The ONNX graph is usable for CPU inference, but a differentiable PyTorch training route has not been proven.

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
- Fine-tuning remains **unproven**. The graph contains operations such as \`Round\` and \`CumSum\`; ONNX Runtime inference does not provide a differentiable training implementation. The pinned PyTorch source and checkpoint must be retrieved, loaded strictly, and compared with ONNX before deciding whether fine-tuning or a separate training implementation is possible.
- CPU training is plausible for a small overfit experiment because the graph has about 5.7 M parameters, but it has not been measured. No GPU has been used or approved.

The CI reference-source workflow has successfully fetched the pinned source snapshot and generated its 30-case baseline. That confirms the GitHub Actions environment can reach the pinned source path even though this local sandbox could not. It does **not** by itself prove that the checkpoint loads in PyTorch or that training works.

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
| Training feasibility | 15% | 10% | 1.5 | PyTorch load, parity and CPU overfit not proven. |
| Evaluation | 10% | 30% | 3.0 | Metrics and corpus exist; no ASR connection, human reference listening or native rating. |
| **Total** | **100%** | | **40.0%** | |

## 8. CI status checked for the previous pushed commit

For \`d07fdf7\`:

- The main build job completed successfully: unit tests, lint, LLM tests, Egyptian TTS asset tests, unsigned Release compile and dependency audit all passed.
- Instrumented emulator jobs for API **27, 29 and 34** completed successfully.
- The pinned frontend-reference fetch/baseline job, Kotlin Dizione G2P parity job, Android API 27 ONNX inference job, APK signing/delivery job and published-artifact verification job completed successfully.
- The separate Release ARM64 install/upgrade job failed before launching an emulator because the GitHub ARM64 runner had no \`emulator\` package available (\`ARM64_EMULATOR_BLOCKED\`). The job explicitly reports that the Release ARM64 install was **not tested**. This is an environment limitation, not evidence of an app crash.
- The x86_64 API 27 debug smoke job later completed successfully. The only failed job in this workflow is the separate ARM64 Release install/upgrade attempt blocked by the runner emulator package.

## 9. What is still needed

1. A source package with legally sufficient rights for model training. If film dialogue is chosen, obtain documented permission covering the relevant audiovisual audio and performer/voice use; keep originals and rights documents in private storage.
2. Speaker attribution or diarization checked by a native Egyptian reviewer, plus a transcript checked against the actual audio. Subtitle files alone are not sufficient.
3. Native review of the 50 prompt warnings and the normalization rules.
4. A generic pinned Arabic G2P data-preparation command for arbitrary transcripts. It must be run from the pinned source and report exact revision and output hashes; it must not invent IPA.
5. Completion of English Dizione-to-IPA and mixed Arabic/English orchestration if such lines are in the source data.
6. Retrieval of the upstream PyTorch source and checkpoint through the successful CI fetch path; strict state-dict load and PyTorch/ONNX parity tests.
7. A private storage location for source clips, manifests, rights records and any diarization/transcription data. Do not put copyrighted film audio or private audio into the public repository.
8. Owner approval before adding ASR/pitch dependencies or using any GPU/paid compute.

## 10. Next technical sequence

1. Decide and document the lawful audio source class (recordings made for the project, or licensed film/dialogue material). Do not relabel a film clip as a studio recording.
2. Build the rights/provenance-aware source-ingestion manifest, speaker segmentation and transcript-review workflow for that source class.
3. Finalize a pinned G2P generator for arbitrary transcripts; store \`text_sha256\`, source revision, and phrase/run outputs.
4. Run \`dataset_wav.py\`, \`dataset_manifest.py\`, \`dataset_split.py\`, and \`dataset_adapter.py\`. The adapter must report non-zero qualified data and zero evaluation leakage before training can proceed.
5. Fetch and inspect PyTorch source/checkpoint in CI, load strictly, compare with ONNX, then run a small CPU overfit experiment. Only after that decision should fine-tuning or a replacement acoustic model be planned.

## 11. Not done

- No human or licensed-film dialogue has been admitted; eligible rows remain zero.
- No bulk dataset G2P generation or English Dizione completion has been claimed.
- No model training, PyTorch state-dict load, ONNX-to-PyTorch conversion or CPU overfit was run.
- No Android change, model replacement, APK release, GPU or paid service use.
- No claim that the voice sounds natural or is ready for the OPPO A3s.


## Update — pinned PyTorch checkpoint source discovered (2027-01-01)

The source-only CI artifact did not include the `.pt` file because the existing source fetch allow-list explicitly excludes weights. The official Hugging Face model repository does publish `tiny-voca-neural-egyptian-code-switching.pt` at the project's pinned revision `608ae27657690b44f18559a44f68b743e7c5604e`. The publisher-listed SHA-256 is `a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344`; the Xet object hash is `26ff0df96c81713a90d5a0f10652b7e880eb2c4206ade48b2bd98d64f7b615fe`. These values are recorded in `EGYPTIAN_TTS_ASSET_MANIFEST.md`.

The new `fetch_checkpoint.py` downloads that one exact revision and fails closed on missing file, size-bound failure, digest mismatch or changed bytes during copy. The new `verify_checkpoint.py` calls the official upstream `tvn.load(..., check_frontend=True)` strict loader and compares PyTorch outputs with the already-pinned ONNX graph for the same real-text phoneme IDs, stress, speed and both speaker IDs. A dedicated CI job runs this verification and uploads the weights as a one-day artifact only; it never commits the checkpoint.

**This does not mean checkpoint verification has already passed.** The actual byte download, strict state-dict load, and PyTorch/ONNX numerical parity remain pending until the new CI job completes. No training or Android model integration has occurred. The qualified human-recording count remains zero, so the training gate remains closed.

The preceding full Python suite passed **167 tests, 0 failures, 1 skipped**, including 16 dataset-adapter tests against the repository's real validators. The new checkpoint-fetch tests and verification job are additional gates and will be recorded separately.
