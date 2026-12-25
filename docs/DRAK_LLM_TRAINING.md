# DRAK LLM — what a real from-scratch training run needs (honest estimate)

State today: the engine in `llm/` is complete for CPU-scale experiments; **no real training has been done**, because the two required inputs do not exist yet.

## 1. Licensed data (missing)
Rule enforced by `drakllm/data.py`: every source needs an explicit licence, training rights, and `origin: human`. Text written by Claude or any other company model is refused unless the owner approves that source by id. Private chats/phone files are refused unless approved.
The repository's own docs were written with Claude's help, so they are NOT used as training data. Candidate Arabic/Egyptian sources must each have their licence READ and recorded before use (none has been verified here). Egyptian-dialect text with a clear licence is scarce: expect to need owner-contributed, owner-written text (the owner can approve their own writing).
Realistic corpus for a small usable Arabic model: billions of tokens. Owner-written text alone (thousands to millions of tokens) can only produce a toy.

## 2. Compute (missing; needs the owner's approval before any spend)
Rule of thumb: training FLOPs ≈ 6 × parameters × tokens.
| Target | Params | Tokens | FLOPs | A100-class GPU-hours at ~40% utilisation |
|---|---|---|---|---|
| Toy (CPU, this sandbox) | 0.06M | 0.1M | ~4e10 | seconds |
| Small | 125M | 5B | ~4e18 | ~9 |
| Small, well trained | 125M | 25B | ~2e19 | ~42 |
| Useful assistant tier (1B+) | 1B+ | 20B+ | ~1e20+ | ~250+ |
These are order-of-magnitude figures, not quotes. Even a well-trained 125M model from scratch will be far below ChatGPT/Claude/Gemini in reasoning, coding and Arabic fluency; no such claim is made. Reaching assistant quality from scratch needs far more data and compute than a personal project usually has. Instruction-following also needs dialogue data (licensed, human-written).
The NumPy engine is for correctness and fixtures. For real sizes the same architecture must be ported to a GPU framework and checked against this reference (the gradient test and logits equality give the oracle).

## 3. Next steps when resources exist
1. Owner supplies/approves licensed text and records each licence in a manifest.
2. `drakllm.data.prepare` → train the tokenizer → train → evaluate perplexity + the six capability suites (needs licensed Arabic/Egyptian eval sets).
3. Only a release that passes `EvalGate` can be registered/activated in the app; rollback stays available.
