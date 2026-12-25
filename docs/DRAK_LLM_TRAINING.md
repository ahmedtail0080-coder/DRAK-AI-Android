# DRAK LLM — from-scratch research pipeline (archived status)

## Current owner decision — 2026-12-25

The owner has permitted an openly licensed pretrained model for the main language brain. The current first candidate is **Qwen3-0.6B GGUF Q4_K_M**. See [DRAK_LLM.md](DRAK_LLM.md) for the pinned artifact, source revision, SHA-256, licence, upgrade candidate, device constraints, and acceptance sequence.

The from-scratch NumPy engine in `llm/` is now an isolated engineering/research path. It is not the main production-model route and its fixture checkpoint must not be represented as a usable Arabic assistant.

## Verified state at the audited repository HEAD

- The NumPy decoder-only Transformer, byte-level BPE tokenizer, data-policy checks, AdamW training loop, checkpoint code, and fixture CLI exist in `llm/`.
- The existing CI checks exercise code correctness and synthetic fixture data only.
- No real Arabic corpus training run, production model weights, LoRA adapter, Kaggle training artifact, or million-parameter trained checkpoint is present in this repository at the audited HEAD.
- The previous tiny Arabic experiment mentioned in chat is not included as a production artifact in this repository.
- Do not infer that a passing fixture loss means Arabic language understanding or assistant capability.

## Data rights

The existing data pipeline requires each source to have explicit provenance and licence/training rights. Private chats, personal phone files, and model-generated text must not be silently used as training data. Any future DRAK adapter or additional training corpus must be owner-approved or have explicit suitable training rights, with source and licence recorded.

## Compute and spending

No GPU rental, paid endpoint, paid inference quota, or other expense is authorized by this document. Small local CPU checks may be used for the research engine. Any paid compute requires explicit owner approval first.

## Archived experimental workflow

The old pipeline remains available for reproducible engineering experiments:
1. Record a permitted source and its licence in a manifest.
2. Prepare and split data deterministically.
3. Train the experimental tokenizer and model.
4. Save atomic checkpoints and optimizer state.
5. Evaluate on a held-out set.
6. Keep every experimental output separate from production releases.

A lower validation loss on a tiny or synthetic corpus does not establish a useful assistant. No experiment from this path may be activated without real capability evaluation and the existing ModelRegistry/EvalGate.

## Main next step

Evaluate the exact Qwen3-0.6B Q4_K_M artifact and llama.cpp runtime under the acceptance sequence in `DRAK_LLM.md`. Do not add Android model architecture in Kotlin, connect unverified weights to chat, or claim OPPO A3s compatibility before real-device measurements.
