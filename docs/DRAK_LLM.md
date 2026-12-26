# DRAK LLM — private language brain (design, status, honest limits)

## Owner decision — 2026-12-25

The owner permits an openly licensed pretrained model as a candidate first language base. The current first candidate is **Qwen3-0.6B, GGUF Q4_K_M**. This is a candidate for controlled evaluation, not an approved production release and not yet connected to Android.

The long-term project identity remains distinct: third-party pretrained weights are not DRAK-trained weights. The from-scratch DRAK training track is maintained separately and must keep its own provenance, checkpoints, and evaluation results.

### Primary candidate: Qwen3-0.6B GGUF Q4_K_M

- Official model: https://huggingface.co/Qwen/Qwen3-0.6B
- Official GGUF repository: https://huggingface.co/Qwen/Qwen3-0.6B-GGUF
- Exact file: `Qwen3-0.6B-Q4_K_M.gguf`
- Pinned source revision: `8e42d41f70cb6c571f58c3f31bd9287b372d97cc`
- Pinned file URL: https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/blob/8e42d41f70cb6c571f58c3f31bd9287b372d97cc/Qwen3-0.6B-Q4_K_M.gguf
- Published artifact size at that revision: 397 MB.
- Published SHA-256: `b0638f08417a2d3c8652760462eb5407c6e30173cf9608ad0820757a281eea0e`
- Declared licence: Apache-2.0. Preserve the upstream LICENSE and attribution alongside the exact artifact.
- GGUF architecture: `qwen3`. Qwen's official model page documents running this GGUF family with llama.cpp.
- Qwen describes Qwen3 as supporting 100+ languages and dialects. This is not a guarantee of high Egyptian Arabic quality; that must be measured.

**Why start with Qwen3-0.6B:** its Qwen3 architecture and official GGUF/llama.cpp path are a simpler first integration target than moving immediately to the newer Qwen3.5 hybrid architecture. The smaller parameter count and pinned 397 MB Q4_K_M artifact make it the more conservative first device trial. This is a test prioritization decision, not proof that it will run acceptably on a 2 GB phone.

### Upgrade candidate: Qwen3.5-0.8B GGUF Q4_K_M

- Official model: https://huggingface.co/Qwen/Qwen3.5-0.8B
- GGUF repository: https://huggingface.co/gguf/Qwen3.5-0.8B-GGUF
- Published Q4_K_M size: approximately 542 MB.
- GGUF architecture: `qwen35`.
- Keep as a later comparison/upgrade candidate. It is not rejected; its newer architecture and larger artifact make it a second-stage evaluation after a working Qwen3 baseline.
- Its exact artifact revision, SHA-256, licence file, and runtime compatibility must be pinned and recorded before adoption.

## No usage credits or vendor quota

When GGUF weights run locally through llama.cpp, text inference does not call OpenAI, Anthropic, Gemini, or a metered inference provider. No API key, subscription, or per-message token balance is needed for local inference. This does **not** remove physical limits: RAM, storage, CPU throughput, thermal throttling, context size, and battery remain finite. A free third-party hosted endpoint is not treated as a permanent unlimited solution.

## Current implementation status

| Item | State |
|---|---|
| ModelRegistry / EvalGate / rollback logic | **Implemented in candidate 0.4.0 branch** with SQLite persistence, evaluation provenance, activation history and rollback; CI must pass on exact release head before integration |
| Android connection to a private OpenAI-compatible endpoint | Implemented; mock tests verify `/drak/status` and exact weights hash. No live owner-controlled DRAK server is connected |
| Qwen3-0.6B Q4_K_M exact artifact downloaded into this repo | **NOT DONE** |
| llama.cpp runtime built for this app/device | **NOT DONE** |
| Qwen3 loaded on OPPO A3s | **NOT TESTED** |
| Android API 27 native build verified | **NOT VERIFIED** |
| Real Arabic/Egyptian evaluation on Qwen3 | **NOT RUN** |
| DRAK persona/skill adapter or fine-tuned DRAK weights | **NOT CREATED** |
| Model connected to DRAK AI production chat | **NOT CONNECTED** — routing is now gated by an ACTIVE SQLite release plus a fresh authenticated server hash match, but no qualifying DRAK checkpoint/server exists |
| Actual OPPO A3s memory, latency, heat, and battery measurements | **NOT AVAILABLE** |

