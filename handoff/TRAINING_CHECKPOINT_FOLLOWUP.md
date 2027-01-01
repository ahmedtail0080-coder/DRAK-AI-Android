# DRAK Egyptian TTS — checkpoint and training follow-up for Claude

Continue from the current branch only after applying and validating the Python parity patch.

## Repository state to verify first

- Repository: \`ahmedtail0080-coder/DRAK-AI-Android\`
- Branch: \`work/egyptian-tts-end-to-end-2026-12-31\`
- Expected base at this handoff: \`d07fdf770a13a5ca65012a6c30f47cd8a8518849\`
- Do not touch \`main\`, merge PR #30, or force-push.
- Check the branch SHA before applying. If it has advanced, inspect/rebase normally.

## Apply and validate the attached patch

Follow \`APPLY_AND_VALIDATE.md\`. In the real repository, run the full command:

\`\`\`bash
python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py' -v
\`\`\`

The isolated scratch validation reached 41/41 passing tests, including all 30 text-frontend golden vectors, all 48 IPA vectors (1,080 phones), and OWN01/OWN02 owner token/stress fixtures. However, the scratch workspace used lightweight stubs for \`dataset_manifest.py\` and \`dataset_wav.py\`; the 16 adapter tests therefore still require a full integration run against the repository's actual implementations. Do not report full integration until that run passes.

## Important new finding: the model checkpoint is not in the source artifact

The successful CI source artifact \`18394194421\` was downloaded and inspected. It contains 89 files of pinned source/configuration (about 56 MB), including:

- \`code/tiny_voca_neural.py\`
- \`code/tiny_voca/model.py\`, \`config.py\`, \`infer.py\`
- \`code/arz_frontend/\`
- \`code/dizione/\` and \`phonemizer/\`
- \`config.json\`
- \`espeak-ng-arz.tar.gz\`

It contains **no** \`.pt\`, \`.pth\`, \`.ckpt\`, \`.safetensors\`, or ONNX checkpoint. The upstream README names the missing file:

\`tiny-voca-neural-egyptian-code-switching.pt\`

The pinned revision is:

\`608ae27657690b44f18559a44f68b743e7c5604e\`

The existing \`tools/egyptian_tts/fetch_reference_source.py\` allow-list is source-only and excludes the \`.pt\` file. Do not mistake successful source retrieval for checkpoint retrieval.

## Next execution steps

1. Add a separate, explicit checkpoint downloader for the exact repository/revision/filename above, or add a separately controlled checkpoint mode to the existing fetcher. It must fail closed on revision drift, missing file, HTTP/auth error, excessive size, or digest mismatch.
2. Determine the exact checkpoint file size and SHA-256 from the downloaded bytes. Record both with the immutable repo/revision. Do not guess a digest from an LFS pointer or a README.
3. Never commit the checkpoint into Git. Download it only in a dedicated CI job and publish it as a short-retention Actions artifact (for example, one day) accessible only to the repository's authorized workflow context. Avoid public or indefinite artifact retention.
4. Install a pinned CPU PyTorch version in that job. Set the exact pinned frontend paths/environment first (\`ARZ_ESPEAK_ROOT\`, \`DIZIONE_DATA\`), then run the official \`tvn.load(checkpoint, device="cpu", check_frontend=True)\` so its strict state-dict and frontend fingerprint checks execute.
5. Record the loaded checkpoint's architecture, format version, configuration, generator configuration, duration calibration, state-dict key count, and total parameter count. Expected model parameter count in the source \`config.json\` is 5,731,159; treat any mismatch as a hard failure requiring explanation.
6. Compare PyTorch and the already-pinned ONNX model using identical token IDs, stress IDs, voice IDs and speed values from protected owner fixtures, for both male and female voices. Check exact duration outputs where applicable, finite audio, sample rate/length, maximum absolute error and RMSE. Do not use text-to-IPA conversion in this comparison; feed identical phoneme IDs to both model paths.
7. Inspect whether the exact Egyptian neural-vocoder training objective/recipe is actually available. The separate public \`n4ze3m/tiny-voca\` repository has a generic training pipeline, but it must not be assumed compatible with the custom \`NeuralVocoder\` checkpoint or its generator stages. The Egyptian source artifact itself did not contain a training entry point. Identify and pin any extra training source before integrating it.
8. A CPU gradient smoke test has already been performed outside the repository using random placeholder tokens/durations: the reconstructed model had 5,731,159 parameters and finite gradients through encoder, duration predictor and neural generator. This is **not** checkpoint loading, an optimizer step, data training, or proof of quality. Do not repeat it as if it were a training milestone.
9. Do not start an overfit or fine-tuning experiment until at least one fully rights-cleared, transcript-verified training audio item passes the real repository gate and the feature/annotation tensors are produced by the approved pipeline. Synthetic model output remains ineligible. Film dialogue needs its own licensed-media provenance class and rights review; never label it \`human_recording\`.
10. After all tests pass, commit the patch and checkpoint-verification tooling on the same work branch, push fast-forward only, inspect the new CI run and report exact test counts and artifact identifiers. Leave \`main\` and PR #30 untouched.

## Evidence boundaries

- CI \`d07fdf7\`: build/unit/lint/TTS reference/G2P/ONNX Android smoke/APK verification succeeded. x86_64 API 27 debug smoke succeeded. The only failed job was Release ARM64 install/upgrade, blocked before emulator boot because the runner could not install an Android \`emulator\` package (\`ARM64_EMULATOR_BLOCKED\`). This is a runner limitation; the Release ARM64 install was not tested.
- PyTorch 2.10.0+cpu on the continuation sandbox passed the architecture-only gradient smoke test. It did not load the absent checkpoint.
- No training was performed. No eligible project recordings or cleared film-dialogue clips exist. Do not raise the training-readiness score merely because gradient propagation works on dummy inputs.


## Correction and checkpoint discovery — 2027-01-01

The earlier 89-file CI source artifact did not contain a checkpoint because
`fetch_reference_source.py` intentionally used a source-only allow-list. That did **not**
mean the model repository lacked a checkpoint. The official Hugging Face file listing now
confirms that the checkpoint is published at the pinned model repository:

- Repository: `oddadmix/tiny-voca-neural-egyptian-code-switching`
- Immutable revision used by the project: `608ae27657690b44f18559a44f68b743e7c5604e`
- File: `tiny-voca-neural-egyptian-code-switching.pt`
- Publisher-listed SHA-256: `a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344`
- Xet object hash: `26ff0df96c81713a90d5a0f10652b7e880eb2c4206ade48b2bd98d64f7b615fe`
- Published size: about 23 MB
- Published license for checkpoint/Python model: Apache-2.0. The bundled eSpeak fork is separately GPL-3.0.

The byte digest is currently publisher metadata; the new CI fetch step must verify the actual downloaded bytes against it before the checkpoint is considered acquired.

## New verification implementation on this branch

- `tools/egyptian_tts/fetch_checkpoint.py`: downloads only the pinned repository/revision/file; checks a 1–64 MiB size bound, SHA-256 and atomic copy; refuses to overwrite existing output.
- `tools/egyptian_tts/test_fetch_checkpoint.py`: unit tests for the pin, hash, size, missing-file, network-failure and no-overwrite rules.
- `tools/egyptian_tts/verify_checkpoint.py`: calls the official `tvn.load(..., device="cpu", check_frontend=True)`, checks strict state-dict loading through the upstream loader, architecture, speaker order and 5,731,159 parameters, then compares real Egyptian and code-switched phonemized inputs against the pinned ONNX graph for both voices.
- New CI job `egyptian-pytorch-checkpoint`: installs pinned CPU dependencies, builds the pinned eSpeak frontend, performs the strict load and PyTorch/ONNX parity check, then uploads the checkpoint plus report as a one-day Actions artifact. The weights are never committed to Git.

Do not claim this new job passed until its Actions result is complete. It is a verification/inference step only; it does not perform training or activate the model in Android.

## Current full-suite evidence (before the new checkpoint job)

On commit `26a5b2a7cd0423eed779423245f1e5536bcab2b2`, GitHub Actions ran the repository-wide TTS Python command:
`python3 -m unittest discover -s tools/egyptian_tts -p 'test_*.py' -v`

Result: **167 tests, 0 failures, 1 skipped**. The skip is the optional real-model structural test which requires `DRAK_ONNX_MODEL` to point at a local ONNX file. All 16 dataset-adapter tests passed using the actual `dataset_manifest.py` and `dataset_wav.py` modules from the repository. The 30 frontend-stage vectors, all 48 IPA vectors / 1,080 phones, and owner fixture parity passed.

The main build, lint, TTS reference-source, Dizione parity, ONNX Android API 27 inference, eSpeak JNI/companion builds, and Android API 27/29/34 instrumented runs passed. The separate Release arm64 install/upgrade job remained blocked because that runner could not install an Android emulator package; the Release arm64 install was not tested. The x86_64 debug smoke job was cancelled by workflow concurrency and is not a pass.

## Final verification update — 2027-01-01

The previous pending-checkpoint section above is now superseded. The dedicated CI job completed successfully on code commit `af4e10ab80f9cc5b8663dbb98407643d5d2d9968`, run [53195028119](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/53195028119).

- Exact checkpoint: `oddadmix/tiny-voca-neural-egyptian-code-switching`, revision `608ae27657690b44f18559a44f68b743e7c5604e`.
- Actual downloaded file size: **23,005,283 bytes**.
- SHA-256 matched: `a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344`.
- Official upstream strict loader with `check_frontend=True` passed; loaded architecture `tiny-voca-neural`, 5,731,159 parameters, both expected speaker IDs.
- PyTorch/ONNX parity passed for four comparisons (two Egyptian/code-switch inputs × two voices): exact duration equality, finite/non-silent waveforms, maximum absolute errors below `8.7e-6`, SNR 101.194–105.987 dB.
- Verified checkpoint was uploaded only as one-day Actions artifact ID `18423213756`; no weight file was committed to Git.

The complete repository Python TTS suite on the same run passed **174 tests, 0 failures, 1 optional skip**. Android instrumentation synthesis/playback also passed 10/10 tests on each of API 27, 29 and 34. The separate Release arm64 install/upgrade job did not run because the hosted ARM64 runner lacked the Android emulator package. The x86_64 API 27 debug smoke succeeded.

### What this result does and does not prove

It proves the real pinned checkpoint can be fetched, verified, strictly loaded in PyTorch and numerically matched to the pinned ONNX inference graph. It does **not** prove that the custom model has a compatible training recipe, that any owner recordings have entered the eligible dataset, that the model speaks like the owner, or that the voice sounds natural. The checkpoint is pretrained and has not been fine-tuned.

### Correct next blocker

Do not spend effort on re-fetching/re-verifying the checkpoint unless its revision changes. The blockers are now:
1. Full Arabic sentence-level frontend/post-processing parity.
2. Complete English Dizione-to-IPA pipeline in Android; the portable Dizione implementation currently covers the unknown-word spelling-to-CMU network only, while the Android speech pipeline explicitly rejects English runs.
3. Private owner-recording intake with completed consent/licence, verified transcripts, speaker attribution and passing real dataset validation. Eligible rows remain **0**.
4. Identify and prove a training objective/entry point compatible with this exact NeuralVocoder. Do not assume the generic Tiny-Voca trainer is compatible.
5. Only after those gates, bounded CPU training feasibility, followed by listening/native Egyptian evaluation and physical OPPO A3s/API 27 testing.

No raw owner audio, personal recording manifests, checkpoint weights, GPU or paid compute may be added to Git or CI artifacts without explicit owner authorization. PR #30 remains Draft; do not merge or alter base branches.

