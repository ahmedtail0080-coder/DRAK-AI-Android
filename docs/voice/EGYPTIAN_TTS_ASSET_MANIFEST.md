# Egyptian TTS — pinned asset manifest

**Purpose:** Reproducible source identity and expected integrity metadata for the official Egyptian neural TTS assets.  
**Manifest status:** Metadata only. The ONNX download was not completed in this work session, so its SHA-256 below is the publisher's repository metadata value, not a locally recomputed digest.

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

| Asset | Approximate size | Immutable source URL | Expected integrity |
|---|---:|---|---|
| `tiny-voca-neural-egyptian-fp32.onnx` | 27.3 MB | `https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/resolve/608ae27657690b44f18559a44f68b743e7c5604e/tiny-voca-neural-egyptian-fp32.onnx` | SHA-256: `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64` |
| `tiny-voca-neural-egyptian-code-switching.pt` | about 23 MB | Same repository/revision | Not recorded yet; do not download as a production dependency unless a Python reference tool is needed |
| `espeak-ng-arz.tar.gz` | 54.1 MB compressed | Same repository/revision | Not recorded yet; source is GPL-3.0 and must be reviewed before packaging |
| `code/arz_frontend/**` | source modules | Same repository/revision | Pin whole-revision commit; verify per-file hashes when producing the Android source bundle |
| `code/dizione/**` and `phonemizer/**` | source + data | Same repository/revision | Pin whole-revision commit; include CMUdict's separate license notice |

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

## Integrity source

The ONNX file page reports the SHA-256 above and says the Xet object is approximately 27.3 MB. The local download attempt in the current engineering session failed before bytes were obtained, so no locally computed checksum or ONNX Runtime smoke test is claimed.

Source: https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/blob/main/tiny-voca-neural-egyptian-fp32.onnx
