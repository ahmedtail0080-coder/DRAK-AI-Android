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

The current default is a small engineering experiment (vocabulary 4,096; 4 Transformer layers; width 160; context 128; batch 4; 8,000 steps split at 4,000). The exact parameter count is recorded in the model card and must be read from the completed run, not estimated here.

## Status at this documentation update

### From-scratch language-model pretraining

- The CPU workflow `52017244544` is the current real-corpus training attempt using the Arabic E-Book Corpus, random initialization, vocabulary 4,096, width 160, four layers, context 128, batch 4, and 8,000 total steps split at 4,000 for exact resume.
- The job was last observed in stage 1 on 2026-12-26 at 23:02 UTC. **No final checkpoint/model card, completed 8,000-step report, validation/test loss, perplexity, or final generation samples are verified yet.**
- Do not use a SFT workflow until this base training job completes successfully and its checkpoint/tokenizer artifacts are inspected.
- The earlier NumPy experiment (run `51986719695`) completed 8,000 steps, but its validation perplexity was 104.7295 and samples were incoherent. It remains a research result, not the production brain.

### Human-authored Arabic dialogue source: AEConvs

A separately prepared dialogue artifact was produced from the pinned AEConvs dataset revision `5834c68`.

- Dataset catalogue: https://huggingface.co/datasets/afnankhth/AEConvs
- Source: https://huggingface.co/datasets/afnankhth/AEConvs/resolve/5834c68/AEConvs.csv
- Declared licence: CC BY 4.0.
- Preparation workflow: run `52021168504`, job `160845644290`, success.
- Input rows: 19,738; selected conversations: **4,065**; selected messages: **19,424**; rejected rows: 53; rejected / duplicate / incomplete conversations: 55.
- Source SHA-256: `72e60c13a4ddc0cadf982ee6e7f0beabed5e1c845a32b4d64afd49f3307cd7d2`.
- Prepared JSONL SHA-256: `67f2d6fbf0b9b4b9a54847ade8258f10737e4e38c3308b059ae6ee08b6cecb58`.
- Artifact: `drak-aeconvs-arabic-human-dialogue`, ID `17940367380`, 30-day retention.

The original source is human-to-human empathetic dialogue in Modern Standard Arabic. For the separate role-conditioned dialogue experiment, Speaker is mapped to user and Listener to assistant. Listener turns are **not** claimed to have been written by an AI assistant. AEConvs is not an Egyptian dialect corpus, not a tool-use dataset, and not enough by itself for general assistant capability. Preserve this role-mapping note, licence attribution, source revision and exact hashes with all derived weights.

### Assistant-only masked SFT implementation

An assistant-only supervised fine-tuning path is implemented in `llm/drakllm/torch_engine.py` and exposed as:

```bash
python -m drakllm.cli sft-torch \
  --base-checkpoint PATH_TO_RANDOM_INIT_DRAK_CHECKPOINT \
  --tokenizer PATH_TO_EXACT_BASE_TOKENIZER \
  --manifest PATH_TO_VERIFIED_CHAT_JSONL_MANIFEST \
  --out NEW_SFT_OUTPUT_DIRECTORY \
  --steps 2000 --stop-at 1000 --device cpu
```

The loss mask is explicit:
- System/user role markers and system/user text are context only (mask 0).
- Assistant role markers are context only (mask 0).
- Assistant response text, its terminating newline and EOS are targets (mask 1).
- Only assistant-target tokens contribute to cross-entropy and validation/test metrics.

SFT refuses a base checkpoint unless it is DRAK PyTorch format, random-init, not pretrained, and not sourced from third-party model outputs. The SFT resume signature binds the exact base checkpoint SHA, tokenizer SHA, source hashes, redacted/split token and mask streams, model configuration, schedule, seed and device. It saves model state, AdamW state and both NumPy/PyTorch RNG states. A changed base, dataset, token mask or setting causes resume refusal.

### Verified SFT engineering tests (not a production SFT run)

- PyTorch CPU test workflow on head `82863a9f0afac75ae645c620cd405d0e4d3c5110`: **36/36 tests passed** in run `52021939300`.
- `test_mask_marks_only_assistant_body_and_eos`: passed.
- `test_sft_split_resume_is_bit_identical_and_uses_assistant_only_targets`: passed; stage-split best weights match uninterrupted weights tensor-for-tensor.
- `test_sft_resume_refuses_changed_learning_rate`: passed.
- This proves the SFT training mechanism and resume logic on a small test fixture. **No production SFT run has been executed and no SFT model weights have been produced yet.**
- A manual CPU workflow `.github/workflows/drak-llm-assistant-sft.yml` accepts the IDs of a completed base-pretraining run and completed AEConvs data-preparation run. It verifies both artifact provenances, downloads the exact artifacts, runs SFT tests, performs a midpoint stop + exact resume, evaluates assistant-only validation/test loss, generates a model card and uploads the candidate artifact.
- The workflow has not been run. Wait for verified base-pretraining output and use the actual successful run IDs; do not invent them or connect an SFT checkpoint to the app.

### Sources deliberately not used

- OASST1's pinned Arabic ready-for-export subset produced only 14 complete conversations / 28 messages after review, PII, deletion, language and quality filtering from 88,838 input records. It failed the minimum dataset threshold and was explicitly not adopted (closed PR #12). Do not loosen those safety filters to inflate the dataset.
- Egyptian subtitle-dialogue repositories are not used until the chain of rights for underlying TV scripts/subtitles is established.
- ArSyra instruction/chat data is CC BY-NC-SA and not used for the current commercial-use-neutral project path.
- ShawarmaChats includes third-party model-generated outputs and ShareAlike provenance; it is excluded from DRAK weights.
- No private owner chats, meetings, phone files or generated model outputs are included.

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
