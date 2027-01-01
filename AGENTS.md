# DRAK AI — Shared Agent Instructions

Before changing code, read:
1. `docs/AI_TEAM_PROTOCOL.md`
2. `docs/AI_TEAM_HANDOFF.md`
3. `CONTINUATION_STATUS.md`
4. `docs/ACCEPTANCE_MATRIX.md`
5. The relevant feature specification and tests only.

## Project identity
- Product: DRAK AI Android.
- Owner and creator: Ahmed Taiel (أحمد طايل).
- Android package: `com.drak.ai`.
- Active integration branch: `drak-ai-continue`.
- `main` is the clean migration baseline; do not change it without explicit owner approval.
- Do not mix this repository with DRAK CORE, DRAK GAME, AFlight, or other projects.

## Non-negotiable rules
- Continue from the current repository state. Never restart, recreate, or replace the app.
- Preserve existing features, history, data compatibility, meeting room, camera, microphone, screen sharing, files, memory, and signing identity.
- Never force-push, reset shared branches, rewrite history, or commit secrets.
- Never claim work, training, model weights, real-device tests, or external-service tests that did not actually happen.
- Use status labels: IMPLEMENTED AND TESTED, IMPLEMENTED BUT NOT DEVICE-TESTED, PARTIAL, BLOCKED, NOT IMPLEMENTED.
- Distinguish JVM/unit tests, emulator tests, mock-server tests, real services, and OPPO A3s device tests.
- Never expose keys, keystores, tokens, private user data, or training data in source, logs, prompts, issues, or artifacts.
- Any destructive action, paid resource, external data transfer, installation, sensitive permission, or production activation requires the owner's explicit approval.
- Do not silently route core replies to a commercial model provider.

## Product direction
DRAK AI is a private, hybrid personal AI system:
- The OPPO A3s is the interaction/control device and runs supported local capabilities.
- Heavy inference, tool generation, builds, and training may run on a private owner-controlled server when actually provisioned.
- The core language model is DRAK LLM, intended to be trained from random initial weights with project-owned/licensed data; do not relabel third-party pretrained weights as DRAK.
- The system includes Dahrooga as the single assistant persona, persistent memory, planning, coding/design/game-development tools, a tool factory, tool orchestration, and a Device Lab for real-device testing.
- Self-improvement means measured, versioned, test-gated updates with rollback. Do not let the system rewrite owner identity, permissions, safety rules, or production state autonomously.
- Loyalty means truthful service, privacy, protecting the owner's interests, and respecting owner control. Do not claim human consciousness or emotions.

## Collaboration
Follow `docs/AI_TEAM_PROTOCOL.md` exactly. Work only on your assigned feature branch, keep changes focused, create a PR into `drak-ai-continue`, and leave the other agent's branch and in-progress work untouched. A different agent must review the PR. Do not merge PRs; the owner decides.
