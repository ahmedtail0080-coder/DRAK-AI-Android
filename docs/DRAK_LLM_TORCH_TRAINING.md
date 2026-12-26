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

- PyTorch CPU unit suite on commit `385259093a5de1dd125277be0889814724929887`: **30/30 tests passed**, including the exact split-run/resume equivalence test and a mismatch-refusal test.
- Corpus preparation succeeded in training run `52017244544`; the workflow passed its minimum-size and provenance assertions and entered stage 1 training.
- A corrected rerun at commit `32cb383565eb092a02790752248bb1c2ced91426` is queued behind the earlier same-branch training job. It includes a shell test-runner fix so the actual Python exit code is preserved.
- **No completed final model card, full-step metrics, test perplexity or final generated samples are claimed yet.** Retrieve these from the completed workflow artifact before accepting the experiment.

## Pretraining is not assistant instruction-tuning

A books corpus provides language modelling material; it does not, by itself, teach the model to follow DRAK's system/user/assistant contract or behave like a useful Egyptian-Arabic assistant.

The trainer can read a `chat_jsonl` source, but the data gate requires each source to have a verified licence, explicit training rights and a documented origin. Private user chats, meeting output and generated model text are rejected by default. No approved, rights-verified human-written Egyptian Arabic assistant-conversation corpus is currently configured. Do not label plain-text continuation as completed assistant SFT.

A separate supervised fine-tuning stage must be added only after a suitable human-authored/licensed dialogue source is documented. It should use reviewed conversations, a held-out evaluation split, and role-aware training; it must not silently ingest owner conversations or model-generated responses.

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
