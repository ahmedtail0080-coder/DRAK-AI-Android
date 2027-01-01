# DRAK Egyptian TTS Python parity patch

This bundle contains the Python frontend mirror, guarded dataset adapter, regression tests, compatibility wrapper, README addendum, updated readiness report, and a checkpoint/training follow-up for the next Claude session.

## Apply to the repository

Target repository: `ahmedtail0080-coder/DRAK-AI-Android`
Target branch: `work/egyptian-tts-end-to-end-2026-12-31`
Expected base HEAD when this bundle was prepared: `d07fdf770a13a5ca65012a6c30f47cd8a8518849`.

1. Confirm the branch still points to the expected base. If it moved, inspect and rebase these changes; do not force-push.
2. Copy the six files under `tools/egyptian_tts/` over their matching paths in the repository. The two `test_*.py` files are new; the other files replace their previous implementation.
3. Copy the readiness report to `docs/voice/`.
4. Append `tools/egyptian_tts/README_ADDENDUM.md` to the existing `tools/egyptian_tts/README.md`; do not replace the existing README with the addendum.
5. Run the full repository command:

   `python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py' -v`

6. Confirm the stage golden tests load the repository's 30-case fixture, the IPA test loads all 48 vectors / 1,080 phones, and the owner fixture parity test runs rather than skips.
7. Confirm the `dataset_adapter` tests run against the repository's real `dataset_manifest.py` and `dataset_wav.py`, not local stubs.
8. Push normally with a lease / fast-forward only and inspect the new Actions run. Do not merge PR #30 and do not touch `main`.

## Scope and safety

- No Android / Kotlin source or ONNX model is changed.
- This is not a G2P engine: Arabic text-to-IPA remains the pinned external `arz` step.
- This is not a training loop. The adapter only emits checked model-input metadata and tokens.
- No audio, model weights, movie dialogue, credentials or consent documents are included.
- The training gate remains restricted to `human_recording`. Film dialogue is not admitted by this patch; it needs a distinct rights/provenance class and legal review first.
