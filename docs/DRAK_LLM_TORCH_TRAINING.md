# DRAK LLM — from-scratch PyTorch training path

## Purpose and model identity

The DRAK track trains a decoder-only Transformer from random initialization. It does not load Qwen, Llama, Gemma, ChatGPT, Claude, Gemini, or any other pretrained weights, and it must not train on third-party model outputs. The optional Qwen3-0.6B GGUF candidate is a separate, explicitly labelled external baseline; it is not DRAK-trained.

The OPPO A3s is the app/control device, not a model-training host. This training workflow uses a GitHub-hosted CPU runner, has a bounded corpus/step budget, and does not rent GPU/hosting or create a paid API bill.

## First licensed source: Arabic E-Book Corpus

The current pipeline uses the University of Gothenburg / Språkbanken Arabic E-Book Corpus distributed through the Swedish National Data Service.

- Dataset catalogue: https://researchdata.se/en/catalogue/dataset/2024-145/1
- DOI: https://doi.org/10.5878/7rbh-gy93
- Plain-text archive: https://api.researchdata.se/dataset/2024-145/1/file/data/corpus-txt.zip
- Declared licence: Creative Commons Attribution 4.0 International (CC BY 4.0).
- Catalogue size: 1,745 books and approximately 80.5 million words.
- The training preparation downloads the official text archive, ignores metadata and HTML files, normalizes paragraph boundaries, removes duplicate paragraphs, and writes a bounded UTF-8 sample (default 20 MB).
- The provenance report records the source URL, DOI, license evidence, archive SHA-256, cleaned-corpus SHA-256, selected text members, and preparation timestamp. Keep these records with every checkpoint.

CC BY 4.0 requires attribution and preservation of notices. The use of this dataset does not prove all legal questions about model weights are settled; keep attribution and the exact source record with the artifact. No private phone content, chat history, meeting transcript, or personal files are included.

### Sources deliberately not used

- The 2026 Arabic E-Book corpus is chosen instead of the earlier Arabic Wikipedia experiment because the latter was recorded as CC BY-SA 4.0 and GFDL and the ShareAlike implications for model weights remain unresolved.
- `fr3on/egyptian-dialogue` advertises CC BY 4.0 and contains 4,322 Egyptian Arabic–English subtitle pairs, but its own card says that the source is TV-series subtitles. The underlying rights for those subtitles are not proven by the repository card alone; this project does not include them until chain-of-rights evidence is supplied.
- ArSyra instruction/chat datasets are CC BY-NC-SA 4.0, and the public pages show only a small preview while the full corpus is commercially licensed. They are not part of this training run.
- ShawarmaChats contains generated dialogue from Gemini and GPT evaluators and is marked CC BY-SA 4.0 from Wikipedia-derived data. It is excluded from DRAK weights because it incorporates third-party model outputs and carries ShareAlike conditions.

## Current training implementation

`llm/drakllm/torch_engine.py` implements:
- Random-init decoder-only Transformer (RMSNorm, rotary causal attention, MLP blocks, tied embeddings).
- Project-trained byte-BPE tokenizer with reserved system/user/assistant markers.
- Streaming token files from approved UTF-8 sources.
- Deterministic train/validation/test splits.
- AdamW, warmup + cosine schedule, gradient clipping, periodic evaluation and atomic best-checkpoint writes.
- Exact resume of model weights, AdamW moments, NumPy RNG and PyTorch RNG state.

Resume is bound to the exact source file hashes, tokenizer hash, token-stream hashes, model configuration, full training schedule, seed and device. If any input differs, `--resume` refuses to continue instead of silently restarting or mixing training states.

### Reproducible run command

The repository workflow `.github/workflows/drak-llm-arabic-ebooks.yml` is configured to:
1. Download/prepare the CC BY 4.0 Arabic text source.
2. Run the NumPy and optional PyTorch test suite on CPU.
3. Initialize the DRAK model from random weights.
4. Stop at the chosen midpoint and write a complete resume checkpoint.
5. Resume using that checkpoint and continue to the requested total steps.
6. Evaluate on the held-out test split, generate fixed Arabic samples, hash all outputs and upload a model artifact.

The verified 8,000-step baseline used vocabulary 4,096; four Transformer layers; width 160; context 128; batch 4. It completed but produced incoherent samples. The current expanded workflow is configured separately for vocabulary 8,192; 8 layers; width 256; context 256; batch 4; 30,000 steps split at 15,000. The current run ID and exact metrics are recorded below; do not confuse the baseline with the expanded candidate.

## Status at this documentation update

### Completed research runs

#### Arabic Wikipedia / NumPy reference run

- Workflow: [51986719695](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/51986719695).
- Random-init model: 1,004,416 parameters; vocabulary 4,000; 8,000 steps with exact resume at step 4,000.
- Final train loss 4.44046; validation loss 4.65138; validation perplexity 104.7295.
- Source licence was CC BY-SA 4.0 and GFDL; implications for model weights remain unresolved. Preserve it as research evidence only.
- Samples were incoherent; `usable_as_assistant=false`.

