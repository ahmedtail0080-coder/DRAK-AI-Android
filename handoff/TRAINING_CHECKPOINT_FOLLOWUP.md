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
