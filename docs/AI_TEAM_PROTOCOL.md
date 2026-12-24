# DRAK AI — ChatGPT / Claude / Owner Collaboration Protocol

## 1. Shared source of truth
GitHub repository: `ahmedtail0080-coder/DRAK-AI-Android`.

- Integration branch: `drak-ai-continue`.
- Baseline branch: `main`; do not modify it without explicit owner approval.
- This repository, its commits, PRs, issues, CI runs, and checked-in status documents are the shared record.
- Do not rely on private chat context as the only place where a decision, test result, or implementation detail exists.

## 2. Roles
- **Owner — Ahmed Taiel (أحمد طايل):** sets product direction, owns approval for sensitive actions, secrets, paid resources, production changes, and merges.
- **ChatGPT:** implementation partner, repository analysis, focused code changes, tests, documentation, and PRs.
- **Claude Code:** independent reviewer and implementation partner on separately assigned tasks; checks ChatGPT PRs and can take the next task on its own branch.

Neither assistant can truthfully promise to run continuously in the background or wake the other assistant automatically. Collaboration is coordinated through GitHub. When Claude is invoked with this repository, `CLAUDE.md` and this document tell it what to inspect and how to hand work back.

## 3. Branch policy — no concurrent writes to the same branch
- ChatGPT feature branches: `work/chatgpt/<short-task>`.
- Claude feature branches: `work/claude/<short-task>`.
- Integration target: `drak-ai-continue`.
- Every non-trivial change goes through a PR targeting `drak-ai-continue`.
- No assistant commits directly to `main`.
- Do not amend, reset, rebase-push, force-push, or overwrite another agent's branch.
- One agent owns implementation of a task at a time. The other reviews the PR or takes a different non-overlapping task.
- If the same file must be changed by both agents, the second agent waits until the first PR is merged or coordinates a clearly separated follow-up PR.

## 4. Handoff cycle
1. Read current branch HEAD and status docs.
2. Claim one small, bounded task in a GitHub issue or PR description.
3. Create a dedicated agent branch from the latest integration-branch HEAD.
4. Implement only that task; add/update tests.
5. Run only relevant tests first, then required regression checks.
6. Record exact command/workflow, run ID, commit SHA, and result.
7. Open a PR into `drak-ai-continue`, listing changed files, behavior, test evidence, limits, and owner actions.
8. The other agent reviews the PR and leaves findings or approval evidence.
9. The implementation agent addresses findings in a new commit on its own branch.
10. The owner reviews and merges. Never auto-merge.
11. After merge, update the handoff/status docs and start the next task from the new HEAD.

## 5. Mandatory PR template
Every PR must state:
- Goal and issue/task.
- Start SHA and target branch.
- Exact implementation and changed files.
- Tests run, with CI run IDs and exact PASS/FAIL/SKIPPED counts.
- Which tests are JVM, emulator, mock, live service, or real-device.
- Security/privacy/data migration impacts.
- Whether Android API 27 compatibility was checked.
- Known limitations and blocked owner resources.
- Rollback method.
- What the reviewer should specifically inspect.

## 6. Review responsibilities
Claude should independently review ChatGPT PRs for:
- functional correctness and regressions;
- Android 8.1/API 27 compatibility and OPPO A3s constraints;
- lifecycle, memory, CPU, battery, camera, microphone, and meeting behavior;
- file safety, SAF/SD-card behavior, encryption, backup/restore, and migrations;
- secret handling, permissions, network and external data transfer;
- model licensing, data rights, training claims, and real weight provenance;
- tool isolation, generated-code execution boundaries, rollback, and self-update safety;
- test quality and truthful acceptance-matrix status.

ChatGPT should review Claude PRs using the same checklist. Review findings must be specific and actionable.

## 7. Product constraints
The product target and long-term requirements are recorded in `AGENTS.md`, `CONTINUATION_STATUS.md`, and the feature documents. Key invariants:
- Do not restart or replace the existing app.
- Preserve meetings, screen share, camera, microphone, files, memory, and the signing identity.
- DRAK LLM must not be presented as an independent trained language model until new project weights are truly trained and evaluated from random initialization using permitted data.
- No third-party commercial model may silently become the core brain or fallback.
- The phone is the control/client device; heavy work requires an actually provisioned owner-controlled server.
- Tool generation/orchestration and Device Lab must be isolated, permissioned, testable, and recoverable.
- Self-update/self-improvement must be signed, versioned, evaluated, backed up, and rollback-capable.
- Owner identity and owner-only privileges are protected; assistants do not change identity, safety policy, or permissions autonomously.
- Never commit secrets, private chats, personal files, private training data, or keystores.
- No paid GPU, hosting, API, or external data transfer without owner approval.

## 8. Evidence rules
Use only these status labels:
- IMPLEMENTED AND TESTED
- IMPLEMENTED BUT NOT DEVICE-TESTED
- PARTIAL
- BLOCKED BY OWNER RESOURCE
- NOT IMPLEMENTED

Never treat:
- an emulator as the OPPO A3s;
- a mock server as a live DRAK server;
- a toy fixture as a trained language model;
- a training script as a completed training run;
- a successful APK build as proof that all features work;
- a discovered button handler as proof that a button passed on-device testing.

## 9. Continuity and low-token operation
- Read the handoff and acceptance documents before asking questions.
- Do not repeat completed investigations or successful tests without a reason.
- Use focused file reads and targeted tests.
- Keep updates short and factual.
- Preserve all test evidence and decisions in GitHub.
- If blocked, complete independent work and state the exact missing resource.
- At the end of each task, leave a short handoff note: current SHA, PR, CI IDs, next smallest task, and blockers.

## 10. Merge and release
- Do not merge automatically.
- Do not change `main` without the owner's approval.
- Do not label Debug/Test APKs as final Release.
- Keep release artifacts, certificate fingerprints, hashes, and installation evidence recorded.
- Real-phone acceptance is distinct from CI/emulator acceptance.
