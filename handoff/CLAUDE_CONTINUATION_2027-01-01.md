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



## Latest continuation update — pinned PyTorch checkpoint verification

Latest known branch head: `cb9e56f7ec96dc0d903b2f6cbc825aa2514a69f5`.
PR #30 remains Draft / open / not merged.

The earlier source artifact omitted the .pt checkpoint because the source downloader's allow-list excludes model weights. The model repository does publish the checkpoint at the pinned revision. Publisher metadata:
- file: `tiny-voca-neural-egyptian-code-switching.pt`
- repository: `oddadmix/tiny-voca-neural-egyptian-code-switching`
- revision: `608ae27657690b44f18559a44f68b743e7c5604e`
- SHA-256: `a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344`
- Xet hash: `26ff0df96c81713a90d5a0f10652b7e880eb2c4206ade48b2bd98d64f7b615fe`
- published size: about 23 MB; license Apache-2.0. The eSpeak fork remains a separate GPL-3.0 component.

New files added:
- `tools/egyptian_tts/fetch_checkpoint.py`: exact pinned download and SHA-256/size/atomic-copy gate.
- `tools/egyptian_tts/test_fetch_checkpoint.py`: six stdlib tests for digest, size, revision, no-overwrite and failure paths.
- `tools/egyptian_tts/verify_checkpoint.py`: official strict loader plus same-token PyTorch-vs-ONNX checks for both voices using Arabic and code-switch text.
- New workflow job: `egyptian-pytorch-checkpoint`, requiring the pinned source and ONNX artifacts. It builds the exact eSpeak frontend, downloads the checkpoint, calls `tvn.load(..., check_frontend=True)`, checks 5,731,159 parameters and performs the numerical parity check. The weight file is uploaded only as a one-day Actions artifact; never commit it.

CI triggered for this update:
- Build run: 53133170596
- Emulator run: 53133170590

At handoff update time, the Build run was queued and the Emulator run had started. Do not claim the checkpoint download, strict load, or PyTorch/ONNX parity has passed until the new `egyptian-pytorch-checkpoint` job reports success. The previous full Python suite passed 167 tests, 0 failures, 1 skip; the new downloader tests should increase that total by six.

No training has been performed. There are still zero eligible human-recording examples, so overfit/fine-tuning remains blocked. Do not use synthetic model outputs as new training data. Do not modify `main`, `drak-ai-continue`, or merge PR #30 without Ahmed's explicit approval.

## Latest verified continuation state — 2027-01-01 (supersedes earlier pending-checkpoint notes)

Code commit verified by CI: `af4e10ab80f9cc5b8663dbb98407643d5d2d9968`. The readiness report was refreshed in a later docs-only commit. PR #30 remains open, Draft, and unmerged. Do not merge, change its base, or modify `main` / `drak-ai-continue`.

### Confirmed CI results

GitHub Actions run [53195028119](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/53195028119) finished with overall conclusion `failure` only because the separate Release arm64-v8a API 27 install job failed its runner preflight: the hosted ARM64 runner had no Android `emulator` package. The emulator never launched, so Release ARM64 install/upgrade is **not tested**. Do not report this as an app crash.

All other jobs completed successfully:
- TTS Python suite: 174 tests, zero failures, one optional skip (`DRAK_ONNX_MODEL` not set for the real-model graph-summary test).
- Android unit tests: 542 total, 540 passed, zero failed, two skipped across 71 suites. Lint, 41 LLM tests, dependency audit and unsigned Release compile passed.
- Pinned Egyptian PyTorch checkpoint: 23,005,283 bytes downloaded; SHA-256 `a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344`; official strict loader and frontend fingerprint passed; 5,731,159 parameters; four PyTorch/ONNX same-token comparisons passed for both voices, with exactly equal durations and SNR 101.194–105.987 dB.
- Android synthesis/playback tests: API 27, 29 and 34 each completed 10 tests, zero failures and zero skips. API 27 ran the waveform assertions in app-private storage (no exported WAV because its MediaStore Downloads API is unavailable); API 29/34 exported CI-only WAV samples. These files are synthetic model output, not human recordings.
- x86_64 API 27 debug smoke passed. eSpeak JNI arm64-v8a build and separate companion APK build passed.

