# Egyptian TTS — exporter compatibility audit

**Audit date:** 2026-12-30  
**DRAK work branch:** `claude/egyptian-tts-step-1-architecture-2026-12-30`

## 1. Scope and important clarification

This audit originally inspected the base English/source-filter exporter in `n4ze3m/tiny-voca`. Its compatibility findings remain valid for attempting to load the Egyptian checkpoint through that **unmodified English loader**.

However, the Egyptian neural repository contains its **own** model wrapper and merged ONNX exporter. That exporter instantiates the Egyptian model classes and exports the entire acoustic path plus neural generator. Therefore the old English-exporter mismatch is not a blocker to using the official Egyptian neural ONNX artifact.

## 2. Old base English exporter: still not a drop-in path

Pinned upstream repository: [n4ze3m/tiny-voca](https://github.com/n4ze3m/tiny-voca)  
Inspected revision: `e9965de36e9e869b2b25746736dfbfbc4cf47a79`.

| Contract | Base English/source-filter model | Egyptian model |
|---|---|---|
| Phoneme inventory | 76 symbols | 84 shared Egyptian + English symbols |
| Frontend | English eSpeak/Dizione identity | `arz_frontend`, Cairene `arz` eSpeak fork and Dizione |
| Speaker IDs | `F2`, `M2` | `arzcs_female`, `arzcs_male` |
| Checkpoint validation | Strict frontend fingerprint and strict state-dict loading | Own Egyptian config/fingerprint/classes |

The upstream `Config` validates vocabulary length, `infer.load_model()` checks frontend fingerprint and state dict with `strict=True`, and its speaker configuration is different. Do not mutate the 76-symbol English inventory to 84 as a shortcut. This old path is not the current recommended path.

## 3. Official Egyptian neural ONNX path

The Egyptian model repository at revision `608ae27657690b44f18559a44f68b743e7c5604e` includes:
- `code/tiny_voca_neural.py`: loads the Egyptian checkpoint through the bundled `tiny_voca` classes, validates architecture/format/frontend and uses strict state-dict loading;
- `code/export_neural_onnx.py`: wraps the exact loaded Egyptian model in `ExportableNeural`;
- `tiny-voca-neural-egyptian-fp32.onnx`: published 27.3 MB artifact.

The exporter imports the Egyptian wrapper `tvn`, loads the checkpoint with its model classes, then `ExportableNeural.forward(tokens, stress, voice, speed)` explicitly computes:
1. token/stress/voice embeddings and encoder;
2. duration prediction and frame expansion;
3. prosody stack/head;
4. acoustic stack;
5. neural generator and inverse-STFT waveform.

Its published contract is tokens int64[1,N], stress int64[1,N], voice int64[1], speed float32[1] → audio float32[1,samples], durations int64[1,N]. The exported graph is phoneme-sequence-to-waveform, **not raw text-to-waveform**. The Egyptian/English frontend remains outside the graph.

The source discussion describes an opset-17 export, standard ONNX ops and benchmark parity. Verify the downloaded artifact SHA-256 and actual input/output metadata in DRAK's own build environment before integration.

## 4. Correct remaining technical task

Do **not** adapt the English exporter. Use the official Egyptian graph and implement its text frontend:

1. Pin the exact model/frontend revision and extract the append-only 84-symbol mapping from `code/tiny_voca/text.py`.
2. Generate reference token/stress fixtures for the 30 canonical Egyptian sentences.
3. Port `arz_frontend` behavior and the English Dizione path; use the exact Cairene eSpeak fork and `arz_dict`, not stock eSpeak.
4. Require exact token IDs and stress values against the reference before testing ONNX.
5. Verify graph hash/metadata and compare Android ONNX audio to the Python/reference graph for both voices.

See `EGYPTIAN_TTS_FRONTEND_AUDIT.md` for the detailed source module list, JNI/Kotlin split, license review and fixture format.

## 5. Current status

- Base English/source-filter exporter: rejected as a drop-in Egyptian loader.
- Official Egyptian neural ONNX graph: available upstream, but not yet downloaded, verified or integrated by DRAK.
- Frontend port: not implemented.
- ONNX Runtime dependency: not added to Android.
- No end-to-end audio generated in DRAK; no APK feature build; no OPPO A3s performance test.

## 6. Sources

- Egyptian model and files: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching
- Egyptian ONNX exporter: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/export_neural_onnx.py
- Egyptian checkpoint loader: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/tiny_voca_neural.py
- Egyptian symbol inventory/tokenizer: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/tiny_voca/text.py
- Base English exporter reference: https://github.com/n4ze3m/tiny-voca/blob/e9965de36e9e869b2b25746736dfbfbc4cf47a79/src/tiny_voca/export.py
