# DRAK LLM — private language brain (design, status, honest limits)

## Status (commit after 961ebb2)
| Item | State |
|---|---|
| Release registry (register / eval gate / activate / rollback) | IMPLEMENTED AND TESTED (JVM unit tests, `BrainAndLearningTest`) |
| Status resolver (no silent cloud fallback) | IMPLEMENTED AND TESTED (JVM) |
| Chat transport to a private server | Uses the existing OpenAI-compatible provider kind (self-hosted llama.cpp / vLLM / Ollama on a loopback or private address is detected as "local", unbilled). NOT DEVICE-TESTED, NOT TESTED against a real server |
| **Trained weights** | **NONE. No DRAK-specific weights exist.** No training was run. No GPU was available. Nothing here is a trained model |
| Base model chosen | **Not finally chosen** (see below); needs a licence read from the model card + an Arabic/Egyptian evaluation run on a GPU host |
| Quality vs ChatGPT/Claude | **Not measured. No claim is made.** |

## Independence rule
Core replies must not depend on ChatGPT / Claude / Gemini APIs. External providers are optional meeting-room
advisers only. When the private server is missing or unreachable, `BrainStatusResolver` reports
`NOT_CONFIGURED` / `UNREACHABLE` and the app says so; only deterministic local commands (Charter) keep working.

## Candidate bases (shortlist — licence text must be re-read from each model card before adoption)
Selection criteria: permissive licence that allows modification, fine-tuning and redistribution of derivatives;
Arabic quality; size that fits a rented/own GPU with 4-bit quantisation; active tooling (LoRA/QLoRA, GGUF).
- Qwen family — generally published under Apache-2.0 (some sizes use a separate Qwen licence: check per size). Strong multilingual/Arabic. Preferred starting point.
- Mistral small/7B-class — Apache-2.0 for several releases; weaker Arabic.
- Gemma — "Gemma Terms of Use" (use restrictions, not OSI open source): legal review needed before redistributing derivatives.
- Llama — Meta community licence (attribution, acceptable-use policy, scale clause): review needed.
I did not read these licences from the primary sources in this session; the above is a shortlist, not a legal opinion.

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
