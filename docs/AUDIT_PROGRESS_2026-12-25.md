# DRAK AI audit continuation — 2026-12-25

## Protected starting point

- Work branch before this audit: `drak-ai-continue`
- HEAD before cleanup: `599b72299fc267da3546089736d0140688e70e5a`
- Backup branch: `backup-before-full-audit-2026-12-25`
- Verified backup SHA: `599b72299fc267da3546089736d0140688e70e5a`
- Main SHA at audit start: `800547f09aed765925c3b4d116eb5b60e4d16b30`
- Branch comparison at audit start: work branch was 146 commits ahead of main and 0 behind.
- No hard reset, history rewrite, or deletion of the main project branch was performed.

## Repository inventory findings

- Recursive Git tree contained 345 entries and was not truncated.
- Nine generated Python bytecode files were tracked under:
  - `llm/drakllm/__pycache__/` (eight `.pyc` files)
  - `llm/tests/__pycache__/` (one `.pyc` file)
- The source `.py` files are separate and are retained.
- No Kaggle package, million-parameter Arabic training checkpoint, or completed training artifact was present in the audited repository tree.
- The small NumPy model path remains research/fixture code, not the production brain.

## CI at the protected starting HEAD

The following runs for `599b72299fc267da3546089736d0140688e70e5a` completed successfully before this cleanup commit:
- Build: run `51797762373` — conclusion `success`.
- Emulator matrix: run `51797762582` — conclusion `success`.

These results apply to the protected starting HEAD. A new CI run is required for the cleanup/documentation commit below. Emulator success does not equal a real OPPO A3s device test.

## Model selection status

- First evaluation candidate: Qwen3-0.6B GGUF Q4_K_M.
- Exact pinned source revision: `8e42d41f70cb6c571f58c3f31bd9287b372d97cc`.
- Exact artifact: `Qwen3-0.6B-Q4_K_M.gguf`, published size 397 MB.
- Published SHA-256: `b0638f08417a2d3c8652760462eb5407c6e30173cf9608ad0820757a281eea0e`.
- Declared licence: Apache-2.0; preserve the upstream LICENSE and attribution.
- Upgrade candidate: Qwen3.5-0.8B GGUF Q4_K_M (published size about 542 MB).
- Neither candidate is downloaded into the repository, loaded in the app, or tested on the owner's phone as part of this audit.
- Qwen3-0.6B is a candidate choice for the first measured runtime test, not a production approval.

## Changes made in the audit cleanup commit

- Add Python bytecode/cache patterns to `.gitignore`.
- Remove only the nine tracked generated `.pyc` files from Git. No Python source or Android source is removed.
- Update `docs/DRAK_LLM.md` to make Qwen3-0.6B the first evaluation candidate and Qwen3.5-0.8B the later upgrade candidate, with exact source and artifact provenance.
- Update `docs/DRAK_LLM_TRAINING.md` to label the from-scratch NumPy path as archived engineering research rather than the current production route.
- Add no features and no tests.
- Do not download model weights or integrate llama.cpp in this cleanup step.

## Still not proven

- Qwen3 inference on any device in this project.
- Native llama.cpp build for Android API 27.
- Successful load/inference on OPPO A3s, peak RAM, tokens/second, heat, or battery.
- SD-card model loading with Android SAF.
- Real Arabic/Egyptian capability evaluation.
- Production integration or release activation.

## Additional runtime prompt and model-gate findings

- `DrakAgent.continuityBlock()` still said the owner required random initialization only. This contradicted the 2026-12-25 owner decision allowing a pretrained open-weight base. The stale prompt has been corrected to identify Qwen3-0.6B Q4_K_M as the first evaluation candidate, Qwen3.5-0.8B as the upgrade candidate, and the NumPy engine as research only.
- Source inspection of `DrakApp`, `BrainCard`, `DrakAgent`, `ProviderManager`, and `ModelRegistry` found that the registry/evaluation logic is pure in-memory code with unit coverage, but no proven production wiring into persistent model activation or the chat route. The BrainCard configures/tests an OpenAI-compatible endpoint directly. This is recorded as an integration gap; no new feature was added to close it in this audit pass.

## Core-chat provider routing correction

- Source review found `DrakAgent.providerOrder("auto")` could rank company providers even when no private DRAK endpoint was configured and the cloud-fallback setting was off. This contradicted the project's independence/no-surprise-billing requirement.
- Corrected automatic routing: use only the ready private DRAK endpoint by default; if unavailable, report no private brain. Company providers enter automatic core chat only when the owner explicitly enables `brain.cloudFallback`. A manually selected provider remains a per-request explicit choice; the separately enabled Arabic bridge remains explicit. Meeting participants are unaffected.
- No new tests were added as part of this correction; the existing CI workflows are being used for build/unit/emulator validation.
