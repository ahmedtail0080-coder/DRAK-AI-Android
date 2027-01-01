# Egyptian voice: training path, ONNX review and readiness (2027-01-01)

Branch: `work/egyptian-tts-end-to-end-2026-12-31`. No Android code was changed. No audio was synthesised as training data, no model was trained, and no paid service or GPU was used.

## 1. Bottom line

- **The training gate is closed.** Eligible human recordings: **0**. The only WAV on hand (`dahrooga-own01-male-companion.wav`) is synthetic model output (see `EGYPTIAN_WAV_SAMPLES_REVIEW_2027-01-01.md`).
- **Readiness: 35%** (method in section 6). It measures how much of the path is built and tested, not whether the voice sounds natural. Nothing here proves the voice is natural.
- **Training from the ONNX file is not proven.** The ONNX file runs for inference on CPU. Fine-tuning it needs a differentiable PyTorch model, which we do not have, and the upstream code and checkpoint are not reachable from this sandbox.

## 2. Pipeline map: what exists and what is missing

| Stage | Exists (file, evidence) | Missing |
|---|---|---|
| **WAV** | `tools/egyptian_tts/dataset_wav.py`: 16-bit PCM only; rate ≥ 16 kHz; checks clipping, DC, clicks, silence, length. Tests in `test_dataset_wav.py`. | Any human recording. 0 exist. |
| **Transcript** | `docs/voice/recording-kit/egyptian_recording_prompts.csv`: 289 prompts, validated (0 errors, 50 warnings for native review). | A native speaker must check each transcript against its audio (`transcript_verified = yes`). Not started. |
| **Normalisation** | `tools/egyptian_tts/dataset_manifest.py` `normalize_text`: NFKC, removes invisible characters and tatweel, keeps diacritics and Egyptian spelling (`dialect-preserving-v1`). | Native review of what it must keep. |
| **Phonemes / IPA** | Runtime on the phone: `EgyptianTextFrontend.kt` (368 lines), eSpeak-NG Cairene (`arz`) in the separate GPL companion APK (`espeak-companion/`). Python golden generators: `generate_arabic_ipa_golden.py`, `generate_frontend_stages_golden.py`, `espeak_raw_compare.py`. | An offline Python G2P for bulk data preparation. Using eSpeak (GPL) for data generation needs an owner decision; it must never enter the main APK. |
| **Tokens** | `EgyptianSymbolInventory.kt`: **84 symbols** (5 special, 7 punctuation, 32 consonants, 40 vowels/diphthongs). Source noted in the file as upstream `code/tiny_voca/text.py`. ONNX inputs `tokens`, `stress`, `voice`, `speed` match `EgyptianOnnxContract.kt`. | A Python mirror of the symbol table. The upstream file cannot be fetched here to re-check it. |
| **Dataset** | `dataset_manifest.py` (training gate: verdict pass, `human_recording`, speaker, verified transcript, licence and consent, not a duplicate). `dataset_split.py` (hashed 80/10/10 split, salted, by speaker or by text, leakage check). | Eligible rows: 0. |
| **Training** | Nothing. No training script. PyTorch and `onnx` are not installed here (`pip install onnx` failed: no matching distribution). | Upstream PyTorch model code and checkpoint (`oddadmix/tiny-voca-neural-egyptian-code-switching`, revision `608ae27657690b44f18559a44f68b743e7c5604e`): the sandbox proxy blocks huggingface.co. |

**Decision for the owner:** do not write a new TTS engine. The existing path (Kotlin frontend → companion → ONNX) is the one to keep. The missing work is data and a proven training route.

## 3. ONNX review

File: `tiny-voca-neural-egyptian-fp32.onnx`, 27,285,164 bytes, SHA-256 `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64` (same as `EgyptianOnnxContract.kt`). Producer: PyTorch. Opset 17.

**Structure** (read with `tools/egyptian_tts/onnx_graph_summary.py`, a stdlib protobuf reader):

