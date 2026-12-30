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
4. PDF Arabic (CID/embedded fonts) — PARTIAL, merged by PR #23 (`3b0d316`): compatible Type0/CID fonts with embedded ToUnicode CMaps are decoded (`bfchar`/`bfrange`, `Tj`/`TJ`, page and inherited resources, including Flate CMaps). Latest CI: 427/427 unit tests, 41/41 engine fixtures, API 27 140/140, API 29 139 passed + 1 skipped, API 34 140/140; signed APK and API 27 install/upgrade PASS. Physical OPPO A3s remains untested. See `docs/PDF_TOUNICODE_2026-12-29.md`.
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

## Order of 2026-12-20 (phase 2) — Phase A (screen share tests) and Phase B (camera vision)
**Phase A** (commit 238b932, CI build 50609328690 / emulators 50609328703): unit 243/243, emulators 93/93 on API 27/29/34, lint 0 errors. Fixed: controller stuck on "stopping" when the service had no live session; VirtualDisplay/ImageReader now resized on rotation. Matrix of tested vs device-only: `docs/SCREEN_SHARE_VERIFICATION.md`.

**Phase B** (HEAD 05c7701; CI build 50610755818, emulators 50610755789): CameraX 1.3.4 vision screen (new tab "الرؤية").
- Implemented: pure state machine `camera/VisionController` (STOPPED / REQUESTING_PERMISSION / RUNNING / SWITCHING / CAPTURING / ERROR / UNAVAILABLE), lens selection from the lenses the device really reports (one lens at a time, never assumed dual), live preview, manual capture (in-memory, rotated, downsized ≤1280 px, queued as the pending image; nothing sent), release on leaving the screen / backgrounding / permission withdrawal / camera error, visible "camera on" indicator, audited stages (no image data). Analysis reuses the existing provider path with a per-send confirmation; "interactive vision" needs its own time-limited consent for one provider, sends one still every 5 s (8 s on low-RAM mode), stops after 5 min. CAMERA permission is requested only on a user tap (the Files screen camera button now asks first, because declaring CAMERA makes the system camera intent require it).
- Results: unit 262/262 (19 new camera tests), lint 0 errors / 24 warnings / 17 info, OSV 105 artifacts 0 known vulns (CameraX added); emulators: API 27 97/97, API 34 97/97, API 29 96 passed + 1 skipped (the emulator camera could not open there — the test skips honestly).
- Found while testing: `pm revoke CAMERA` from inside the test kills the app/test process (test bug, fixed).
- APK `DRAKAI-debug-05c7701.apk` 12,422,259 bytes, SHA-256 `963f0daf7345e633cd13a38ecc18db4cd0e3b84448bdc82a36470ac54e343a57`.
- NOT proven: image quality and real front/back cameras on an OPPO A3s, camera-in-use conflicts, real permission-dialog flow, low-memory behaviour, battery/heat, real provider vision replies (no API keys used). Emulator cameras are virtual.
- Not started (by order, after delivery of this phase): Dahrooga character, DRAK Studio, Video Studio, Learning & Research.

## Phase C — Dahrooga (code commit 2a58bbc; start point d40e56f)
Implemented: `orb/Dahrooga.kt` (2D face), `orb/DahroogaMood.kt` (state mapping + director), `ai/Charter.kt` (local commands, reply review, persona prompt, voice style), persona kill switch + humor + voice status in Settings, `CharacterFace` used in chat and launcher home, charter applied to every agent reply, TTS probing Egyptian Arabic and per-reply delivery. Docs: `docs/DAHROOGA_CHARACTER_SPEC.md`, `docs/DAHROOGA_VERIFICATION.md`, MASTER_BUILD_ORDER amendment (branch + 2D character decision).
CI: build 50689610820 — unit 282/282, lint 0 errors / 25 warnings / 17 info, OSV 105 artifacts 0 vulns. Emulators 50689610821 — API 27 103/103; API 29 102 pass + 1 skipped; API 34 102 pass + 1 skipped (camera test, emulator camera cannot open). APK `DRAKAI-debug-2a58bbc.apk` 12,455,027 bytes, SHA-256 `7ed7da4ca18aea6b4e44e9af6c2a085331a0dea59bb59f38a2a0a8a9117a7d62`.
Debugging notes: three CI cycles went to (1) a missing `Charter.` qualifier, (2) charter false positive on "مش عندي وعي" and a missing feminine stop form (found by my own tests), (3) a flaky emulator UI test (tab scrolling) replaced by view-model-driven tests.
Not tested on a real phone: everything visual/audio, performance, battery. No DRAK Studio / Video Studio / Learning work started.


