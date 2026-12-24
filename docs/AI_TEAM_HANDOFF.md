# DRAK AI — Shared Team Handoff

Last inspected: 2026-12-24 (UTC+02:00)
Repository: `ahmedtail0080-coder/DRAK-AI-Android`
Active integration branch: `drak-ai-continue`
Inspected branch HEAD: `d311bb1887bb7eaf4c37786ce40f01a8dd5b27a6`
Parent of inspected HEAD: `1543d277fe2b9bea27ce5a33c67e9775fff0bc53`
Default branch `main`: `800547f09aed765925c3b4d116eb5b60e4d16b30`
Compare result: `drak-ai-continue` is 77 commits ahead of `main`, 0 behind.
Latest inspected commit author: Claude; message records Release APK results.
Latest push CI seen for inspected HEAD:
- Build workflow run `51663985123`: success.
- Emulator workflow run `51663985133`: success.
No open PRs were returned by the repository PR search at inspection time.

## Current verified project facts
- Android project and established subsystems already exist. Do not restart or replace them.
- The user reported on 2026-12-24 that microphone and camera work on the OPPO A3s. Record as owner-reported until a device QA report is attached.
- Historical CI baseline in `CONTINUATION_STATUS.md`: 392/392 JVM unit tests; API 27 122/122; API 29 121 passed + 1 skipped (emulator camera); API 34 122/122; lint 0 errors; OSV 0 known findings. Re-run only when affected code or workflow changes.
- The branch has a from-scratch DRAK LLM engine implementation for CPU-scale correctness experiments: Transformer, byte-level BPE, data policy, trainer, checkpoints, int8 quantization, and a server adapter.
- The only trained weights reported in the docs are a 57,648-parameter synthetic fixture. They are explicitly not an Arabic model and not usable as an assistant. There are no real DRAK LLM weights and no real training run.
- The private-server client path exists but has not been tested with a real owner-controlled DRAK server; no server is currently provisioned.
- A Release APK was reported from workflow run `51662193328`, built on `c0b3da9`: `DRAKAI-release-c0b3da9.apk`, version 0.3.0 / versionCode 3, 9,358,320 bytes, SHA-256 `33e4a4144a6da48e7f1a29a552a29024bb3ec1ef414dfda01767f9fcf2223221`, signed with certificate SHA-256 `cee0b95e91a8c5bfad58a6d6409cb443768c867047b5b6bab5972d2dfa754d23`. It has not been installed and tested on the OPPO A3s. Verify artifact availability before redistributing.
- The acceptance matrix identifies uncompleted/untested areas: real phone acceptance, real private-server test, actual DRAK LLM training/weights/evaluation, designed Dahrooga art asset, completion of the 218-control audit, real SD-card behavior, and some backup coverage.

## User-approved product direction
- Ahmed Taiel (أحمد طايل) is the creator and owner; DRAK AI is a private personal assistant.
- Single persona: Dahrooga (دحروجة), one character only.
- A hybrid architecture: OPPO A3s as interaction/control device plus owner-controlled private server for heavy inference/build/training when provisioned.
- DRAK LLM must be a genuinely project-owned model trained from random initialization; do not silently substitute ChatGPT, Claude, Gemini, or third-party pretrained weights.
- Build, design, code, debug, package, and test apps/games as a full workflow.
- Generate tools, register/version them, connect them through a workflow orchestrator, evaluate them in isolation, and roll back failed updates.
- DRAK Device Lab should test candidate apps/games on the real OPPO A3s with owner consent and report real evidence.
- Continuous improvement should use memory, reviewed experience, versioned tool updates, and separately measured model training.
- Self-update should automate discovery, verification, backup, testing, and rollback; Android installation confirmation may still be required.
- Owner identity, privacy, and owner approval for sensitive actions, paid resources, production activation, installs, and external data transfers are protected.
- Do not claim human consciousness or feelings; loyalty means truthful, privacy-preserving service aligned with owner interests.

## Next work order
1. Treat `docs/AI_TEAM_PROTOCOL.md` as the coordination contract.
2. Start with one bounded, high-value task that can be implemented without paid resources or pretending a real server/device exists.
3. Recommended first implementation task: extend the existing QA bridge into a safer, reusable Device Lab contract (capability inventory, installation/launch approval boundary, instrumentation runner interface, log/metric collection, PASS/FAIL/BLOCKED/NOT_RUN evidence, and explicit real-device report capture). Inspect existing QA code before editing; do not duplicate it.
4. In parallel only, Claude can independently review the first PR or take a non-overlapping documentation/licensing/test task.
5. Next, connect tool registry/orchestration foundations only after checking existing task/agent/tool code to avoid duplicate frameworks.
6. Keep real DRAK LLM training blocked until licensed corpora/evaluation data and owner-approved GPU compute exist.

This handoff describes the state observed at inspection; refresh HEAD and CI before each new task.

## New work started from Claude's stopping point (2026-12-24)
- ChatGPT created PR #3: [Safe multi-tool workflow execution foundation](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/pull/3).
- Work branch: `work/chatgpt/tool-workflow-foundation`.
- PR base: `drak-ai-continue` at `d311bb1887bb7eaf4c37786ce40f01a8dd5b27a6`.
- Latest PR head at handoff update: `9b13aac2719318a78e2554891bf43e3b659a7eb0`.
- Added bounded sequential `ToolWorkflowEngine` over the existing enabled `ToolRegistry`; each tool call still uses the existing permission, approval, audit, timeout, mode, and verification pipeline.
- Added `DrakAgent.executeWorkflow` as an app-level execution entry point with task and step-event recording.
- Added 10 JVM unit tests and `docs/TOOL_WORKFLOWS.md`.
- Important limitation: tests have NOT RUN on this feature branch. GitHub Actions workflows currently do not trigger automatically for `work/*` push branches; a local clone attempt was blocked because the environment could not resolve github.com. Claude should run `./gradlew :app:testDebugUnitTest :app:lintDebug --no-daemon` and manually dispatch the build + API 27/29/34 emulator workflows against the PR head when available.
- No real OPPO A3s test is claimed. No arbitrary generated code execution, workflow UI, persistent workflow templates, or self-generating executable tools are implemented by PR #3.
- Follow-on issues: [#2 DRAK Device Lab](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/issues/2), [#4 persistent Tool Factory and natural-language planner](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/issues/4).

## Claude review action when credits return
1. Read PR #1 first for the collaboration contract and shared owner-approved product direction.
2. Review PR #3 independently; run the tests and check Android/Kotlin compatibility.
3. Fix findings only in a separate `work/claude/*` branch and open a follow-up PR. Never overwrite `work/chatgpt/*`.
4. Do not merge either PR automatically; Ahmed decides.
