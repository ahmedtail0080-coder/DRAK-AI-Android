# ONNX Egyptian TTS model — inspection and handoff (2026-12-31)

## Scope and evidence

This note records a static inspection of the user-supplied file named:

`tiny-voca-neural-egyptian-fp32.onnx`

- File size: **27,285,164 bytes** (about 27.28 MB / 26.02 MiB).
- SHA-256: `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64`.
- ONNX producer: `pytorch`.
- ONNX opset: **17**.
- Graph: **1,539 nodes**, **226 initializers**.
- The file was inspected by decoding its ONNX protobuf structure. The Python `onnx` package and ONNX Runtime were not available in the inspection environment, and network access did not permit installing them.

**Important:** this is a static graph/interface inspection only. The model has **not** been executed. No generated audio has been heard, and Egyptian pronunciation, intelligibility, sample rate, runtime compatibility, memory use, and speed are not yet verified. The filename alone is not proof of Egyptian-dialect quality.

## Observed model interface

| Name | ONNX element type | Observed shape |
|---|---|---|
| `tokens` | INT64 | `[1, n_tokens]` |
| `stress` | INT64 | `[1, n_tokens]` |
| `voice` | INT64 | `[1]` |
| `speed` | FLOAT | `[1]` |
| `audio` (output) | FLOAT | `[Divaudio_dim_0, n_samples]` |
| `durations` (output) | INT64 | `[Divaudio_dim_0, n_tokens]` |

Graph names also contain components/terms resembling `duration`, `prosody`, `acoustic_stack`, and `vocoder`. This suggests a speech-generation graph, but does not by itself establish its complete preprocessing contract or dialect.

## Critical missing contract

The model accepts token IDs, not raw text. Before an Android integration can produce speech reliably, the exact matching training/export assets or source code must establish:

1. Text normalization and tokenizer/phonemizer rules.
2. The exact token vocabulary and token-to-ID mapping, including unknown/padding/special IDs.
3. The stress encoding and alignment rules.
4. The supported `voice` IDs and which ID, if any, is the Egyptian voice.
5. The output audio sample rate, channel count/layout, PCM conversion, and any required post-processing.
6. The model's expected input bounds and supported voice/speed ranges.

Do not invent token IDs, a voice ID, a sample rate, or a tokenizer. A technically successful inference using guessed inputs is not acceptance.

## Repository state observed at handoff

At commit `c13f2ec5852a596a1afc8e35c15e05638ebd123a` on `drak-ai-continue`:

- The repository contains the Android offline voice selector and its tests.
- `app/build.gradle.kts` has **no ONNX Runtime dependency**.
- The repository tree contains no ONNX voice weights, no matching TTS token vocabulary, and no dedicated TTS frontend/phonemizer asset.
- The existing `OfflineTtsVoiceSelector` change is an installed-Android-voice selection/fallback path. It does **not** load this neural model and does not bundle a new Egyptian voice.
- The supplied 27.28 MB ONNX binary was inspected in the working conversation environment but **was not uploaded to this repository**. Claude must not assume it is present in the repo or fabricate a replacement.

## Required implementation sequence

1. Re-check the current branch and working tree before editing. Preserve owner changes and do not reset or overwrite unrelated work.
2. Search the repository and any supplied model package for the exact tokenizer/frontend, vocabulary, stress map, voice map, sample-rate metadata, training/export config, and reference inference script.
3. If any required contract is absent, stop model integration and ask the owner only for the specific missing source package/files. Do not guess or substitute another model.
4. Once the complete contract is available, run a CPU reference inference outside Android first. Record the exact text, token IDs, stress IDs, voice ID, speed, output shape, sample rate, finite-value checks, and an audible sample. Confirm the output is intelligible Egyptian Arabic with a human review.
5. Evaluate ONNX Runtime Android compatibility with API 27 and ARM64 before adding a dependency. Keep the APK/runtime footprint and the OPPO A3s constraints in view (Android 8.1, Snapdragon 450, 2 GB RAM, limited internal storage).
6. Implement the frontend and inference adapter as isolated, testable components. Keep inference off the UI thread; handle cancellation, model/session errors, invalid inputs, and low-memory conditions. Do not block app startup on loading the model.
7. Preserve the existing Android-installed offline TTS selector as a fallback. Do not silently use an online voice or label a different regional voice as Egyptian.
8. Add deterministic tests for tokenization, stress alignment, voice selection, tensor shapes, invalid inputs, output validation, and fallback behavior.
9. Build and run CI for minSdk/API 27 plus the existing API 29/34 coverage. Then measure on a physical OPPO A3s: cold/warm latency, peak RAM, audio quality, startup impact, storage footprint, and battery. Emulator success is not physical-device acceptance.
10. Do not put the weights into the APK assets or commit the binary blindly. First document the storage/delivery choice (bundled asset vs owner-controlled local file/SD-card placement vs release asset) and verify its effect on installation size and available storage. Get owner approval before any paid service, GPU use, or new spending.