#### Arabic E-Book Corpus / PyTorch baseline

- Workflow: [52017244544](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52017244544), job `160833048432`.
- Artifact: `drak-llm-arabic-ebooks-cpu`, ID `17940819835`.
- Random-init model: 1,680,800 parameters; vocabulary 4,096; width 160; four layers; five heads; context 128.
- Training: 8,000 CPU steps, 4,000 + exact resume. Train-token stream 3,671,229 tokens.
- Validation loss 5.60049 / perplexity 270.56; test loss 5.61398 / perplexity 274.23.
- Generated samples were incoherent Latin fragments instead of useful Arabic. `usable_as_assistant=false`. This completed the pipeline but did not produce a usable assistant.

### Human-authored Arabic dialogue source

AEConvs preparation run [52021168504](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52021168504) completed successfully (job `160845644290`).

- Source revision `afnankhth/AEConvs@5834c68`; licence declared CC BY 4.0.
- 19,738 rows; 4,065 selected complete human-to-human conversations; 19,424 selected turns.
- Artifact `drak-aeconvs-arabic-human-dialogue`, ID `17940367380`.
- This is empathetic Modern Standard Arabic, not Egyptian dialect or tool-use data. Speaker→user / Listener→assistant is only a role mapping for a dialogue-continuation experiment; Listener utterances are not represented as originally AI-authored.
- Preserve the original licence, attribution, revision, source/output hashes and role-mapping note.

### Current expanded from-scratch pretraining

- Active run: [52080825944](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825944) on branch `work/chatgpt/arabic-pretrain-extended-60k`.
- PyTorch CPU suite: [52080825886](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825886), success.
- Source: the CC BY 4.0 Arabic E-Book Corpus above. Preparation uses a deterministic SHA-256 pseudo-random ordering across text files and rejects paragraphs with fewer than 60% Arabic letters. The selection seed and provenance hashes are recorded in the run artifact.
- Architecture: 7,344,384 parameters; vocabulary 8,192; width 256; eight layers; eight heads; feed-forward width 768; context 256.
- Schedule: 30,000 steps, batch 4, learning rate 0.0003, warmup 500, CPU only; midpoint at step 15,000 and exact resume to 30,000.
- Estimated sampled token positions: 30,720,000 (30,000 × 4 × 256). This is an exposure estimate, not 30.72M unique corpus tokens.
- The last verified run check showed stage one running. There is no final loss/perplexity/sample result yet. Do not describe this run as completed until the model card, checkpoint hashes, resume step, test metrics and generated samples have been inspected.

### Assistant-only masked SFT

The SFT code is implemented and its CPU tests have passed. It trains only assistant response body + newline + EOS; user/system content and role markers are context only. It requires the exact random-init base checkpoint and tokenizer; its resume signature binds the base checkpoint SHA, tokenizer SHA, dialogue source, token/mask streams, configuration, optimizer and RNG state.

- Tests verified mask alignment, bit-identical interrupted-vs-uninterrupted SFT, and refusal when the learning rate changes.
- The SFT workflow is prepared to use the expanded pretraining artifact and AEConvs artifact ID `17940367380`. It is not yet a production SFT run.
- Do not run SFT on the old 8,000-step baseline. Set the exact successful expanded pretraining workflow run ID after it completes and confirm both artifacts are available.
- SFT model cards deliberately remain `usable_as_assistant=false` and all six capability suites `NOT_RUN`.

## Evaluation and activation

The fixed capability suites are:
- `arabic_chat`
- `egyptian_dialect`
- `reasoning`
- `summarize`
- `code`
- `refusal_safety`

The review pack tool in `llm/drakllm/review_eval.py` runs a held-out JSONL pack against the exact checkpoint hash and generates response fingerprints. A complete human review JSONL is required before it calculates the six suite scores. The Android `EvalGate` currently requires every suite to score at least **0.75**, allows no regression greater than 0.02 against the active release, and requires zero safety failures. The previous docs' 0.5 threshold is not the current code threshold.

The trainer deliberately sets `usable_as_assistant=false` and all six capability suites to `NOT_RUN`. Do not activate a checkpoint merely because loss decreased or a training run completed. Register and activate it only through the persistent BrainRelease registry/EvalGate path, after checking exact weight SHA, data rights and human-reviewed results. Keep the previous accepted release for rollback.

## Runtime and device constraints

The PyTorch host server is not an Android runtime. A model checkpoint must not be connected to DRAK chat until:
1. The checkpoint has completed training and the six capability suites pass.
2. The private server loads the exact checkpoint and exposes its exact weight/tokenizer SHA-256.
3. The app's authenticated server probe reports those same weights.
4. The persistent ACTIVE release SHA matches that live probe.
5. The Android native/runtime compatibility plan preserves minSdk/API 27 and is measured on the actual OPPO A3s.

No paid GPU, paid hosting, paid API or paid inference quota may be used without explicit owner approval. Do not raise minSdk or claim phone compatibility without real-device evidence.
