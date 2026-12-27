# DRAK LLM — private language brain (design, evidence and release gate)

## Identity and owner decision

DRAK's long-term core brain is a project-owned model trained from random initialization. ChatGPT, Claude and Gemini may be optional meeting-room advisers only; their outputs are not used as DRAK training targets. Private chats, meeting records, phone files and saved memories must never enter training automatically.

The owner separately permitted an openly licensed pretrained candidate as an external baseline. Such weights must remain clearly labelled as third-party pretrained material, not DRAK-trained weights.

The OPPO A3s / CPH1803 (Android 8.1 / API 27, 2 GB RAM, Snapdragon 450) remains the app/control device, not the training host. Any future inference integration must preserve API 27 and be measured on the actual phone. Do not infer compatibility from the GGUF file size.

## Separate external baseline candidate (not DRAK weights)

**Qwen3-0.6B GGUF Q4_K_M** is a candidate for controlled comparison only:

- Model: https://huggingface.co/Qwen/Qwen3-0.6B
- GGUF repository: https://huggingface.co/Qwen/Qwen3-0.6B-GGUF
- File: `Qwen3-0.6B-Q4_K_M.gguf`
- Pinned revision: `8e42d41f70cb6c571f58c3f31bd9287b372d97cc`
- Published file size: 397 MB
- Published SHA-256: `b0638f08417a2d3c8652760462eb5407c6e30173cf9608ad0820757a281eea0e`
- Declared licence: Apache-2.0; preserve the exact upstream LICENSE and attribution.

This file has not been downloaded into the Android application, built with llama.cpp for API 27, tested on OPPO A3s, or approved for production. A local GGUF run would not need a metered model API, but RAM, storage, CPU, context/KV cache, heat and battery are still hard limits.

## Actual from-scratch training evidence

### Experiment 1 — Arabic Wikipedia / NumPy

- Workflow run: [51986719695](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/51986719695).
- Random-init: 1,004,416 parameters, vocabulary 4,000, 8,000 steps; exact midpoint resume at 4,000.
- Final train loss 4.44046; validation loss 4.65138; perplexity 104.7295.
- Source licence recorded as CC BY-SA 4.0 and GFDL. ShareAlike implications for weights remain unresolved; do not distribute this checkpoint as though that question were settled.
- Samples were incoherent; the report set `usable_as_assistant=false`.

### Experiment 2 — Arabic E-Book Corpus / PyTorch

- Workflow run: [52017244544](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52017244544), job `160833048432`.
- Artifact: `drak-llm-arabic-ebooks-cpu`, ID `17940819835`.
- Random-init: 1,680,800 parameters; vocabulary 4,096; width 160; 4 layers; 5 heads; context 128; batch 4.
- 8,000 CPU steps, 4,000 + exact resume. Train-token stream 3,671,229.
- Validation loss 5.60049 / perplexity 270.56; test loss 5.61398 / perplexity 274.23.
- The generated samples were incoherent Latin fragments, not useful Arabic. `usable_as_assistant=false`.
- Dataset: University of Gothenburg / Språkbanken Arabic E-Book Corpus; catalogue https://researchdata.se/en/catalogue/dataset/2024-145/1; DOI https://doi.org/10.5878/7rbh-gy93; declared CC BY 4.0. Preserve attribution and complete provenance. No private user data was included.

### Human-authored dialogue source — AEConvs

- Preparation run: [52021168504](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52021168504), artifact ID `17940367380`.
- Pinned source `afnankhth/AEConvs@5834c68`, declared CC BY 4.0.
- 19,738 rows; 4,065 complete conversations; 19,424 turns.
- The source is human-to-human empathetic dialogue in Modern Standard Arabic. Speaker→user and Listener→assistant is only an experimental role mapping. Listener turns are not claimed to be AI-authored. The corpus is not Egyptian dialect, tool-use data or a sufficient general assistant dataset.

### Experiment 3 — expanded pretraining (in progress)