## Acceptance gate

The neural Egyptian TTS task is complete only when all of the following are evidenced:

- The exact frontend assets match this model.
- A reference CPU inference produces valid, audible Egyptian Arabic.
- Android inference works on API 27 / ARM64.
- The OPPO A3s test confirms usable quality, latency, and memory use.
- A fallback remains functional when the model is missing, invalid, or cannot initialize.
- CI, APK signing, compatibility checks, and the final artifact are verified and documented.

Until then, describe this as **model inspected; integration not yet proven**, not as a working Egyptian voice.

## Follow-up (2026-12-31, second session)

- The `.onnx` file is not in the repository or in the working environment, so it was not executed.
- **Candidate public source, not yet verified:** Hugging Face `oddadmix/tiny-voca-neural-egyptian-code-switching`.
  The size matches its sibling Saudi export only approximately and **no SHA-256 comparison was possible**
  (huggingface.co is blocked from the working sandbox).
- What that model card lists for the front end: `code/arz_frontend/` (Egyptian text normalization and G2P),
  an **espeak-ng fork with an `arz` voice (GPL-3.0)**, `code/dizione/` for English, an 84-symbol inventory,
  voices `arzcs_female` / `arzcs_male`; weights and Python code Apache-2.0; 24 kHz. A stored copy of the card
  said no ONNX export was included, while a third-party wrapper downloads ONNX from that repository, so the
  relation to the owner's file is unconfirmed.
- Consequences for Android: the Python front end needs a Kotlin port (or an embedded Python runtime) and the
  espeak-ng fork needs an NDK build; bundling GPL-3.0 code is an owner licensing decision.
- Fixed here: missing `TTS_SERVICE` `<queries>` entry (affects Android 11+ only, not the API 27 target phone).

## Third session (2026-12-31): the owner's file was received and executed

### Verified on the attached file (x86 cloud sandbox, onnxruntime 1.29.0, 1 thread)
- Size 27,285,164 bytes; SHA-256 `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64` (matches).
- IR 8, opset 17, producer PyTorch 2.15.0. No custom metadata (no symbol table, voice names or sample rate).
- Token ids accepted: 0..83 (84 symbols). Voice ids: 0, 1. Stress values: 0..2. Hop: 256 samples per duration frame.
  These agree with the public Egyptian model card (84-symbol inventory, two voices), which is evidence of
  compatibility, **not** proof of identity. Which voice id is female/male is unconfirmed.
- Load 0.25 s. Inference real-time factor about 0.02-0.03 on the server CPU (not a phone estimate).
- Peak process memory with `enable_cpu_mem_arena=False`: 100 MB loaded; 103 MB at 40 tokens, 124 MB at 120,
  174 MB at 200, 243 MB at 300, 374 MB at 400, 562 MB at 512. Running several lengths up to 512 in one process
  with the default arena reached about 1.9 GB. **On the 2 GB phone: disable the arena and split text into
  chunks of at most ~200 tokens.**
- Only placeholder token ids were used. **No Egyptian speech has been produced and no WAV sample exists.**

### Not done, and why
- Published-file SHA comparison and front-end execution: huggingface.co is blocked in the sandbox, and an
  automated safety check denied pushing a GitHub Actions workflow that would have downloaded the pinned
  revision `80ec5c9a0297ea6c03c41e5eb78ef979c4b20b37` on a runner. It was not attempted another way.
- PyTorch reference comparison, Egyptian/English pronunciation checks, phone measurements.

### Components needed for real audio (from the public model card; not yet verified file by file)
| Component | Runs as | Licence |
|---|---|---|
| this ONNX graph | ONNX Runtime | Apache-2.0 per the card |
| `code/arz_frontend/` (Egyptian normalisation, lexicon, G2P) | Python | Apache-2.0 per the card |
| espeak-ng fork with the `arz` voice | native binary | **GPL-3.0** |
| `code/dizione/`, `phonemizer/` (English runs) | Python | Apache-2.0; CMUdict licence file |
| symbol inventory, stress map, voice names | inside the Python code | Apache-2.0 per the card |

No GPL component has been added to this repository or the APK; doing so is an owner decision.

### To continue
Put a copy of the front end (the files above at the pinned revision) where the developer can read it, or
explicitly approve a CI job that downloads it. Then: run the front end on the three owner sentences, feed the
ids to this ONNX file for both voices, compare with the `.pt` reference, and publish the WAVs.
