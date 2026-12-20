# CONTINUATION_STATUS (DRAK-AI-Android)

Resume point for any session. Work branch: `drak-ai-continue` (from `main` @ `800547f09aed765925c3b4d116eb5b60e4d16b30`). The old private repo DRAK-CORE is not touched.

## Baseline (verified by CI on 800547f, per owner's report)
Unit 198/198; emulator 86/86 on API 27/29/34; Lint 0 errors / 19 warnings / 17 info; OSV audit 0 known vulns (86 artifacts). Emulators are NOT a real phone; fake servers are NOT real services.

## This session
- `62d6bae` GitHub read-side completion: commits, PRs, directory listing, file read (text only, ≤1 MB, 20k chars, path traversal rejected), run jobs with failed step names, artifacts with SHA-256 digest, verified artifact download to app cache (never installs). 6 new tools via ToolRegistry (download needs approval). Tests: `GitHubApiExtendedTest` (MockWebServer — mock only). CI on `84cedf4` (same code + CI trigger fix): build run 50276639791 — unit **203/203**, Lint 0 errors (19 warnings, 17 info), OSV 0 known vulns (86 artifacts); emulator run 50276639751 — **86/86** on API 27, 29, 34. APK `DRAKAI-debug-84cedf4.apk`, 10,406,891 bytes (≈9.92 MB), SHA-256 `340870f027c668160e1cf84946f89f6b4664b74cb3e160ce4e69175db26dc44e`. Live GitHub use with a real token: BLOCKED (not tested).

## Not done / next (in order)
1. Read CI of the branch; fix failures.
2. Screen sharing (MediaProjection) — implemented in this branch (consent via Android dialog, foreground service + notification, in-app banner with stop, one user-requested still frame attached as pending image; never auto-sent). Real-device/consent flow NOT yet tested; CI results recorded below once run.
3. Audio-file transcription — not implemented.
4. PDF Arabic (CID/embedded fonts) — not implemented; PDF extractor is best-effort for simple PDFs.
5. Workspace: diff/preview before write — DONE (see "Stage 0" below).
6. Real-device (OPPO A3s), real-provider, Context7/MCP live, release signing: BLOCKED (owner keys/device).

## Owner decisions needed
- Release keystore as GitHub Secrets (see docs/RELEASE_SIGNING.md).
- API keys / a real device for live tests.

## Stage 1 result — MediaProjection screen sharing (commit fce1045 on drak-ai-continue)
- CI build run 50455956841 (success): unit 228/228 passed, lint 0 errors / 20 warnings / 17 info, OSV audit 86 artifacts, 0 known vulnerabilities.
- Emulator run 50455956851 (success): API 27, 29, 34 all passed (includes `ScreenShareManifestTest`).
- APK `DRAKAI-debug-fce1045.apk`, 10,456,266 bytes, SHA-256 `44c92937e4c24b20122d18e228726b68773749edb8de57efd9a79dcad0bd4dae`, artifact 17296278222.
- NOT tested: the real Android consent dialog, virtual display and frame capture (no emulator/phone test drives them); no OPPO A3s test. Lint ForegroundServiceType is suppressed on one call because lint reports a false positive although the manifest declares the type.

## Stage 0 result — Workspace diff preview / safe write (commit 70dbc26 on drak-ai-continue)
- Every replacement of an existing file (editor save, restore, agent tools) goes through `workspace/ChangeGate`: propose (no write) → explicit approval or cancel → apply re-reads the file and rejects a stale preview (SHA-256 version bound to the document) → backup is created first (even for an empty file; a failed backup blocks the write) → write → read-back → automatic rollback on mismatch. Restore is also previewed first.
- Agent: `write_project_file` and `restore_project_checkpoint` only propose (return diff + proposalId); `apply_project_change` needs approval and the approval dialog shows the diff.
- CI build run 50352659427: unit 213/213 (10 new `ChangeGateTest` cases: original unchanged before approval, stale rejected, no replay, backup for empty file, rollback, restore after write), lint 0 errors, OSV 0 vulns; emulator run 50352659566: API 27/29/34 success.
- NOT tested: real SAF provider behaviour on a phone (tests use an in-memory store; SAF paths verified only by compilation/lint), UI dialogs by hand.

## Order of 2026-12-20 (comprehensive) — Stage A: foundation audit (commit a6a7674)
Findings fixed: (1) ChangeGate read files with lossy UTF-8 decoding, so editing a non-UTF-8 file would silently corrupt it → the replacement path now uses strict decoding and refuses such files; (2) rollback result was not verified → now verified and reported honestly (backup id given when it fails); (3) concurrent applies → serialized in-process; (4) truncated approval preview hid how many changes were not shown → now states shown/total; (5) apply output includes old/new SHA-256 prefixes; (6) screen-share service ignored a second START while active → guarded.
Known limit (documented, not fixable): SAF has no compare-and-swap, so a write by another app between the version check and the write cannot be excluded; mitigated by backup + read-back.
Lint ForegroundServiceType suppression reviewed: the 4-argument `ServiceCompat.startForeground` passes the mediaProjection type and the manifest declares it, so the suppression is justified (manifest test on API 27/29/34).
CI build run 50608206979: unit 232/232, lint 0 errors / 20 warnings / 17 info, OSV 86 artifacts 0 vulns; emulator run 50608206984 success on API 27/29/34.
NOT started yet (in order): MediaProjection extra tests (rotation/tab switching), dual-camera vision, Dahrooga character states, DRAK Studio, Video Studio, Learning & Research, real-device tests (blocked: no device/keys/keystore).
