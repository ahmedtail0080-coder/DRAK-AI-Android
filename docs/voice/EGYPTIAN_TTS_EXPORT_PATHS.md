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

The newer Egyptian model card says its acoustic model is the one from the older `oddadmix/tiny-voca-egyptian-code-switching` model, while the older Tiny-Voca architecture uses a source-filter waveform synthesizer. The base Tiny-Voca project by `n4ze3m` publishes an ONNX exporter for a **complete one-utterance source-filter synthesis graph**.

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

This is much closer to an Android-ready full inference graph than the standalone neural vocoder. However, **compatibility with the Egyptian checkpoint is not yet proven**. The exporter must match the checkpoint architecture/config, speaker mapping, phoneme inventory and frontend fingerprint. Do not assume that an English ONNX model can speak Egyptian merely because its graph exports successfully.

The source-filter path is described by the project as potentially more buzzy/robotic than the newer neural generator. Therefore treat it as a feasibility/quality comparator, not an automatic replacement for Path A.

Upstream references:
- Tiny-Voca model architecture: https://github.com/n4ze3m/tiny-voca/blob/main/docs/model.md
- Tiny-Voca full ONNX exporter: https://github.com/n4ze3m/tiny-voca/blob/main/src/tiny_voca/export.py
- Tiny-Voca inference/export instructions: https://github.com/n4ze3m/tiny-voca
- Egyptian model card: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching

## Recommended next technical experiment

Run an offline CPU export/compatibility experiment **outside the Android app**:

1. Obtain the immutable revision of the older Egyptian source-filter checkpoint and its exact frontend/config. Do not substitute the newer neural checkpoint.
2. Pin the matching `n4ze3m/tiny-voca` source revision and install the Python export dependencies in an isolated build environment.
3. Load the Egyptian source-filter checkpoint using the upstream exporter. Fail early with a clear report if config, architecture, frontend fingerprint, vocabulary, speaker list or state-dict keys do not match.
4. Export a test ONNX graph and inspect its real input/output names, types, dynamic axes and required opset. Do not assume the English artifact can be reused unchanged.
5. Compare ONNX and PyTorch outputs for the 30 utterances in `EGYPTIAN_TTS_TEST_CORPUS.md`, for both voices. Use deterministic noise or the exporter's external-noise verification mode so parity can be measured sample-by-sample.
6. Listen to all outputs. The older source-filter model is only viable if its Egyptian pronunciation and voice quality are acceptable; otherwise continue with Path A.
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

**Current conclusion:** Path A remains the intended quality target. Path B is the first full-graph export feasibility experiment and may provide a smaller interim engine only if actual Egyptian listening tests pass. Neither path is integrated or validated on the phone yet.
