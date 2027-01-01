# Egyptian TTS — pinned asset manifest

**Updated:** 2027-01-01  
**Purpose:** Reproducible source identity and expected integrity metadata for the official Egyptian neural TTS assets.

## Model source

- Repository: `oddadmix/tiny-voca-neural-egyptian-code-switching`
- Pinned revision: `608ae27657690b44f18559a44f68b743e7c5604e`
- Checkpoint architecture: `tiny-voca-neural`
- Sample rate: 24,000 Hz
- Hop: 256 samples
- Vocabulary size: 84
- Maximum tokens in config: 512
- Maximum frames in config: 3,000
- Speakers in checkpoint order: `arzcs_male` (ONNX index 0), `arzcs_female` (ONNX index 1)
- Frontend version: `arzcs-1`
- ONNX exporter commit shown in the file history: `715ae05`

## Asset records

| Asset | Approximate size | Immutable source URL | Integrity/status |
|---|---:|---|---|
| `tiny-voca-neural-egyptian-fp32.onnx` | 27.3 MB | `https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/resolve/608ae27657690b44f18559a44f68b743e7c5604e/tiny-voca-neural-egyptian-fp32.onnx` | **Owner-uploaded file SHA-256 independently matched:** `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64`; size `27,285,164` bytes |
| `tiny-voca-neural-egyptian-code-switching.pt` | about 23 MB | `https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/resolve/608ae27657690b44f18559a44f68b743e7c5604e/tiny-voca-neural-egyptian-code-switching.pt` | Published SHA-256: `a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344`; Xet hash: `26ff0df96c81713a90d5a0f10652b7e880eb2c4206ade48b2bd98d64f7b615fe`; CI byte verification and strict load pending |
| `espeak-ng-arz.tar.gz` | about 54.1 MB compressed | Same repository/revision | Source acquisition is automated in CI; GPL-3.0; not packaged in this step |
| `code/arz_frontend/**` | source modules | Same repository/revision | Exact source snapshot acquisition is automated in CI |
| `code/dizione/**` and `phonemizer/**` | source + data | Same repository/revision | Exact source snapshot acquisition is automated in CI; review CMUdict's separate license notice |

## Download and install requirements

1. Download only from the immutable revision URL above, never `main`.
2. Stream bytes to a temporary file; enforce the expected maximum size and available-storage check.
3. Compute SHA-256 locally while downloading. Compare with the expected ONNX digest before finalizing.
4. Rename atomically only after successful digest match; never load a partial file.
5. Store in app-private model storage by default. Allow a user-selected SAF folder on SD where supported; use app-private fallback if the card is absent or not writable.
6. Keep model, eSpeak data, frontend tables and manifest in one versioned bundle so an ONNX graph cannot accidentally pair with a mismatched frontend.
7. Expose explicit progress, retry, delete-model and integrity-failure states. Do not silently continue with a corrupt or mismatched model.

## Required runtime graph contract

- Inputs: `tokens: int64[1,N]`, `stress: int64[1,N]`, `voice: int64[1]`, `speed: float32[1]`.
- Outputs: `audio: float32[1,samples]`, `durations: int64[1,N]`.
- ONNX opset: 17.
- Text frontend is not included in the ONNX file. The 84-symbol IDs and stress vector must be produced by the matching `arzcs-1` frontend before inference.
- The ONNX graph is an acoustic-model-plus-neural-generator graph, not a standalone vocoder and not a raw-text endpoint.

## Verification boundary

The uploaded ONNX file's size and SHA-256 are verified. A read-only Protobuf metadata inspection was also recorded in the handoff, but this is not an ONNX Runtime session-open result, model inference, or audio test. Those remain required on a network-enabled CI runner. The Python frontend, Cairene eSpeak source, and Dizione source are not yet part of the Android app.


## ONNX Runtime execution smoke

A native ONNX Runtime 1.21.0 C API smoke test was executed against the owner's exact uploaded model after SHA-256 verification. It opened a CPU session and successfully ran the synthetic input IDs \`[BOS, /b/, /a/, EOS]\` for both speaker IDs:

- Male voice 0: float32 waveform \`[1, 12,288]\` (0.512 s at 24 kHz), finite samples.
- Female voice 1: float32 waveform \`[1, 7,936]\` (about 0.331 s at 24 kHz), finite samples.
- Both runs returned int64 duration tensors with shape \`[1, 4]\`.

This is proof that the uploaded acoustic ONNX graph can execute and produce waveform tensors. It is **not** a natural-language Egyptian speech test: the phones are a synthetic smoke sequence, not IPA generated from an Egyptian sentence. The CI workflow now repeats the same two-voice smoke using Python ONNX Runtime 1.20.1 and records \`INFERENCE_SMOKE.json\`.


## PyTorch checkpoint acquisition and verification

The official model repository file listing confirms that the PyTorch checkpoint exists; it was omitted from the previous CI source artifact because `fetch_reference_source.py` intentionally downloads source/configuration only. Its publisher-listed SHA-256 and Xet hash are recorded above.

The new `fetch_checkpoint.py` is pinned to the same immutable repository revision and checks the actual downloaded bytes before atomically creating a CI workspace file. The new CI job then runs the official `tiny_voca_neural.load(..., check_frontend=True)` path, checks the strict state-dict and parameter count, and compares PyTorch outputs with the separately SHA-verified ONNX graph using the same phoneme IDs for both voices.

The checkpoint must remain outside Git and Android assets. A one-day CI artifact is used only for the verification handoff. No training or Android integration is performed by this job.
