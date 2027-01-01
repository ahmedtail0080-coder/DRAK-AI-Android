# First audible render from the pinned Egyptian ONNX model (2027-01-02)

Base: `27404bf`. No Android change. No training. No owner voice. No paid service.

## What was done
- `tools/egyptian_tts/render_reference_samples.py` renders the two verified reference sentences (OWN01, OWN02)
  with the pinned model, using the fixture's verified token IDs and stress IDs. No G2P runs in this step.
- Voices: checkpoint IDs 0 (male) and 1 (female). Output: 24 kHz mono 16-bit WAV, no effects.
- Manifest: `docs/voice/samples/REFERENCE_RENDER_MANIFEST_2027-01-02.json` (hashes, sizes, measurements).
  WAV files are delivered to the user, not committed (size policy).
- Tests: `test_render_reference_samples.py`, 5 tests; model test runs with `DRAK_ONNX_MODEL` set (passed).

## Model
- File: `tiny-voca-neural-egyptian-fp32.onnx`, 27,285,164 bytes, SHA-256 `f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64` (matches the pinned hash).
- Source: HF `oddadmix/tiny-voca-neural-egyptian-code-switching`, revision `608ae27657690b44f18559a44f68b743e7c5604e`.
- Licence: **not verified**. Searches did not return the model's licence terms, and HF is not reachable from this session.

## Measurements (automatic only, not a listening review)
| render | duration s | peak dBFS | clipped | longest internal pause s |
|---|---|---|---|---|
| OWN01 male | 8.683 | -10.44 | 0 | 0.64 |
| OWN01 female | 8.864 | -9.08 | 0 | 0.68 |
| OWN02 male | 6.432 | -8.83 | 0 | 0.70 |
| OWN02 female | 6.571 | -8.61 | 0 | 0.70 |
All values are finite. Internal pauses of 0.6–0.7 s may be intended phrase breaks or artefacts. Only listening can tell.

## Sources checked for training data (none admitted)
- NileTTS: search returned a synthetic-data paper (LLM-to-Speech) and community XTTS model pages. No verified human-speech dataset licence. Synthetic output is ineligible.
- Labari: search returned only LDC catalogue entries (CALLHOME / CALLFRIEND Egyptian Arabic). These are licensed, paid corpora. Not purchased; needs owner approval and licence review.
- Masri 100h: unchanged from `handoff/CORRECTION_SOURCE_AND_SPEAKER_2027-01-02.md`. Not usable for training until its licence and speaker rights are verified.

## Training decision
- Not started. The gate is closed: 0 of 9 batch-1 clips are eligible (unknown provenance, unattributed speaker, no transcript, no licence).
- The pinned checkpoint has no verified training entry point for the custom NeuralVocoder. Inference works; trainability is unproven.

## Not verified
- Pronunciation, prosody, naturalness and Egyptian accuracy of the renders (no listening by me).
- Owner-independent "Dahrooga" identity: the renders use the model's own checkpoint voices.
- Android integration: not attempted. The current app route already uses this model on device; no change made here.
