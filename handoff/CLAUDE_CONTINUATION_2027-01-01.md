# DRAK Egyptian TTS continuation handoff — 2027-01-01

Repository: ahmedtail0080-coder/DRAK-AI-Android
Branch: work/egyptian-tts-end-to-end-2026-12-31
Pull request: #30 (draft; do not merge without Ahmed's explicit approval)
Observed PR head before this handoff: f3d4ee4bb6a208e688d0c349f15d75aa323ecb72

## Current verified state
- Existing PR #30 is open and draft, not merged.
- Existing branch contains the prior end-to-end TTS work and CI workflows.
- The prior patch archive is 84,652 bytes; SHA-256:
  5c8e5c135e1a9f9ec34e8b18f9ab128ca2b476db599c605847d2d6376f272bfb
- Patch archive files include frontend_parity.py, dataset_adapter.py, their tests,
  golden_ipa_to_onnx.py, test_golden_stress.py, training-readiness docs and validation instructions.
- These patch files were not all confirmed present on this branch at handoff creation.
- Existing branch already has golden_ipa_to_onnx.py, test_golden_stress.py and
  docs/voice/EGYPTIAN_TRAINING_READINESS_2027-01-01.md; compare before replacing.
- A prior check found missing paths: frontend_parity.py, dataset_adapter.py,
  test_frontend_parity.py, test_dataset_adapter.py, README_ADDENDUM.md,
  TRAINING_CHECKPOINT_FOLLOWUP.md, APPLY_AND_VALIDATE.md, SHA256SUMS.txt.

## Required next actions
1. Obtain the exact patch archive from Ahmed's ChatGPT conversation attachment:
   drak_tts_python_parity_patch.zip. Verify the SHA-256 above before extracting.
2. Read APPLY_AND_VALIDATE.md first. Compare each patch file against this branch;
   do not overwrite unrelated work.
3. Integrate the frontend parity module and dataset adapter only after reviewing imports
   and existing validators. Run tests against the real repository Kotlin source,
   dataset_manifest.py and dataset_wav.py. Stub-only tests are not acceptable evidence.
4. Run the full relevant Python test suite and Kotlin-oracle differential checks.
5. Verify the pinned upstream source and investigate the missing training checkpoint.
   Do not invent weights, infer a checkpoint exists, or claim model training occurred.
6. Preserve consent/licence/provenance gates. Synthetic speech must not become training data.
7. Commit and push verified changes to this branch. Report exact commit SHA, commands,
   pass/fail/skip counts, and any blockers.
8. Do not change main or drak-ai-continue. Do not merge PR #30 without Ahmed's approval.

## Known model limitation
Pinned upstream source previously inspected:
oddadmix/tiny-voca-neural-egyptian-code-switching
revision: 608ae27657690b44f18559a44f68b743e7c5604e
Expected missing checkpoint filename:
tiny-voca-neural-egyptian-code-switching.pt
Pinned ONNX SHA-256:
f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64

A prior source-fetch CI job did not contain a PyTorch checkpoint. ONNX smoke inference
is not evidence of checkpoint availability, model training, or natural Egyptian sentence quality.

## CI blocker
A previous workflow failed its RELEASE arm64 API 27 install/upgrade job because the
runner could not install an Android emulator package. That means release arm64 install
was NOT tested. Keep this as a blocker; do not describe the overall workflow as fully green.