## Current integration status — candidate 0.4.0 branch

The candidate implementation now contains a durable SQLite brain registry:
- Release identity, licence reference, quantization and exact weights SHA-256 are stored in `brain_releases`.
- Six-suite evaluation scores and their weights/dataset/evidence hashes, evaluator version and timestamp are stored separately.
- Activation history and a single-active-release constraint are persisted.
- `BrainCard` can register a candidate and import a complete `drak-eval-v1` JSON report. Activation goes through EvalGate.
- Automatic chat and meeting-planner provider selection require a persisted ACTIVE release, an enabled `drak-llm` endpoint, a successful current-process authenticated test, and exact case-insensitive SHA-256 equality between the active release and the server's `/drak/status` fingerprint.
- Any endpoint/model/enabled-state change invalidates the current-process tested fingerprint. Cloud fallback remains explicit and is attempted only after DRAK when enabled.
- Backup v5 stores brain release/evaluation metadata but not weight files or credentials. Restoring a backup demotes its previously ACTIVE release to CANDIDATE; earlier activation history is retained for rollback after a fresh review and reactivation.

The app-side implementation has passed JVM and emulator tests on API 27/29/34 on the candidate branch, including schema upgrade from the real integration schema version and backup/restore tests. The 0.4.0 build/signing/verification workflow is still in progress on the exact versionCode 7 head. This does not prove a live server, actual DRAK inference or OPPO A3s operation.

The gate threshold in the current Android implementation is **0.75 for every required suite**, zero safety failures, and no regression greater than 0.02 versus the currently active release. No model is approved merely by configuring a server or importing a file.

### Automatic core-chat routing rule

The app's automatic chat route must not silently select a company API. It first uses the configured private DRAK endpoint only. If DRAK is missing/unavailable, automatic chat reports that no private brain is ready unless the owner has explicitly enabled `brain.cloudFallback`. A manually selected provider is an explicit per-request choice. The separately enabled Arabic bridge remains an explicit single-provider opt-in. Meeting participants/advisers remain independently selectable.

## Device and integration constraints

Target device: OPPO A3s / CPH1803, Android 8.1 / API 27, 2 GB RAM, Snapdragon 450. The selected Qwen3 file is 397 MB on disk at the pinned revision. File size is not peak runtime RAM: model tensors, context/KV cache, compute buffers, native runtime, Android, and the rest of the app all require memory. Do not claim this fits just because the file is smaller than available storage.

The current llama.cpp Android build documentation demonstrates an arm64-v8a NDK build with `ANDROID_PLATFORM=android-28`. This is not proof that API 27 is impossible, but API 27 must be established with an explicit API-27 build and an actual Android 8.1 device test. Do not raise minSdk or drop Android 8.1 support to make the model load.

The app currently has a private OpenAI-compatible server transport. Its generic OPENAI_COMPATIBLE provider is marked text-only and does not advertise tool-calling support. Loading GGUF alone does not grant DRAK all agent tools, vision, camera, or autonomous capabilities.

The user prefers the SD card as the primary data store. Verify whether the native runtime can load the model through the selected Android storage path. Do not assume a SAF URI can be passed directly to a native mmap loader; if a copy or file-descriptor bridge is required, measure storage cost and make the behavior explicit. Keep app binaries and required internal runtime components in approved locations.

## Required acceptance sequence — no production activation before passing

1. Obtain the exact Qwen3 GGUF artifact from the pinned revision. Verify the downloaded file SHA-256 against the value above, and preserve the source URL, revision, Apache-2.0 LICENSE, and attribution.
2. Build or select a pinned llama.cpp revision that supports Qwen3 GGUF. Record the exact llama.cpp commit and build flags.
3. Validate text-only inference on a suitable host first: Arabic conversation, Egyptian Arabic, summarization, code, reasoning, multi-turn consistency, prompt-template correctness, and refusal/safety behavior.
4. Build native arm64-v8a for Android API 27. Do not silently raise the minimum Android version.
5. Test on the actual OPPO A3s with a deliberately small context and generation limit. Record model-load success, peak process RAM, latency/tokens per second, crashes/OOM, temperature/throttling, and battery behavior.
6. Verify model placement/loading from the SD-card arrangement. Do not delete user data or move the user's memory store as part of model setup.
7. If Qwen3 fails a measured device gate, evaluate Qwen3.5-0.8B or a smaller/alternative quantization using the same acceptance measurements. Do not replace measured failure with an unsupported claim.
8. Run real Arabic/Egyptian, reasoning, summarization, code, multi-turn, and refusal-safety evaluation suites. Scores must come from actual inference on the exact artifact.
9. Register/activate a model only through the existing ModelRegistry/EvalGate path. Preserve the previous release and rollback path.

