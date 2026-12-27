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
| ModelRegistry / EvalGate / rollback helper | JVM-tested; production chat route does not yet enforce an ACTIVE release + matching live weights fingerprint |
| Private DRAK endpoint | Endpoint configuration and diagnostic path implemented; test success proves a server response, not DRAK model quality or approval |
| Random-init Arabic weights | Two real CPU research runs completed; both generated incoherent samples and remain `usable_as_assistant=false` |
| Expanded 30,000-step Arabic pretraining | In progress on isolated branch `work/chatgpt/arabic-pretrain-extended-60k`; no final metrics verified yet |
| Assistant-only AEConvs SFT | Engine/mask/resume tests pass; production SFT run not yet completed |
| Qwen3-0.6B Q4_K_M | External baseline candidate only; not downloaded, integrated or tested on OPPO |
| llama.cpp/API 27 native runtime | NOT BUILT / NOT TESTED |
| Model loaded on OPPO A3s | NOT TESTED |
| Real Arabic/Egyptian capability suites | NOT RUN on an accepted checkpoint |
| Actual OPPO A3s RAM, latency, heat and battery measurements | NOT AVAILABLE |

## Confirmed integration gap from source inspection

The current `ModelRegistry` and `BrainStatusResolver` are pure logic helpers. The inspected runtime wiring (`DrakApp`), chat/UI path (`DrakAgent`, `BrainCard`), and provider manager configure/test a private OpenAI-compatible endpoint directly; these paths do not show a persistent registry + real-inference EvalGate activation check. Treat the registry gate as **not production-wired** until a call-site and persistence audit proves otherwise and the gate actually blocks unapproved model routing. Do not describe the app as enforcing the model release gate today.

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

## Real from-scratch training experiments — research only

### Arabic Wikipedia / NumPy reference run

Workflow [51986719695](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/51986719695), job `160735355537`; artifact `drak-llm-arabic-run` ID `17932110927`.

- Random-init 1,004,416 parameters, vocabulary 4,000, 8,000 steps with exact resume at 4,000.
- Source: Arabic Wikipedia dump prefix, CC BY-SA 4.0 and GFDL. ShareAlike implications for weights remain unresolved.
- Final train loss 4.44046; validation loss 4.65138; validation perplexity 104.7295.
- Samples were incoherent; `usable_as_assistant=false`.

### Arabic E-Book Corpus / PyTorch baseline

Workflow [52017244544](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52017244544), artifact ID `17940819835`.

- Random-init 1,680,800 parameters; vocabulary 4,096; 8,000 exact-resumed CPU steps.
- Validation loss 5.60049 / perplexity 270.56; test loss 5.61398 / perplexity 274.23.
- Samples were incoherent Latin fragments; `usable_as_assistant=false`.
- Dataset: University of Gothenburg Arabic E-Book Corpus, declared CC BY 4.0. Preserve full attribution/provenance.

### Arabic human-human dialogue

AEConvs preparation workflow [52021168504](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52021168504), artifact ID `17940367380`: 4,065 complete MSA conversations / 19,424 turns. Declared CC BY 4.0. Speaker→user / Listener→assistant is an experimental role mapping only; listener turns are not AI-authored and the source is not Egyptian dialect.

### Expanded pretraining (in progress)

Workflow [52080825944](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825944), isolated branch `work/chatgpt/arabic-pretrain-extended-60k`.

- Random-init 7,344,384-parameter model; vocabulary 8,192; width 256; eight layers; context 256.
- 30,000 CPU steps, batch 4, exact stop at 15,000 and resume.
- At the last check, stage one was running. Final model card, validation/test metrics, samples and checkpoint hashes are not yet verified.
- PyTorch CPU test workflow [52080825886](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825886) passed.

None of these results is an accepted production brain. Keep all research checkpoints isolated, retain their source licences and hashes, and do not activate weights from a completed training run alone.

## Release and rollback policy

1. Register each release with base model, exact artifact SHA-256, source revision, upstream licence, quantization, runtime commit/build flags, and any adapter provenance.
2. Run fixed suites: `arabic_chat, egyptian_dialect, reasoning, summarize, code, refusal_safety`; scores must come from real inference on the exact artifact.
3. Activation requires every suite to exist, score at least 0.5, show no regression greater than 0.02 versus the active release, and have zero safety failures.
4. Keep the previous release so rollback is available.

No model is active until these gates pass.
