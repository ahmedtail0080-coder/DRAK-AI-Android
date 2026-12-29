# DRAK LLM — training freeze

**Owner decision:** 2026-12-29  
**State:** frozen; no new from-scratch training is authorized.

## What is frozen

- The automatic and manual GitHub Actions training workflow has been removed from `.github/workflows`.
- The exact previous workflow is preserved at `docs/archived/drak-llm-arabic-train.yml.disabled`. It is an archive file, not an executable GitHub Actions workflow.
- No corpus download, training run, checkpoint write, or paid compute is started by this freeze.
- The Python model implementation, tokenizer, training CLI, tests, data-provenance report and prior run documentation remain preserved under `llm/` and `docs/DRAK_LLM_ARABIC_RUN.md`.

## Last documented experiment

The prior run used 1,004,416 parameters and a 4,000-token byte-level BPE vocabulary, trained 12,000 CPU steps on a cleaned Arabic Wikipedia corpus licensed CC BY-SA 4.0. Its held-out test perplexity was 101.5 and next-token top-1 accuracy was 20.2%. The project report explicitly states that this is an experimental language-model foundation and **not a usable assistant**.

## Resume conditions

Training may resume only after an explicit new owner instruction. Re-enabling training requires a deliberate code review and moving a reviewed workflow back into `.github/workflows`; changing unrelated app files must never start training.
