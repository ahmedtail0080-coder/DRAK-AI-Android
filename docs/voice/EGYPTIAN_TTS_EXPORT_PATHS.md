# Egyptian TTS — export and integration path decision

**Status:** The full acoustic/generator ONNX graph is already published upstream. No ONNX Runtime has been integrated into DRAK yet.  
**Target:** OPPO A3s CPH1803, Android 8.1 / API 27, Snapdragon 450, 2 GB RAM.

## Preferred path — official Egyptian neural model + its ONNX graph

Model: [oddadmix/tiny-voca-neural-egyptian-code-switching](https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching)

- 5,731,159 parameters, about 23 MB checkpoint, two synthetic voices: `arzcs_female` and `arzcs_male`.
- Published ONNX artifact: `tiny-voca-neural-egyptian-fp32.onnx`, 27.3 MB, opset 17.
- The ONNX exporter is written for the Egyptian checkpoint/source classes. It wraps the entire acoustic model plus neural generator, not just the final vocoder.
- The graph accepts `tokens`, `stress`, `voice`, `speed`; it outputs `audio`, `durations`.
- Dynamic axes support variable token and waveform lengths as declared by the exporter.
- The graph contains no raw-text frontend. The app must still produce exact 84-symbol IDs and stress values.

### Graph contract

| Input | Type / shape | Meaning |
|---|---|---|
| `tokens` | int64 [1, N] | Model token IDs, with BOS/EOS |
| `stress` | int64 [1, N] | Stress vector aligned to tokens |
| `voice` | int64 [1] | Speaker index from the checkpoint config |
| `speed` | float32 [1] | Speed multiplier |

| Output | Type / shape | Meaning |
|---|---|---|
| `audio` | float32 [1, samples] | 24 kHz waveform |
| `durations` | int64 [1, N] | Predicted duration per token |

The source code in `code/export_neural_onnx.py` explicitly runs:
1. embeddings + encoder;
2. duration predictor and frame expansion;
3. prosody stack/head;
4. acoustic stack;
5. mel head + ConvNeXt neural generator + inverse-STFT synthesis.

So the remaining critical integration work is **front-end text-to-token processing**, not re-exporting the acoustic network.

## Frontend required before the ONNX graph can speak

The reference Python path includes:
- `arz_frontend`: Egyptian normalization, number expansion, lexicon, homograph resolution, gendered address, sandhi and IPA post-processing;
- exact bundled eSpeak-NG fork with Cairene `arz` voice and `arz_dict`;
- Dizione English phonemizer and its data for Latin-script/code-switched segments;
- IPA parsing, punctuation/spacing, stress extraction and mapping into the model's append-only 84-symbol token inventory.

See `EGYPTIAN_TTS_FRONTEND_AUDIT.md` for the module inventory, JNI/Kotlin architecture, license notes and parity test plan.

## Why the old English exporter audit still exists

The separate `n4ze3m/tiny-voca` English/source-filter exporter uses a 76-symbol English inventory, different frontend fingerprint and `F2`/`M2` speaker IDs. It cannot directly load an Egyptian checkpoint. That finding is correct **for that old source-filter path**, but is not a blocker for the official Egyptian neural ONNX artifact, whose exporter uses the Egyptian repository's own model classes, 84-symbol vocabulary and speaker mapping.

The old source-filter Egyptian model may remain a listening-quality comparator only. Do not spend effort adapting the English exporter unless the official neural ONNX path fails a measured technical or quality gate.

## Next implementation sequence

1. Pin the immutable Egyptian repository revision and download/hash the official checkpoint, ONNX graph, eSpeak fork and frontend assets in a development environment (do not bundle them directly in the APK yet).
2. Generate gold test fixtures from the Python reference for all 30 canonical corpus sentences: normalized runs, IPA, final token IDs, stress IDs, optional-token positions and speaker indices.
3. Implement the exact 84-symbol mapping + frontend pipeline in a separate Kotlin module; use JNI to invoke the Cairene eSpeak fork for Arabic G2P and a parity-tested Dizione implementation for English. Audit GPL/Apache/CMUdict licenses before packaging.
4. Require exact token/stress parity against the Python reference on all fixture cases.
5. Only then add ONNX Runtime Android, verify the real graph metadata/checksum and compare ONNX output to the reference output.
6. Add lazy model loading, one-thread CPU baseline, SAF-selected SD storage with app-private fallback, checksum verification, recovery and explicit model removal.
7. Integrate `ReplySpeaker` without changing its existing speaking lifecycle callbacks. Arabic must not silently fall back to non-Egyptian system speech.
8. Run API 27 instrumentation, airplane-mode tests, then measure cold/warm load, latency, peak memory and thermal behavior on the OPPO A3s.

## Decision gates

Do not call it complete until:
- full Arabic/English frontend produces exact reference token and stress vectors;
- full local ONNX inference returns audible Egyptian speech for both voice indices;
- offline generation works after model assets are installed;
- no raw text or audio is sent to a server by the local path;
- Android API 27, cancellation, storage removal/reinsert and low-memory handling pass;
- a human listening review accepts Egyptian pronunciation and naturalness;
- target-phone latency/memory/thermal measurements are recorded.

## References

- Egyptian model card and artifact list: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching
- Egyptian exporter: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/export_neural_onnx.py
- Egyptian symbol/token code: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/608ae27657690b44f18559a44f68b743e7c5604e/code/tiny_voca/text.py
- Frontend source map: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/tree/608ae27657690b44f18559a44f68b743e7c5604e/code/arz_frontend
