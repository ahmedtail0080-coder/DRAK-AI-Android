# DRAK LLM — private language brain (design, status, honest limits)

## Status (commit after 961ebb2)
| Item | State |
|---|---|
| Release registry (register / eval gate / activate / rollback) | IMPLEMENTED AND TESTED (JVM unit tests, `BrainAndLearningTest`) |
| Status resolver (no silent cloud fallback) | IMPLEMENTED AND TESTED (JVM) |
| Chat transport to a private server | **Models tab → "DRAK LLM"**: address (HTTPS only; plain HTTP only to the device itself), model name, optional token (stored encrypted), real connection test. When set, automatic chat routes ONLY to it; company APIs are used for core chat only if the user turns "cloud fallback" on. Tested against a mock server (emulator tests). NOT tested against a real model server. Setup steps: `docs/DRAK_LLM_SERVER.md` |
| **Trained weights** | **NONE. No DRAK-specific weights exist.** No training was run. No GPU was available. Nothing here is a trained model |
| Base model | **SUPERSEDED (owner order 2026-12-24): DRAK LLM must be trained from random initial weights, with no pretrained third-party weights and no third-party model outputs.** Qwen3-8B is no longer the plan (no Qwen weights were ever downloaded or integrated). The licence notes below are kept only as history |
| **From-scratch engine** (`llm/`) | **IMPLEMENTED AND TESTED (CPU, fixture data only):** decoder-only Transformer (RMSNorm, RoPE, causal multi-head attention, GELU MLP, tied head) with hand-written backprop verified against finite differences; byte-level BPE trainer (Arabic round-trip tested); data pipeline that REFUSES unlicensed / model-generated / private sources, redacts secrets and PII, dedupes, splits deterministically; AdamW trainer with atomic checkpoints and a log; int8 quantiser; OpenAI-compatible server for the app's DRAK LLM endpoint. Full run: `python3 -m drakllm.cli fixture OUT` |
| **Weights from that engine** | **Only a 57,648-parameter FIXTURE** trained on a synthetic pattern corpus (val loss 5.73 → 0.32). It is NOT a language model, knows no Arabic, and is flagged `usable_as_assistant=false`; the app must never activate it. **No real DRAK LLM weights exist yet** |
| Capability evaluation | All six suites `NOT_RUN`: there is no model to evaluate and no licensed evaluation set yet |
| Quality vs ChatGPT/Claude | **Not measured. No claim is made.** |

## Independence rule
Core replies must not depend on ChatGPT / Claude / Gemini APIs. External providers are optional meeting-room
advisers only. When the private server is missing or unreachable, `BrainStatusResolver` reports
`NOT_CONFIGURED` / `UNREACHABLE` and the app says so; only deterministic local commands (Charter) keep working.

## Licence review (what was actually read)
- **Qwen3-8B** — Hugging Face model page metadata: `License: apache-2.0`; the repo has a `LICENSE` file (retrieved via fetch, stored copy 2026-12-07). The licence *text itself* was not displayed, so keep the repo's LICENSE file with any redistribution. A news report (eWeek, Aug 2026) says the large "Max"-class Qwen model uses a custom licence with a revenue-based clause while mid-size models are Apache-2.0: **check each size/version separately**.
- **Gemma** — Google's Gemma Terms of Use page read (2026-11-17 copy): custom agreement, not described as open source; use restrictions via a Prohibited Use Policy, pass-on obligations for redistributed derivatives, Google may restrict usage remotely, and "Model Derivatives" include models trained on Gemma outputs/distillation. **Not chosen** (obligations + distillation clause make it a poor fit as a base we fine-tune and keep).
- **Llama / Mistral** — licence pages were NOT read in this session: no claim made.
Selection criteria: permissive licence that allows modification/fine-tuning/redistribution of derivatives; Arabic quality (to be measured with the eval suites); size that fits a rented/own GPU with 4-bit quantisation; LoRA/QLoRA + GGUF tooling.
This is not legal advice.

## Running it (what the phone does and does not do)
OPPO A3s (2 GB RAM) is the client only: UI, voice, camera, storage. The model runs on a private host the user
controls (a PC/GPU server, a rented GPU, or a quantised GGUF on a stronger device) behind an OpenAI-compatible
endpoint (`/v1/chat/completions`). Weights and user data are separate: weights live on the server, user memory on the phone/SD.
Do not run or train a large model on the phone.

## Release process
1. Register release: version, base model, licence, SHA-256 of the weights file, quantisation.
2. Run fixed suites: `arabic_chat, egyptian_dialect, reasoning, summarize, code, refusal_safety` (scores 0..1 from a real run).
3. `activate()` passes only if every suite exists, is ≥ 0.5, has no regression > 0.02 vs the active release, and has 0 safety failures.
4. `rollback()` re-activates the previous release.

## Training pipeline (design only — NOT RUN)
Lessons (`LessonPipeline`): CANDIDATE → VERIFIED (independent test passes) → APPROVED (explicit user approval; sensitive needs extra confirmation)
→ TRAINING_READY only if the source provider's terms allow training on its outputs (unknown = no → memory only).
Secrets are redacted on entry. Conversations never train weights automatically. Fine-tune with LoRA/QLoRA on a GPU host,
evaluate before/after with the same gate, keep the previous weights for rollback.

## Needed from outside
A GPU host (or budget for one), the user's choice of base model after licence review, and a real evaluation set
(Arabic/Egyptian prompts with reference judgements).
