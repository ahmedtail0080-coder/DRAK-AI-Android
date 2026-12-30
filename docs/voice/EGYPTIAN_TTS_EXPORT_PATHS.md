# Egyptian TTS — export path decision record

**Status:** Technical assessment only; no model export has been run and no APK runtime dependency has been added.  
**Target:** Android 8.1 / API 27, OPPO A3s / Snapdragon 450 / 2 GB RAM.

## Why there are two candidate paths

The selected Egyptian model family has an older source-filter implementation and a newer neural-vocoder implementation.

### Path A — newer neural Egyptian model (quality-first)

Model: [oddadmix/tiny-voca-neural-egyptian-code-switching](https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching)

- The model card describes 5,731,159 parameters, two voices, an Egyptian frontend, and an architecture made of a text/acoustic predictor plus a neural waveform generator.
- The neural ONNX exporter merged into the model repository exports `NeuralVocoder` + the ConvNeXt/Vocos generator. Its exported 27.3 MB graph is not a raw-text TTS model.
- Remaining work: export the text/acoustic predictor and guarantee that its mel/features, pitch/harmonic inputs and timing are exactly compatible with the neural vocoder. Then validate the full chain against the Python reference.

This remains the preferred final-quality candidate, provided the full mobile path can be exported and performs well on the target phone.

### Path B — older Egyptian source-filter model (complete-graph feasibility check)

The newer Egyptian model card says its acoustic model is the one from the older `oddadmix/tiny-voca-egyptian-code-switching` model, while the older Tiny-Voca architecture uses a source-filter waveform synthesizer. The base Tiny-Voca project by `n4ze3m` publishes an ONNX exporter for a **complete one-utterance source-filter synthesis graph for its own English model**. A later source audit found that this exporter is not directly compatible with the Egyptian checkpoint.

The upstream export contract is explicitly:

| Input | Shape / type | Meaning |
|---|---|---|
| `tokens` | int64 [1, N] | Phoneme IDs, including edge tokens |
| `stress` | int64 [1, N] | Stress IDs |
| `voice` | int64 [1] | Index into the checkpoint's speaker list |
| `speed` | float32 [1] | Speaking-rate control |
| `pitch_shift` | float32 [1] | Log-F0 shift |
| `pitch_range` | float32 [1] | Pitch movement scale |

Outputs:

| Output | Shape / type | Meaning |
|---|---|---|
| `audio` | float32 [1, samples] | Synthesized waveform |
| `durations` | int64 [1, N] | Frames per token |

This describes the upstream graph contract only. The inspected upstream source at commit `e9965de36e9e869b2b25746736dfbfbc4cf47a79` uses 76 English symbols, English eSpeak/Dizione frontend identity, and `F2`/`M2` voices. The Egyptian model uses 84 symbols, an `arz_frontend` and `arzcs_female`/`arzcs_male`. Upstream `Config` rejects a different vocabulary length, `infer.load_model()` checks the stored frontend fingerprint and then loads weights with `strict=True`. Therefore the unmodified English checkpoint loader/exporter is **not a drop-in Egyptian exporter**. Port/adapt the export graph to the Egyptian repository's own Tiny-Voca fork and its exact checkpoint/config; do not change the symbol count as a shortcut.

The source-filter path is described by the project as potentially more buzzy/robotic than the newer neural generator. Therefore treat it as a feasibility/quality comparator, not an automatic replacement for Path A.

Upstream references:
- Tiny-Voca model architecture: https://github.com/n4ze3m/tiny-voca/blob/main/docs/model.md
- Tiny-Voca full ONNX exporter: https://github.com/n4ze3m/tiny-voca/blob/main/src/tiny_voca/export.py
- Tiny-Voca inference/export instructions: https://github.com/n4ze3m/tiny-voca
- Egyptian model card: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching

## Recommended next technical experiment

Run an offline CPU export/compatibility experiment **outside the Android app**:

1. Obtain the immutable revision and file manifest of the older Egyptian source-filter checkpoint and its exact frontend/config. Do not substitute the newer neural checkpoint.
2. Inspect the Egyptian repository's bundled `code/tiny_voca/` source, 84-symbol inventory, speaker IDs and frontend fingerprint. Pin the English upstream reference at `n4ze3m/tiny-voca@e9965de36e9e869b2b25746736dfbfbc4cf47a79`.
3. Instantiate the Egyptian model using its own source classes and verify checkpoint keys/config/frontend. Do not call the unmodified English `load_model()` on Egyptian weights.
4. Adapt the upstream `Exportable` waveform graph to the Egyptian model classes; export a test ONNX and inspect real input/output names, types, dynamic axes and required opset.
5. Compare ONNX and Egyptian PyTorch outputs for the 30 utterances, for both voices, using deterministic noise or an equivalent parity method.
6. Listen to all outputs and compare with the neural model. The older source-filter model is viable only if Egyptian pronunciation and voice quality are acceptable; otherwise continue with Path A.
7. Only after the graph and quality pass should the Android branch add ONNX Runtime and the Kotlin frontend/runtime adapter.

## Android runtime considerations

- Microsoft publishes the Android ONNX Runtime AAR as `com.microsoft.onnxruntime:onnxruntime-android`; pin a specific tested version, never `latest.release`.
- Start with CPU execution and one inference thread on the OPPO A3s. Test NNAPI separately: the current ONNX Runtime docs state that NNAPI requires Android 8.1 or higher, and recommend Android 9+ for best performance. Do not assume Snapdragon 450 gets a speedup.
- The app's current `minSdk` is 27 and must remain unchanged.
- Use the existing Storage Access Framework model folder selected by the user, with checksum verification and app-private fallback. ORT must receive a valid model path or in-memory bytes; do not pass a SAF content URI as if it were a filesystem path.
- Keep model loading lazy and release ORT sessions/options/environment appropriately.

## Decision gate

Do not choose Path B merely because it exports. Compare both candidate pipelines on:
- Egyptian listening quality and intelligibility;
- end-to-end text-to-audio completeness;
- model + runtime size;
- cold start and warm inference on ARM64;
- peak memory and thermal stability on the OPPO A3s;
- offline operation after assets have been installed;
- licensing and source-distribution obligations.

**Current conclusion:** Path A remains the intended quality target. Path B is a source-code adaptation/export experiment, not a direct use of the English exporter. Neither path is integrated or validated on the phone yet. See `EGYPTIAN_TTS_EXPORT_COMPATIBILITY_AUDIT.md` for the exact incompatibilities.