- Operators: **1,539** in total. Main types: Constant 557, Mul 146, Add 133, MatMul 80, Transpose 74, Slice 70, Gather 53, Reshape 49, LayerNormalization 33, Conv 18, Softmax 11, ConvTranspose 2, Sin 4, Cos 4, CumSum 1, Round 1.
- Initializers: **226**. Float32 parameters: **5,731,159** (about 5.7 M). Weight bytes: 22.9 MB.

**Inputs and outputs:**

| Name | Type and shape | Meaning |
|---|---|---|
| `tokens` | int64 `[1, n_tokens]` | token IDs (max 512 in the app) |
| `stress` | int64 `[1, n_tokens]` | stress per token |
| `voice` | int64 `[1]` | 0 = male, 1 = female |
| `speed` | float32 `[1]` | speaking rate |
| `audio` | float32 `[batch, n_samples]` | waveform, 24 kHz |
| `durations` | int64 `[batch, n_tokens]` | frames per token (hop 256) |

**Local smoke test** (onnxruntime 1.29.0, CPU, `tools/egyptian_tts/smoke_infer_onnx.py`): both voices run and give finite output. Male: 12,288 samples, peak 0.2288. Female: 7,936 samples, peak 0.0784. Durations are non-negative. This shows the file runs. It says nothing about naturalness.

**Assessment:**

1. **Starting point for inference:** yes. It runs on CPU and matches the app contract.
2. **Starting point for fine-tuning:** not proven. Fine-tuning needs gradients through the model. Two concrete risks: the graph has a `Round` op (duration rounding, which has zero gradient) and `CumSum`, `Sin`, `Cos` (alignment and positional code). A duration predictor would need a frozen-duration or a different loss. This can only be settled with the upstream PyTorch code.
3. **Changes needed for natural Egyptian:** cannot be chosen from the file alone. Options, in order of cost: (a) more and better human data in the existing model; (b) a text-frontend fix in Kotlin, where a wrong phoneme is wrong speech; (c) architecture changes, only if (a) and (b) fail. The model has only two voice IDs, so a new speaker needs a change to the architecture, not only data.
4. **CPU training feasibility:** not proven. 5.7 M parameters is small enough that a CPU overfit test on a few utterances is a reasonable first experiment. We do not claim this works until it has been run with the upstream code (section 5).

## 4. Quality test harness (future audio)

Implemented now: `tools/egyptian_tts/voice_quality_metrics.py` with `test_voice_quality_metrics.py`. Text-only; it takes an ASR transcript from the owner's chosen recogniser as input.

| Check | Rule | Status |
|---|---|---|
| Character error rate (ASR vs reference text) | pass ≤ 0.15, review ≤ 0.30, fail above. **Provisional**: calibrate on human reference recordings. | Implemented, needs an ASR system (not connected; owner approval needed). |
| Dialect drift | any Modern Standard Arabic marker in the ASR output is a **hard fail** | Implemented. Marker list is a heuristic. |
| Duration vs human reference | candidate / reference in [0.70, 1.40] (provisional) | Implemented. |
| Audio facts | `dataset_wav.py` on every output: clipping, silence, DC, clicks | Implemented (existing). |
| Pitch contour, stress placement, pause length | compare to human references | **Not built.** Needs a pitch tracker, and numpy is not in the repo. Owner approval needed. |
| Human listening | ABX (which is more natural Egyptian) and MOS naturalness and clarity, 1–5, blind, native raters, with confidence intervals | **Protocol only.** No raters, no listening test. |

**Release rule:** no claim that the voice is natural or complete until (1) human listening passes, and (2) Dahrooga runs the sentences on the OPPO A3s, not only on the emulator.

## 5. Proof steps before training is claimed possible

In order; each needs the previous one to pass.

1. **Get the upstream code and checkpoint.** The owner must allow huggingface.co (for one pinned revision), or a CI job must fetch it. Verify the revision hash and the licence.
2. **Strict state-dict load** of the checkpoint into the upstream PyTorch module, with no missing or unexpected keys.
3. **PyTorch vs ONNX parity** on golden token sequences. Record the maximum absolute audio difference. Pass threshold to be set by the owner (proposal: 1e-3).
4. **CPU overfit on one utterance.** Record the loss curve, seconds per step, and peak memory. Pass: loss falls by more than half, and the re-synthesised utterance is intelligible to the ASR.
5. **Only then:** fine-tune on eligible human data, with the split from `dataset_split.py`, and evaluate on the held-out split only.

