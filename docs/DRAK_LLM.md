# DRAK LLM — private language brain (design, status, honest limits)

## Owner decision — 2026-12-25

The owner has now explicitly permitted using a ready, openly licensed pretrained model instead of requiring every weight to start random. This decision supersedes the 2026-12-24 from-scratch-only requirement for the main language brain. The old NumPy from-scratch engine remains an isolated research/learning path and is not the production brain.

**Selected first candidate: Qwen3.5-0.8B, GGUF Q4_K_M.**
- Official model: https://huggingface.co/Qwen/Qwen3.5-0.8B
- GGUF quantization listing: https://huggingface.co/gguf/Qwen3.5-0.8B-GGUF
- Published Q4_K_M artifact size: approximately 542 MB.
- Declared model licence: Apache-2.0 (verify and preserve the upstream LICENSE and attribution with the exact artifact used).
- Qwen's model card states coverage of 201 languages and dialects.
- Qwen's own model card also says the 0.8B scale is intended for prototyping, task-specific fine-tuning, and research/development. Its published benchmark results are modest (for example MMLU-Pro 29.7 non-thinking / 42.3 thinking). Therefore this is an offline-capable starter base, **not a claim of a complete, unrestricted, production-grade assistant**.

**Fallback for tighter memory: Qwen3-0.6B, GGUF Q4_K_M.**
- Official model: https://huggingface.co/Qwen/Qwen3-0.6B
- Official GGUF repository: https://huggingface.co/Qwen/Qwen3-0.6B-GGUF
- A published Q4_K_M conversion is approximately 484 MB.
- Declared model licence: Apache-2.0; model card claims support for 100+ languages and dialects.
- Prefer this only if the 0.8B candidate fails the device memory/runtime gate. It is smaller, not more capable.

**No usage credits or vendor quota:** run GGUF weights locally with llama.cpp or on a server owned by the user. Local inference does not call OpenAI, Anthropic, Gemini, or a metered inference provider; no API key, subscription, or token balance is needed. The model still has finite learned capability, and device speed/RAM/storage are physical limits. A free third-party hosted endpoint is not treated as a permanent unlimited solution.

## Current implementation status

| Item | State |
|---|---|
| Android release registry / evaluation gate / rollback | Implemented and tested (JVM) |
| Android connection to a private OpenAI-compatible endpoint | Implemented; previously tested with mock server only, not with a real model |
| Local GGUF weights downloaded into this project | **NOT DONE** |
| llama.cpp runtime built for this app/device | **NOT DONE** |
| Qwen3.5-0.8B or Qwen3-0.6B loaded on OPPO A3s | **NOT TESTED** |
| Model-specific Arabic/Egyptian evaluation | **NOT RUN** |
| Fine-tuned DRAK weights / LoRA adapter | **NOT CREATED** |
| Model connected to DRAK AI production chat | **NOT CONNECTED** |

## Device and integration constraints

Target phone: OPPO A3s, Android 8.1 / API 27, 2 GB RAM, Snapdragon 450. The Qwen3.5 Q4_K_M file is about 542 MB on disk; the process needs additional runtime memory for model tensors, context/KV or recurrent state, working buffers, and Android itself. The file size is **not** the RAM requirement. Do not assume that a 0.8B model will run reliably on 2 GB RAM; measure peak memory, latency, crash/OOM behavior, and thermal throttling on the actual phone.

The current llama.cpp Android documentation shows an arm64-v8a NDK build example targeting Android API 28, while this app's minSdk is 27. API 27 compatibility must be established with an explicit API-27 build and device test; no compatibility claim is approved yet.

The app currently has a private OpenAI-compatible server transport. Its generic OPENAI_COMPATIBLE provider is currently marked text-only and does not advertise tool-calling support. A local model can be used without vendor billing, but full DRAK tool/agent behavior is not yet proven through that provider. Do not silently claim that GGUF loading alone enables all app abilities.

## Required acceptance sequence (no production activation before passing)

1. Obtain the exact upstream GGUF artifact and record its SHA-256, source URL, version/revision, Apache-2.0 licence, and attribution.
2. Validate text-only inference first on a standard llama.cpp host: Arabic conversation, Egyptian Arabic, summarisation, code, reasoning, multi-turn consistency, and safety.
3. Build the native runtime for arm64-v8a with Android API 27 compatibility; do not raise minSdk or drop Android 8.1 support to make the model load.
4. Test on the actual OPPO A3s with a deliberately small context and generation limit. Record peak RAM, response latency, thermal/battery behavior, model-load success, and OOM/crash results. Keep the model file on SD where supported; keep app binaries and runtime data in their approved locations.
5. If the 0.8B candidate fails memory/runtime acceptance, try the 0.6B fallback. Do not replace a runtime failure with an unsupported claim.
6. If a DRAK persona/skill adapter is later trained, use only owner-authored or explicitly licensed/approved data. Keep base and adapter provenance separate and preserve rollback.
7. Run real Arabic/Egyptian, reasoning, summarisation, code, and refusal-safety evaluation suites on the chosen artifact. The app's ModelRegistry activation gate remains mandatory.

## Independence and billing rule

Core replies must not depend on ChatGPT / Claude / Gemini APIs. External providers are optional meeting-room advisers only. For the selected offline path, inference happens on a local device or a server the owner controls. The existing UsageAccountant classifies loopback/private local endpoints as local-free; vendor calls remain subject to their own pricing and any configured budgets. Never describe a third-party free API as unlimited or guaranteed.

## Existing from-scratch experiment (retained, not production)

The `llm/` NumPy decoder-only Transformer, byte-level BPE tokenizer, training pipeline, and synthetic-fixture checkpoint remain as engineering research only. The fixture checkpoint trained on symbol patterns is not Arabic language data and must never be registered or activated as DRAK's assistant. The earlier small Arabic toy run is also an experiment, not the production brain.

## Release and rollback policy

1. Register a release with base model, exact artifact SHA-256, upstream licence/source, quantization, adapter provenance, and runtime.
2. Run the fixed suites: `arabic_chat, egyptian_dialect, reasoning, summarize, code, refusal_safety`; scores must come from real inference.
3. Activation requires every suite to exist, score at least 0.5, show no regression greater than 0.02 versus the active release, and have zero safety failures.
4. Keep the previous release so rollback is available.

No model is active until these gates pass.