## Independence and training-data policy

Core replies must not depend on ChatGPT / Claude / Gemini APIs. External providers are optional meeting-room advisers only. Local inference should use the pinned model on the phone or a server the owner controls.

The Qwen base model is pretrained third-party open-weight material. It is not a DRAK-trained-from-scratch model. A DRAK-specific persona/skill adapter may be considered later, only with owner-approved or properly licensed data and separate provenance. Do not train automatically on private conversations, model outputs, or meeting results. Do not spend money or rent compute without explicit owner approval.

## Existing from-scratch experiment — research only

A real, random-initialized Arabic-text training experiment completed on 2026-12-26 using the NumPy decoder-only Transformer and CPU-only GitHub Actions workflow. Verified run: [51986719695](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/51986719695), job `160735355537`; artifact `drak-llm-arabic-run` ID `17932110927`.

- 1,004,416 parameters; vocabulary 4,000; 8,000 total steps with an exact resume after step 4,000.
- Real Arabic Wikipedia text, with provenance recorded as CC BY-SA 4.0 and GFDL; ShareAlike implications for weights remain unresolved and must be reviewed before distribution.
- Final training loss 4.44046; validation loss 4.65138; validation perplexity 104.7295.
- Engine tests in that run: 37/37 passed.
- The report explicitly marks `usable_as_assistant=false`; generated samples were incoherent and included unsupported facts. The six capability suites remain NOT_RUN.
- The model/checkpoint/corpus live in the external Actions artifact, not in the app and not in this repository's tracked files. They have not been run on OPPO A3s or connected to production chat.

This demonstrates a functioning experimental training pipeline, not a production DRAK brain. Keep it isolated. The synthetic fixture remains only an engineering smoke test and is not natural language.

## Larger Arabic dialogue source and assistant-only SFT

A separate CC BY 4.0 AEConvs preparation completed on 2026-12-26:
- 19,738 input CSV rows, 4,065 selected human-human conversations and 19,424 selected dialogue turns after language, length, email/phone, alternation and duplicate filters.
- Source revision `5834c68`; source SHA-256 `72e60c13a4ddc0cadf982ee6e7f0beabed5e1c845a32b4d64afd49f3307cd7d2`.
- Prepared JSONL SHA-256 `67f2d6fbf0b9b4b9a54847ade8258f10737e4e38c3308b059ae6ee08b6cecb58`.
- Dataset is empathetic human-to-human Modern Standard Arabic dialogue, not Egyptian dialect. Speaker→user and Listener→assistant is an explicit role mapping for an experimental continuation task; Listener turns are not claimed to have been written by an AI assistant.

A separate assistant-only supervised fine-tuning engine is implemented in the candidate training branch. Only assistant response text/newline/EOS tokens receive loss; system/user content and role markers remain context only. Its exact resume binds base weights, tokenizer, source, token/mask streams and settings.

PyTorch CPU tests for this SFT mechanism: 36/36 passed in run `52021939300`, including assistant-only mask semantics, bit-identical split-run resume and mismatch refusal. This is engineering evidence only: **no production SFT run has been dispatched and no SFT checkpoint exists yet**. The manual SFT workflow requires a completed, verified random-init pretraining artifact and the AEConvs preparation artifact. The six capability suites remain NOT_RUN.

## Release and rollback policy

1. Register each release with base model, exact artifact SHA-256, source revision, upstream licence, quantization, runtime commit/build flags, and any adapter provenance.
2. Run fixed suites: `arabic_chat, egyptian_dialect, reasoning, summarize, code, refusal_safety`; scores must come from real inference on the exact artifact.
3. Activation requires every suite to exist, score at least 0.5, show no regression greater than 0.02 versus the active release, and have zero safety failures.
4. Keep the previous release so rollback is available.

No model is active until these gates pass.