The short-retention checkpoint artifact was `egyptian-pytorch-checkpoint-verified`, ID `18423213756`, retention one day. The weights were not committed to Git. The strict loader/parity step is now **passed**; the old note saying to wait for that job is superseded.

### Android integration status — do not overstate it

The branch connects `ReplySpeaker` to `EgyptianVoiceRoute` and `EgyptianTtsEngine`. The local route requires the same-signature, separately installed eSpeak companion and an externally stored, verified ONNX model. `EgyptianModelStore` keeps the runtime model outside the APK and can mirror a verified copy to the selected SD folder.

The Android speech pipeline currently supports Arabic runs only. It explicitly rejects English runs because full Dizione is not yet wired. `DizioneUnknownWordG2P.kt` is only the spelling-to-CMU unknown-word model; it does not supply the full lexicon, normalization, abbreviation, morphology, homograph, phrase or CMU-to-IPA pipeline. The current Android synthesis path selects the male checkpoint voice. This pretrained model has not been fine-tuned to the owner's voice.

The Android CI audio test synthesizes the OWN01 text through the separate eSpeak process and the ONNX model. Its checks cover non-silence, finite/clipping/sample-rate/length/peak/RMS conditions and AudioTrack completion. This is not a native human listening review and does not prove naturalness. It is not a recording of the owner.

### Training gate and next work

Eligible consented human recordings: **0**. Preserve originals and consent/rights material privately; never commit audio or personal voice manifests to Git or CI artifacts. The owner's stated intention to record is not a completed consent/licence. Do not train on synthetic output.

Next work, in order:
1. Finish full Arabic sentence-level post-processing and G2P parity for arbitrary text.
2. Implement and test the complete English Dizione path before allowing code-switched Android speech.
3. Intake the owner's real recordings privately; verify transcripts against audio, consent/licence, speaker attribution, WAV validation and real dataset-gate acceptance.
4. Find and prove a training recipe/objective compatible with the exact custom NeuralVocoder checkpoint. Strict loading and inference parity do not prove trainability.
5. Only after data and training gates pass, run a bounded CPU overfit experiment. No GPU, paid service or external ASR without approval.
6. Test install, latency, memory, thermals, and speech playback on the physical OPPO A3s (Android 8.1/API 27, arm64). Emulator success is not a device test. Review GPL-3.0 eSpeak companion distribution before production delivery.

No training, optimizer step, CPU overfit, human listening score, owner voice clone or OPPO A3s test has occurred.


### Dizione Android data staging added — 2027-01-01

A checksum-verifying packager and six unit tests were added:
- `tools/egyptian_tts/package_dizione_android_assets.py`
- `tools/egyptian_tts/test_package_dizione_android_assets.py`

The packager verifies the pinned source identity and every selected source file against both `SOURCE_MANIFEST.json` and `SHA256SUMS.txt`, checks the expected 124,926-entry lexicon and 458,682-parameter unknown-word G2P contract, retains Dizione/CMUdict/homograph notices, writes a deterministic ZIP, then reopens it and verifies CRC, inventory and per-file hashes. The six tests pass locally.

Workflow `drakai-build.yml` now builds and publishes `dizione-english-runtime-assets` from the pinned reference source. This is a data-only staging package (lexicon, aligner, weights and rule tables); it contains no Python runtime or Kotlin phonemizer. It does **not** enable Android English speech. The new GitHub Actions run on commit `8bd5b42c8570c2c6dc2255dd112b2e4b4aed7e2c` is still running; do not call the CI artifact verified until that run publishes it successfully.

