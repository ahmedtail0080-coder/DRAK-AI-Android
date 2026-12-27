# DRAK LLM — from-scratch Arabic training record

## Model-path decision

The owner permitted an openly licensed pretrained model as a candidate first language base on 2026-12-25. The current candidate is **Qwen3-0.6B GGUF Q4_K_M**; it remains a candidate for measured evaluation, not an approved production release. See [DRAK_LLM.md](DRAK_LLM.md) for its pinned artifact, licence, device constraints, and acceptance gates.

Separately, the project is also pursuing a genuinely random-initialized, project-trained DRAK model. A third-party pretrained model must never be relabelled as DRAK-trained weights. The experiment below is the first real-corpus CPU training run in that from-scratch path. It is research evidence, not a usable assistant.

## Verified Arabic training run — 2026-12-26

| Item | Verified result |
|---|---|
| GitHub Actions run | [51986719695](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/51986719695) |
| Job | `160735355537` (`train`) |
| Artifact | `drak-llm-arabic-run`, artifact ID `17932110927` |
| Artifact ZIP | 180,101,598 bytes; SHA-256 `1e33244f28eddd8239d3354e4e87f0046e839eeaea5c44da3fa9a50b35fb30e8` |
| Engine tests in that workflow | 37/37 passed |
| Weight initialization | Random initialization; no pretrained model weights |
| Parameters | 1,004,416 |
| Tokenizer vocabulary | 4,000 |
| Total steps | 8,000 |
| Resume | Stage 1 stopped at 4,000; Stage 2 resumed from the saved model + optimizer/RNG state and completed step 8,000 |
| Final train loss | 4.44046 |
| Final validation loss | 4.65138 |
| Final validation perplexity | 104.7295 |
| Assistant eligibility | `usable_as_assistant = false` |

### Data provenance

- Source: Arabic Wikipedia article dump, prefix file `arwiki-latest-pages-articles1.xml-p1p340838.bz2`.
- Source licence recorded by the preparation workflow: CC BY-SA 4.0 and GFDL.
- The recorded licence note says attribution and ShareAlike apply to the text; whether ShareAlike reaches trained weights is a legal question intentionally left unresolved for the owner.
- Compressed source-prefix SHA-256: `bfc2e1520be6ae80554dbf1fd04b9ff1b7719d12a0f238325293cb260a6394d8`.
- Cleaned corpus SHA-256: `e404f6bc137214b86af207c11d61932c6fa4ebfd3a0b9552ecaaaa73138eda1a`.
- Prepared split counts: 15,823 training paragraphs, 346 validation paragraphs, 311 test paragraphs; 0 rejected records (16,480 total).
- This run used a 12 MB cleaned-text target configured in the workflow. It was run on GitHub-hosted CPU compute, not on the OPPO A3s and not on an owner-controlled server.

### What the metrics do and do not prove

The logged training loss decreased from 8.32574 at the first logged step to 4.44046 at step 7,999. Validation loss/perplexity also improved between the 4,000-step checkpoint (4.85084 / 127.8472) and the final 8,000-step result (4.65138 / 104.7295).

This proves that the random-initialized training pipeline processed a real Arabic text corpus and completed an exact stop/resume sequence. It does **not** prove useful Arabic conversation, Egyptian dialect, reasoning, summarization, coding, safe refusals, or general assistant capability. The workflow's generated samples were incoherent and contained unsupported factual statements. The report explicitly set `usable_as_assistant` to false.

The experiment's model/tokenizer/checkpoints and corpus are in the GitHub Actions artifact, not checked into the application repository and not connected to Android chat. Artifact availability/retention should be checked before relying on it as a long-term backup.

## Current production status

- No from-scratch DRAK checkpoint is approved for production.
- The 1,004,416-parameter experiment is too small and its measured quality is insufficient for an assistant.
- The six required capability suites remain unrun on a production candidate: `arabic_chat`, `egyptian_dialect`, `reasoning`, `summarize`, `code`, and `refusal_safety`.
- ModelRegistry / EvalGate / rollback logic is not yet wired into persistent production brain activation or the chat route.
- No verified Qwen3 GGUF artifact, pinned llama.cpp Android runtime, API 27 native build, or real OPPO A3s inference result is present.
- No private inference server is provisioned.

## Data rights and privacy

Every source must have recorded provenance and an appropriate training basis. Do not silently train on private conversations, phone files, meeting transcripts, or model-generated text. Preserve source attribution and licence metadata. The Wikipedia ShareAlike question remains unresolved and must be reviewed before distributing weights or a product derived from this corpus.

## Compute and spending

Use no rented GPU, paid endpoint, paid inference quota, or other paid resource without the owner's explicit approval. CPU-only experiments may continue within available free CI limits, but do not present long CPU runs as a substitute for realistic scale.

## Next engineering sequence

1. Preserve the existing artifact and exact provenance; never overwrite it with a new run.
2. Add held-out Arabic/Egyptian-language and safety evaluation data with explicit rights and fixed expected-answer rubrics.
3. Improve tokenizer/data quality and training diagnostics; measure memorization and held-out generalization rather than optimizing train loss alone.
4. Compare the from-scratch experiment with the permitted Qwen3 candidate as a clearly labelled external baseline. Do not merge their provenance or call pretrained weights DRAK-trained.
5. Keep every candidate isolated until the six capability suites pass, zero safety failures are observed, and a rollbackable release record exists.
6. Only then attempt API 27 native integration and OPPO A3s memory/latency/thermal measurements. Do not activate unverified weights in the app.

A lower validation loss, a passing trainer test, or a checkpoint file is not sufficient for production activation.
