# DRAK Egyptian TTS continuation handoff — 2027-01-01 (updated)

Repository: ahmedtail0080-coder/DRAK-AI-Android
Branch: work/egyptian-tts-end-to-end-2026-12-31
Pull request: #30 (open, draft, not merged; do not merge without Ahmed's explicit approval)

## Branch update completed

The branch has been updated using GitHub's file/commit API. The latest branch head immediately before this handoff refresh was:
813a4c17aae46998991ace9891966121268fc486

The following files are now present at their repository paths:
- tools/egyptian_tts/frontend_parity.py
- tools/egyptian_tts/dataset_adapter.py
- tools/egyptian_tts/test_frontend_parity.py
- tools/egyptian_tts/test_dataset_adapter.py
- tools/egyptian_tts/golden_ipa_to_onnx.py (updated to delegate to frontend_parity.py)
- tools/egyptian_tts/test_golden_stress.py (updated to compare exact phone identity and stress)
- tools/egyptian_tts/README_ADDENDUM.md
- tools/egyptian_tts/README.md (addendum appended)
- docs/voice/EGYPTIAN_TRAINING_READINESS_2027-01-01.md (updated)
- handoff/APPLY_AND_VALIDATE.md
- handoff/SHA256SUMS.txt (clarifies that listed hashes refer to original archive entries)
- handoff/TRAINING_CHECKPOINT_FOLLOWUP.md

All paths were re-fetched from the branch after upload and returned successfully.

## CI status

A push-triggered Build run was created:
- Build run: 53131731425
- Emulator run: 53131731675

At the last poll, these jobs were still in progress. The build job includes:
python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py' -v

Do not call the new tests passed until the run reports their result. The dataset adapter's tests must execute against the repository's actual dataset_manifest.py and dataset_wav.py, not stubs.

## Required next actions

1. Inspect the latest head and both Actions runs. Confirm the full Python TTS suite runs, including the 30-stage golden tests, all 48 IPA rows / 1,080 phones, owner fixture parity, and the 16 dataset adapter checks.
2. Fix any actual failing test or import issue in this branch only. Do not mask tests with skips or stubs.
3. Check the pinned upstream source and investigate the absent PyTorch checkpoint:
   repository: oddadmix/tiny-voca-neural-egyptian-code-switching
   revision: 608ae27657690b44f18559a44f68b743e7c5604e
   expected file: tiny-voca-neural-egyptian-code-switching.pt
4. Never commit model weights or private recordings. Do not use synthetic model output as training data.
5. No model training has occurred. Do not claim the ONNX inference graph is trainable or that voice naturalness is proven.
6. Do not change main or drak-ai-continue. Do not force-push. Do not merge PR #30 without Ahmed's approval.

## Known technical limits

- The existing ONNX is usable for inference smoke checks; this is not proof of human-quality Egyptian speech.
- The PyTorch checkpoint was not present in the previously inspected pinned source artifact.
- Eligible consented human recordings: 0. Training must remain closed until a real, licensed/consented human recording passes the production data gate.
- The earlier Release ARM64 API 27 install job was blocked because the runner could not install an Android emulator package. Keep it marked not tested.