## 6. Readiness calculation

Each component is scored by the fraction of its deliverables that exist and are tested. Weights reflect how much each gap blocks release. This is a judgement, not a measurement.

| Component | Weight | Score | Points | Basis |
|---|---|---|---|---|
| Human data (consented, licensed, transcribed recordings) | 30% | 0% | 0.0 | 0 eligible files |
| Recording kit (prompts, templates, instructions, consent form) | 10% | 85% | 8.5 | prompts validated; consent form not legally reviewed; 50 warnings need a native speaker |
| Data tooling (validator, manifest gate, split, tests) | 10% | 90% | 9.0 | tested; no real human data run through it yet |
| Pipeline: transcript → IPA → tokens → dataset | 15% | 40% | 6.0 | runtime exists; no Python tokeniser; no verified transcripts |
| Base ONNX model (usable for inference) | 10% | 70% | 7.0 | runs on CPU; naturalness not measured |
| Training feasibility (proven route) | 15% | 10% | 1.5 | not proven; upstream code and checkpoint blocked |
| Evaluation (metrics, corpus, human protocol) | 10% | 30% | 3.0 | metrics are text-only; no ASR; no listening test |
| **Total** | **100%** | | **35.0%** | |

## 7. What is needed from the owner

1. **Human recordings** from consenting adults, at least one male and one female speaker, using `docs/voice/recording-kit/`. Suggested first milestone: the full 289-prompt kit from two speakers.
2. **Speakers' consent and licence**: the consent form reviewed by a lawyer, and each licence agreed. Nothing counts until this is done.
3. **Transcript verifier**: a native Egyptian speaker who checks every transcript against its audio.
4. **Private storage** for raw recordings and signed forms. They must not go into this public repository.
5. **Native review of the 50 warnings** in the prompt kit, and of the normalisation rules.
6. **Sandbox access to huggingface.co** (or a CI job for it) to fetch the pinned upstream code and checkpoint.
7. **Decision on the WAV in the repo.** The owner's synthetic sample is in `docs/voice/artifacts/`, which the WAV-in-repo rule forbids. Owner to choose: keep, or move to CI artifacts.
8. **GPU:** none approved. None used. Any GPU needs owner approval first.
9. **ASR and pitch tools**: owner approval to add a recogniser and a pitch tracker, since they are new dependencies.
10. **Legal review** of `consent_and_license_template.md` before use.

## 8. Next step after recordings arrive

1. Check each speaker's signed consent and licence; set `consent_withdrawn` and the licence fields in `speaker_metadata`.
2. Validate every file: `python3 tools/egyptian_tts/dataset_wav.py <folder>`. Re-record any `reject`.
3. Native speaker checks each transcript, then sets `transcript_verified = yes`.
4. Build the manifest: `python3 tools/egyptian_tts/dataset_manifest.py --audio-dir <folder> --metadata <private manifest.csv> --out <manifest.jsonl>`.
5. Split: `dataset_split.py` (by speaker, so no speaker is in two splits).
6. Run the proof steps in section 5. Training starts only after step 4 passes.

## 9. Tests and checks run

- Full suite: `python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py'` → **129 tests, 0 failures, 1 skipped**. The skip is the real-model ONNX check, which runs only when `DRAK_ONNX_MODEL` points to a local copy of the model.
- Prompt kit: `recording_prompts.py check` → **289 rows, 0 errors, 50 warnings**.
- Dataset gate on the owner's WAV: **0 eligible** (synthetic model output, unverified transcript, licence unknown, consent unknown).

## 10. Not done

- No audio recorded, no transcripts verified, no consent signed.
- No training run, no PyTorch, no ONNX-to-PyTorch conversion.
- No change to the Android app, the model file, signing, or release.
- No claim that the voice is natural, complete, or ready for the device.