## Phase C voice tests (code commit d0f779d, build run 50762693340, emulator run 50762693305)
Added `VoiceLifecycleTest` (23 JVM tests) and fixed 3 voice defects (stale TTS callbacks, false "Egyptian" label, Arabic text to a non-Arabic voice). Unit 305/305, lint 0 errors/25 warnings, OSV 105/0; emulators API 27 103/103, API 29 and 34 102 pass + 1 skipped (camera). APK `DRAKAI-debug-d0f779d.apk` 12,455,027 bytes, SHA-256 `77639096e04166767a3a05a2e513c17df884d5e179c478b2f098c0f4fe51c15a`. Real-phone voice tests still pending.

## UX/voice review pass (code commit b089251; build 50894880733, emulators 50894880773)
Implemented: in-app SpeechRecognizer dictation (`voice/Dictation.kt`, `AndroidSpeech.kt`, `ui/ListeningBar.kt`; no external Google dialog; ar-EG then ar; partial/final; stop/cancel; mic closed when the app leaves the screen; text goes to the input box, never auto-sent), 5-section navigation (`ui/Nav.kt`, all 19 screens kept as sub-pages), simplified chat (advanced options collapsed, voice test button, voice-install guide, send guard `ask()` returns accepted/duplicate/blank, failed text restored), Dahrooga motion (tilt, gaze drift, blink, touch smile, laugh no longer moves the mouth like speech), Dahrooga shown in the meeting room, diagnostics buttons renamed/with progress and time, "تحديث النماذج" renamed "تحديث المشاركين".
Results: unit 323/323, lint 0 errors/25 warnings, OSV 105/0, emulators API 27 103/103, API 29 102+1 skipped, API 34 103/103. APK `DRAKAI-debug-b089251.apk` 12,487,795 bytes, SHA-256 `e3a71ad0f0483bd434717c0f84b8f1e9b87d1706ca4c74ad48ae75e8447e6eb4`.
NOT done / NOT tested: real-phone tests of everything above; real in-app recognition (depends on the device's recognition service/internet); live voice-chat mode (not implemented); real remote model-list refresh (not implemented; button renamed instead); camera-to-provider analysis re-test; per-button device audit (`docs/BUTTON_AUDIT.md` lists 218 controls, none individually verified); performance/memory on OPPO A3s.

## Phase C closing pass (code commit 8cf9531; build 50904124058, emulators 50904124121)
Added: opt-in local face-position tracking (`camera/GazeTracker.kt`, `FaceGaze.kt`, `ui/FaceTrackingEffect.kt`; android.media.FaceDetector, front camera, ~4 fps, 60x80 grayscale, nothing stored/sent, lifecycle-bound, off by default; real-phone accuracy NOT TESTED), spoken replies default ON when an Arabic voice is Ready, retry button in the listening bar, meeting-room notes, new Compose UI tests (113 instrumented), `docs/DEVICE_TEST_PLAN_OPPO_A3S.md`, BUTTON_AUDIT update.
Results: unit 331/331, lint 0 errors/25 warnings, OSV 105/0, emulators API 27 113/113, API 29 112 + 1 skipped (camera), API 34 113/113. APK `DRAKAI-debug-8cf9531.apk` 12,504,179 bytes, SHA-256 `b1c060b200db5431bc2d67fc8dad1764b5c625fe5ee6256c5f7f665df8214670`. Rollback branch on GitHub: `rollback-pre-ux-review-1d392c6` (tags cannot be pushed through this proxy).

## Signing fix (code commit c595190; build 51009349796, emulators 51009349720, self-test 51009350129)
Problem confirmed in code: debug APKs used the runner's per-run `debug.keystore`. Fixed: Gradle signs with `DRAKAI_TEST_*` env (persistent test key from GitHub Secrets), `apk` job delivers only after `apksigner` verification and comparison with the reference digest `DRAKAI_TEST_CERT_SHA256`; separate-package test APK (`com.drak.ai.test`); `tools/make-test-keystore.sh` for the owner; `docs/SIGNING_AND_UPDATE.md`.
Mechanism proof (throw-away keys, self-test workflow): same key → identical cert in two consecutive builds; different key → different cert; wrong reference rejected; emulator API 27: same-cert update keeps data, different-cert update refused with INSTALL_FAILED_UPDATE_INCOMPATIBLE.
STATUS: persistent key NOT configured → `apk` job = BLOCKED (no APK delivered by design). Owner must run tools/make-test-keystore.sh once. The signer of previously delivered APKs cannot be recovered.
Tests on c595190: unit 331/331, lint 0 errors/25 warnings, OSV 105/0, emulators API 27 113/113, API 29 112 + 1 skipped, API 34 113/113. One earlier emulator run (5d8e6b3, API 34) failed a single DahroogaUiTest once and passed on rerun: treat as an intermittent emulator flake, not yet root-caused.

## Round "final comprehensive order" (12-22 23:18) — progress log
- Start HEAD `187e951`; main unchanged at `800547f`.
- `961ebb2`: `brain/ModelRegistry.kt` (register, EvalGate, activate, rollback), `brain/BrainStatus.kt` (no silent cloud fallback), `learning/LessonPipeline.kt` (candidate→verified→approved→training, source rights, secrets redacted), `storage/ResilientStore.kt` (primary SD / internal fallback, pending sync). CI: unit 365/365, emulators 27/29/34 green (112+1 skipped camera on 29/34), lint 0 errors, OSV 0 vulns.
- Docs: `docs/DRAK_LLM.md` (no weights exist; no training run; base model not finally chosen).
- NOT DONE yet: Android SAF `BlobStore` implementation + UI for SD folder choice; encrypted SD content; wiring brain/lessons into the meeting room + UI; new home screen per reference image; DRAK Device QA Bridge; API 34 flaky test root cause (diagnostics only); continuous voice mode; remote model list refresh; Release build; signed APK (waits for user key setup).
- Signing: still waiting for the user to run `tools/make-test-keystore.sh` in Termux; no APK is delivered until cert match is verified.

## Round "final comprehensive order" — closing state (12-23)
HEAD `ef387d8` (+ this log commit). main unchanged (`800547f`). CI on `ef387d8`: unit 392/392; emulators API 27 122/122, API 29 121 + 1 skipped (camera), API 34 122/122; lint 0 errors; OSV 0 vulns; release variant compiles unsigned (BLOCKED for signing).
Done: home screen, SD memory (SAF + AES-GCM + fallback), lessons wired to meetings, QA bridge (found and fixed a real Keystore IV bug), continuous voice loop, DRAK LLM private-server path + licence review, API 34 flake root-caused to the test harness (instrumentation-thread StateFlow flips; main-thread flips pass a 36-flip stress on 27/29/34).
Not done: designed art asset for Dahrooga, real-device tests (OPPO A3s), real server test of DRAK LLM, trained weights, signed APK (owner key), button audit completion, SD on a real card, lessons in backup codec.

## Round 2026-12-24 (new comprehensive order, restated requirements)
- Start HEAD `1b5f7ca`; main unchanged `800547f`. Emulator matrix on `1b5f7ca` (run 51400484081): API 27 122/122, API 29 121 + 1 skipped (camera), API 34 122/122 — a second consecutive green matrix with the main-thread persona flips (supports the harness-race diagnosis; still not absolute proof).
- Owner configured the persistent TEST signing key. Run 51645496321 (workflow_dispatch, 2026-12-24T18:38Z, SHA `1b5f7ca`): build job green (unit 392/392, lint 0 errors / 21 info / 28 warnings, OSV 105/0); `apk` job green: `DRAKAI-debug-1b5f7ca.apk` 12,651,794 bytes SHA-256 `554ec6a6ae7377d0b17278b185d8a56486d52a500417f1d02793a3246b6f107a`; `DRAKAI-debug-test-package-1b5f7ca.apk` (package `com.drak.ai.test`) 12,651,806 bytes SHA-256 `fc326916c3b7163ccd3bcca42a8557846326c8a5cd5742469443343c76892010`; both `SIGNATURE_VERIFY=OK`, `CERT_MATCH=OK`, cert SHA-256 `cee0b95e91a8c5bfad58a6d6409cb443768c867047b5b6bab5972d2dfa754d23`. These are Debug builds signed with the persistent test key, not Release.
- Owner report (2026-12-24): microphone and camera work on the phone. Recorded as owner-reported, not as my measurement.
- Second consecutive build, run 51658038438 (push, SHA `bcc5754`, docs only): unit 392/392, OSV 0 vulns, emulators (run 51658038442) API 27 122/122, API 29 121 + 1 skipped, API 34 122/122. `apk` job: both APKs `CERT_MATCH=OK`, cert SHA-256 identical to the first build (`cee0b95e…754d23`). `DRAKAI-debug-bcc5754.apk` 12,651,794 bytes SHA-256 `93ffb8d9f5eaa111b4d69b2e95e3cdadff552ba6033352fdd2ef682f734d912c`; `DRAKAI-debug-test-package-bcc5754.apk` 12,651,806 bytes SHA-256 `b0c2bd64b0bcd8b8bec5839e3f365ca5f627edf0e734015e668aa687568bf070`. Artifact `drakai-debug-apk` (id 17796374623) of run 51658038438. Still NOT tested on the OPPO A3s by me.

## Round 2026-12-24 (order 2: from-scratch DRAK LLM + Release)
- Start `002a8e5`. New: `llm/` (see docs/DRAK_LLM.md, docs/DRAK_LLM_TRAINING.md); Qwen3-8B plan withdrawn. Local result: 11 engine tests pass; fixture run 57,648 params, val loss 5.733 → 0.321. CI step prints `LLM_TEST_COUNTS`.
- Release: `assembleRelease` now signed with the owner's persistent key when present (versionName 0.3.0, code 3); apk job delivers `DRAKAI-release-<sha>.apk` after apksigner + cert match + aapt2 badging.
- CI on `c0b3da9`: build green (unit 392/392, LLM engine 11/11), emulator workflow green, signing self-test green. `apk` job (run 51662193328): `DRAKAI-release-c0b3da9.apk` 9,358,320 bytes, SHA-256 `33e4a4144a6da48e7f1a29a552a29024bb3ec1ef414dfda01767f9fcf2223221`, package com.drak.ai, versionCode 3 / 0.3.0, not debuggable, signed with the persistent key (cert `cee0b95e…754d23`, CERT_MATCH=OK). Artifact `drakai-debug-apk` (id 17799846160) also holds the two debug APKs. Signed with the owner's TEST-named persistent key designated by the owner as the release identity; same cert as the earlier debug APKs, so it updates them in place. NOT installed or tested on the OPPO A3s by me; update-over-previous proven only on the emulator in the self-test with throw-away keys.

## 2026-12-25 owner-pushed: supervised learning meetings (teacher + learner Dahrooga), up to `7e15850`
Verified at HEAD `7e15850`: build + apk jobs green, emulators API 27 123/123, API 29 122 + 1 skipped, API 34 123/123, OSV 0 vulns, CERT_MATCH=OK. Release `DRAKAI-release-7e15850.apk` SHA-256 `dd8535b77fc412e177f48fc6ef0c4dc2b6909cb6893c7b63808b557250fc0698`, run 51761543319, artifact `drakai-release-apk` (id 17838668553).
Code check: a learning session requires a positive spend cap + currency before any model request (`MeetingRunner.kt` validation); lessons from learning meetings are stored as reviewable candidates with `LessonRights.MEETING` (retrieval only, NOT weight training) in `LessonPipeline.fromLearningMeeting`. No real two-provider session has been run by anyone yet; the learner defaults to Gemini only when the owner has configured it (external provider = data leaves the phone, the UI discloses it).

## 2026-12-26 phone findings (0.3.1 installed and opened on the OPPO A3s by the owner)
- Reported: (1) brain "not configured" message — expected: no DRAK server is configured and cloud fallback is off; the app correctly refuses to send to a company. (2) Arabic TTS data not installed on the phone.
- Changes: TTS status now names the engine(s) found and the exact settings path, with buttons «إعداد صوت العربية» / «إعادة فحص الصوت» (re-probes on return from settings; unit-tested with a fake engine). Brain test now diagnoses stage by stage (not configured / server unreachable / key rejected / model name missing / inference failed / answered) and shows the model's real answer to an Arabic question; success proves text came back, not good reasoning. New docs/LOCAL_MODEL_TERMUX.md: run Qwen3-0.6B Q4_K_M with llama-server in Termux on the phone itself (loopback HTTP already allowed) — NOT executed by me. Python: resumable training state (bit-identical resume test) and `python3 -m drakllm.cli train-text MANIFEST OUT` for the ~1M-parameter / 4000-token Arabic experiment; it needs the owner's LICENSED Arabic text (5–20 MB) because this sandbox has no network to fetch any, so NO Arabic training has happened.

## 2026-12-27 — 0.3.3
- Resume: strict CLI resume (owner) + integration tests through `run_text` (37 engine tests OK).
- BPE trainer made incremental (identical merges verified; hours -> ~2 min).
- Real Arabic training run on Arabic Wikipedia (CC BY-SA 4.0): see docs/DRAK_LLM_ARABIC_RUN.md. Result is a weak 1M-parameter language model, NOT an assistant.
- BrainDiagnoser hardened (HTTP-status anchored, 404 model, think-only/non-Arabic answers); version 0.3.3 / versionCode 6.
- Not done: local model on the phone, any test on the real OPPO A3s, Arabic TTS data on the phone, public GitHub Release (needs owner approval).

## 2026-12-27 (later)
- `llm/drakllm/evaluate.py`; run 2 training on 6 dump parts / 18 MB / 12000 steps: val ppl 104.1, test ppl 101.5, top-1 20%; still not an assistant. Details: docs/DRAK_LLM_ARABIC_RUN.md.
- CI on `06e1e89`: unit 412/412, engine 41 tests OK, OSV 0/105, Lint 0 errors, emulators 8.1: 123/123, 14: 122+1 skipped, 10: 122+1 skipped, API 27 install/upgrade PASS.


## 2026-12-29 — Daghara holographic evolution (feature branch, in progress)
- Created `feature/daghara-holographic-evolution-2026-12-29` from the verified `drak-ai-continue` baseline `8fddbe0` (0.4.1 / code 8). No changes to `main`, the base branch, `llm/`, training data, signing secrets, or frozen Claude work.
- Confirmed Claude PR #20 had already been merged into the baseline; camera permission and meeting focus fixes were not reapplied.
- Added a low-cost holographic stage to structured meeting detail: Dahrooga remains visible; participant cards use stored/actual engine statuses; timeline is built from persisted messages and provider-call ledger timestamps. The structured `AiProvider.reply` path is text-only, so original participant audio, generated images/files, and tool invocation events are explicitly labelled unavailable rather than fabricated.
- Added an explicit local-device-only speech action for reading a participant's saved text. It bypasses cloud TTS even when cloud speech is enabled.
- Added local `ImprovementAdvisor` analysis for recent redacted tool logs. It reports repeated failures/timeouts/unverified outcomes, excludes user denials as defects, and only recommends; it cannot run tools or change files.
- Added JVM tests for timeline integrity and improvement-analysis rules. **These tests have not run yet.** Build, lint, OSV, API 27/29/34 emulator tests, signed Release artifact, and OPPO A3s measurements remain pending.


## 2026-12-29 — live meeting attachments and tool governance (feature branch; CI pending for latest head)
- The holographic feature branch is isolated from the base branch and remains a draft PR (#21). It includes the live/structured holographic stage, true participant activity states, audio-volume control, local self-review plans, 40-tool contract audit and evidence-based log coverage.
- Live meeting image attachments: local ImagePrep, no EXIF/GPS, preview and recipient-by-provider-capability check, explicit send confirmation, provider/server privacy disclosure, and in-memory cleanup after completion/interruption. Image bytes are not stored in SQLite.
- Live meeting document attachments: Android OpenDocument picker; local FileExtract for text/CSV/JSON/DOCX/XLSX and best-effort PDF; input capped at 8 MB and extracted text at 20,000 characters. Only extracted text is sent after explicit confirmation; the raw file is never uploaded. Content is wrapped as untrusted JSON data, recipients are explicit, and transient text is purged on completion/interruption. SQLite persists no document payload.
- PDF limitations remain: encrypted/scanned PDFs, object streams, embedded/CID fonts (frequent in Arabic PDFs), and unusual encodings may be unavailable or incomplete. The UI passes through the extractor's note/truncation flag; no claim of full extraction is made.
- New JVM coverage in MeetingTest: 19 tests, including selected-recipient delivery, untrusted document wrapping, and immediate transient cleanup. UI test checks both image and document attachment controls.
- Latest CI evidence before document attachment changes: on head 3268a06381ee0fd372fcd305974fd0b82728c7ca, unit 455/455 passed; DRAK LLM engine 41/41 fixture tests passed; lint 0 errors / 28 warnings / 23 info. API 27 and 34 emulator jobs passed; API 29 emulator did not reach tests because Maven Central returned HTTP 429 while resolving com.google.auto.value:auto-value-annotations:1.6.3. Signed APK job was still building at last check. These results do not apply to the subsequent document changes; rerun CI on the new head before claiming them.
- No changes to main, drak-ai-continue, llm/, Arabic training data, signing secrets, or frozen Claude work. No merge or public Release performed.
## Owner order 2026-12-29 — pause DRAK LLM training, finish Android features
- Starting point: `drak-ai-continue` at `8fddbe0`, DRAK AI 0.4.1 / versionCode 8.
- Owner explicitly requested freezing the from-scratch model work while the Android app is completed.
- The previous model experiment and its run reports are preserved. The Arabic training Actions workflow is disabled; no training job is running or scheduled by this work.
- Verified baseline workflows on `8fddbe0`: build/APK/API 27 install-upgrade run 52520330619 SUCCESS; emulator API 27/29/34 run 52520330719 SUCCESS; signing self-test run 52520330706 SUCCESS. These are baseline results only.
- Chat copy and safe tap-to-open HTTP/HTTPS/`www.` links are implemented and merged by PR #22 (`29801de`). Latest validation: API 27 140/140, API 29 139 passed + 1 skipped, API 34 140/140; build, signed artifact verification and API 27 install/upgrade passed. Physical OPPO A3s acceptance remains pending.
- Physical OPPO A3s tests, real provider calls, Arabic TTS installation and any model inference on-device remain separate acceptance items; emulator results do not prove them.


## 2026-12-29 freeze enforcement
- Commit `2766663` on `drak-ai-continue`: removed the DRAK LLM training workflow from GitHub Actions' active workflow directory.
- Preserved the original workflow as `docs/archived/drak-llm-arabic-train.yml.disabled` and added `docs/DRAK_LLM_TRAINING_FREEZE.md`.
- No training, corpus preparation or checkpoint-writing workflow is active.


## 2026-12-29 — merged Android increments

- PR #22 merged as `29801de993552e9ba153aacc2eca711fa0045fda`: per-message clipboard copy, safe tap-to-open web links, URL parser and Compose interaction tests. DRAK LLM training remains frozen.
- Chat CI: build + signed artifact + certificate check + artifact re-verification + API 27 install/upgrade PASS; emulators API 27 140/140, API 29 139 passed + 1 skipped, API 34 140/140.
- PR #23 merged as `3b0d3161f0e712d77831ffa82bbbc74ee33213ce`: compatible Type0/CID ToUnicode PDF extraction, including `bfchar`/`bfrange`, `Tj`/`TJ`, inherited page resources, two Arabic regression fixtures and updated UI/acceptance docs. Latest PR CI: unit 427/427; engine fixtures 41/41; Lint PASS; OSV 105 artifacts / 0 known vulnerabilities; API 27 140/140; API 29 139 passed + 1 skipped; API 34 140/140; signed artifact certificate match + artifact re-verification PASS; API 27 install/upgrade and existing-data preservation PASS. APK SHA-256 `49b7d799f600cfb3038b4a4dabfdc48582c318c58190245a1e00871ac78af948`, `CERT_MATCH=OK`. Public GitHub Release was intentionally skipped; no physical OPPO A3s installation has been performed.
- No statement above represents physical OPPO A3s acceptance, Arabic TTS/provider acceptance, or real MediaProjection capture.