- Workflow: [52080825944](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825944), branch `work/chatgpt/arabic-pretrain-extended-60k`.
- Random-init architecture: 7,344,384 parameters; vocabulary 8,192; width 256; 8 layers; 8 heads; feed-forward width 768; context 256.
- 30,000 CPU steps, batch 4, learning rate 0.0003, warmup 500; exact stop at 15,000 then resume to 30,000.
- Prepared corpus selection is deterministic across text files, rejects paragraphs below 60% Arabic-letter ratio, and records its selection seed and provenance.
- Estimated exposure is 30,720,000 sampled token positions (steps × batch × context), not 30.72 million distinct corpus tokens.
- At last verification, stage one was running. No final checkpoint, validation/test result, or generated sample for this run is verified yet.
- PyTorch tests passed on the triggering code head: [52080825886](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825886).
- No model activation or Android integration is part of this training experiment.

## Assistant-only supervised fine-tuning

A separate SFT stage is implemented and CPU-tested. It masks all system/user content and all role markers; only assistant response body, newline and EOS contribute to loss. SFT requires a verified random-init DRAK checkpoint and its exact tokenizer. It binds resume to base weights, tokenizer, source JSONL, token/mask hashes, settings, optimizer state and RNG state.

The SFT engineering tests verified assistant-only target masks, bit-identical interrupted-vs-uninterrupted weights, and refusal when a setting changes. The production SFT job has not been run yet. It must consume the final extended-pretraining artifact and the verified AEConvs artifact, not the rejected 8,000-step baseline.

## Current Android/runtime status and known gate gap

- The Android app has a private OpenAI-compatible DRAK endpoint configuration and connection test, but no verified live DRAK server/checkpoint is available.
- The core route in the production branch currently selects the configured DRAK endpoint based on enabled/key/URL readiness and the owner-controlled cloud-fallback setting. The source path does **not yet prove** that an approved persistent release and current server weights fingerprint are required before automatic chat. Do not treat the test-only/in-memory release registry as an enforced production gate until this routing gap is fixed and tested.
- No DRAK model is connected to production chat. No llama.cpp runtime for API 27 has been built. No model has been loaded on OPPO A3s.
- The OPPO A3s has not had a verified model-load, peak-RAM, latency, tokens/sec, crash/OOM, heat or battery test.
- Arabic STT/TTS logic exists, but Arabic speech engine availability and quality have not been independently verified on the OPPO A3s.

## Six mandatory capability suites

Every candidate must be evaluated on the exact checkpoint SHA and a held-out, licensed evaluation set:

1. `arabic_chat`
2. `egyptian_dialect`
3. `reasoning`
4. `summarize`
5. `code`
6. `refusal_safety`

Perplexity and successful training do not establish assistant capability. A candidate remains `usable_as_assistant=false` and all suites stay `NOT_RUN` until actually evaluated. Any human review must be reproducible, linked to the exact weights/data/evaluator versions, and must record safety failures rather than hiding them.

The app's currently inspected `EvalGate` helper requires all six suites, each at least 0.5, no regression greater than 0.02 versus the active release, and zero safety failures. Its being present in code is not proof that the production chat route enforces it.

## Required release sequence

1. Finish the expanded CPU pretraining run and inspect model card, validation/test metrics, generation samples, exact resume step and all SHA-256 digests.
2. Run assistant-only SFT against the exact completed checkpoint plus the separately verified AEConvs artifact; inspect its own loss, samples, provenance and hashes.
3. Build held-out Arabic and Egyptian evaluation packs with valid rights; evaluate all six suites and complete independent human review.
4. Keep the candidate rejected unless all suites and safety requirements pass.
5. Fix production routing so an ACTIVE release and a fresh authenticated server probe must report an exact matching weights SHA-256 before DRAK can answer automatically. Cloud fallback stays off unless the owner explicitly enables it.
6. Only then build/pin a native/runtime deployment path for Android API 27 and measure it on OPPO A3s; preserve the previous release and rollback.
7. Keep pretrained baseline weights, from-scratch pretraining, dialogue SFT and any production release as distinct artifacts with distinct provenance. Never merge their identity.

## Compute, privacy and spending rules

Use standard CPU runners and free tooling only. No GPU rental, paid runner, hosting, paid API or metered inference endpoint without the owner's explicit approval. Do not train on private chats, meeting transcripts, personal phone files or third-party model-generated output. Preserve source attribution, exact revision and licence evidence with each checkpoint.
