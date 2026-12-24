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

## New work and current review state (refreshed 2026-12-25)

### PR #3 — expanded implementation
- URL: https://github.com/ahmedtail0080-coder/DRAK-AI-Android/pull/3
- Feature branch: work/chatgpt/tool-workflow-foundation
- Base: drak-ai-continue at d311bb1887bb7eaf4c37786ce40f01a8dd5b27a6
- Inspected head: 47523ac9c43555dcf85cb990e2250297671f9490
- Current snapshot: 106 commits, 42 files, 3,669 additions and 152 deletions. This is broader than the original workflow engine PR.
- Present implementation includes the bounded registry-backed ToolWorkflow engine, typed model planner/parser, SQLite versioned catalog and run history, Arabic workflow factory panel, Device Lab / APK inspection and installer handoff, owner identity/charter, and optional PyTorch from-scratch DRAK LLM trainer/private server path.
- Do not describe this as a complete application or complete DRAK model. The LLM backend is code only: no real licensed training corpus, no actual training run, no assistant checkpoint, no owner-controlled GPU host, and no live private server. The Device Lab has not yet captured a report from the owner's real OPPO A3s.

### PR #8 — consolidated corrective and restart-safety work
- URL: https://github.com/ahmedtail0080-coder/DRAK-AI-Android/pull/8
- Branch: work/chatgpt/workflow-restart-recovery
- Base is now work/chatgpt/tool-workflow-foundation; this supersedes PR #6.
- Latest head recorded: 5af4d941a3bb57ea62a64ca24a97b07942b3ce1e
- Includes literal $fromStep Kotlin test-fixture correction, three owner identity/charter test fixes, database migration v12, process-session markers, interrupted-run recovery at app startup, and no-automatic-replay behavior. Old-process callbacks cannot append evidence or complete an interrupted run.
- Added instrumentation tests for migration from v11, same-process ownership, and restart recovery.
- Latest build run 51685173457 was IN_PROGRESS at last observation; emulator run 51685173433 was PENDING. Neither is a pass yet.
- Earlier parser-fixed head bc17d67711c0d7c66587232ee32ac2759d1e6147 produced 418 unit tests: 415 passed, 3 failed in owner identity/charter assertions. PR #8 addresses those failures; verify its own latest run.

### PR #7 — Python cache cleanup
- URL: https://github.com/ahmedtail0080-coder/DRAK-AI-Android/pull/7
- Branch: work/chatgpt/python-bytecode-cleanup, based on the feature branch.
- Removes nine tracked .pyc files and adds ignores for __pycache__/, *.py[cod], and .pytest_cache/.
- No app behavior changes. CI must still pass before merge.

### Superseded PRs
- PR #5 was closed in favor of the work/** CI branch.
- PR #6 was closed in favor of PR #8, which includes the same parser test correction and additional fixes.
- PR #1 remains the collaboration protocol PR; it has not been merged.

### CI and merge policy
- The corrected workflow build now runs on work/** pushes; do not claim test success until the exact final head's Actions are completed.
- Do not merge PR #3, #7 or #8 automatically. Merge the reviewed fixes/cleanup into the feature branch first, run unit tests, lint, NumPy LLM tests, unsigned release compilation and API 27/29/34 emulator tests on the exact resulting head, then consider PR #3 into drak-ai-continue.
- main and drak-ai-continue have not been changed by these work branches. Ahmed retains final merge and release approval.
- Never equate emulator evidence with OPPO A3s testing. The real-device Device Lab report, SD-card behavior, camera/microphone/voice/UI acceptance, signing and installation still require the owner's phone.

## Claude review action
1. Read PR #1 for the coordination contract and approved product direction.
2. Independently review PR #3 and PR #8 for Kotlin compatibility, database migration correctness, workflow session recovery, approval/audit invariants, and Device Lab privacy.
3. Run the exact current feature-head unit tests, lint, LLM tests, release compile and API 27/29/34 emulator workflows; attach run IDs and test counts.
4. Put fixes only on separate work/claude/* branches and open PRs. Never force-push or overwrite work/chatgpt/*.
5. Do not merge; Ahmed decides.
