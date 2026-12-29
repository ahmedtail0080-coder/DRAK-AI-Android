# DRAK AI 2.1 — Acceptance Matrix (completion round)

Vocabulary: **PASS** · **FAIL** · **BLOCKED** (+ NOT IMPLEMENTED where nothing was built). PASS means a test actually ran and passed (JVM unit test, or instrumented test on an Android **emulator** API 27/29/34 in CI). PASS is never given because code or a screen exists. Mock/fake-server evidence is labelled "mock".

**Evidence commit:** `3778b23` — build run 50052530702 (unit **191/191**), emulator run 50052530853 (instrumented **81/81** on API 27, 29 and 34). Counts come from JUnit XML via `ci/test-counts.py`.
Debug APK (artifact `drakai-debug-apk`, run 50052530702): `DRAKAI-debug-3778b23.apk`, 10,374,035 bytes (≈9.89 MB), SHA-256 `d52b022aa8c0b1ee0d215f99fe314b71f1837ea8f223e5d43bb8a4a9b7c6a920`. Docs-only commits after it do not change code.

| # | Area | Status | Evidence / limits |
|---|---|---|---|
| 1 | Meetings: create/validate/run/summary, ledger, persistence, v5→v6 migration, recovery, never re-send paid/unknown calls, audit, cost report | PASS (mock providers, real SQLite) | `MeetingRunnerTest`, `MeetingCoordinatorTest`, `MeetingPersistenceTest`, `MeetingCostReportTest`, `MeetingBudgetResumeTest`. |
| 2 | Meetings screen UI interactions | PASS (emulator) | `MeetingsUiTest` (4 Compose tests incl. unknown-outcome warning dialog). Other screens have no Compose UI tests. |
| 3 | Real process kill of a running meeting | PASS (emulator, separate debug `:probe` process) | `MeetingProcessKillTest`. It kills the probe process, not the UI process; not a device test. |
| 4 | Conversations (multi, search, archive, delete, summary) | PASS (real SQLite) | `WorkReposTest`. |
| 5 | Memory (approval-only, secrets rejected, blocklist, per-project isolation, expiry) | PASS | `MemoryRulesTest`, `WorkReposTest`. |
| 6 | Projects (tasks, events, checkpoints + restore, delete detaches) | PASS | `WorkReposTest`, `FileRepoTest` (files detach). |
| 7 | Agent Orchestrator (plan → approve → run → report; stop at first failure/unknown; no auto-rerun of unknown) | PASS (in-memory + SQLite store, fake executor) | `AgentOrchestratorTest`, `PlanRepoTest`. Real tool execution through a real provider: BLOCKED (no keys). |
| 8 | Backup/restore v3 (meetings, conversations, projects, memory, usage; no keys; old versions restore) | PASS | `BackupCodecTest`, `MeetingBackupTest`, `WorkBackupTest`. **Not included:** imported file text, MCP tokens, provider keys (by design). |
| 9 | File Center: TXT/MD/CSV/JSON/DOCX/XLSX extraction with limits (size, zip-bomb, rows/cols, XXE off), truncation disclosed | PASS (synthetic files built in tests) | `FileExtractTest`. Not tested against a corpus of real-world documents. |
| 10 | PDF text extraction | PARTIAL — PASS for simple fonts and compatible ToUnicode Type0/CID fonts | Handles plain/Flate content streams, `bfchar`, `bfrange` scalar/array mappings, UTF-16BE destinations, page/inherited font resources, and `Tj`/`TJ`. Verified with a synthetic Arabic Type0/Identity-H PDF. Encrypted PDFs, compressed object streams (`/ObjStm`), image-only scans, complex layout reconstruction and unsupported CMap filters remain unsupported/approximate. No OCR. |
| 11 | File storage + search with snippets; delete removes text | PASS (real SQLite) | `FileRepoTest`. |
| 12 | Ask about a file with explicit confirmation (provider named, chars sent, truncation stated); file text treated as data | PASS for logic/UI code compile; real provider answer BLOCKED | No automated UI test; needs a provider key. |
| 13 | Image analysis: JPEG re-encode without EXIF, vision payload for OpenAI/Anthropic/Gemini | PASS for JSON shape (`VisionJsonTest`) / real vision call BLOCKED | `ImagePrep` (BitmapFactory) not exercised by a test; no real provider call. |
| 14 | Camera | BLOCKED (device) | Uses the system camera app via FileProvider (no CAMERA permission, user-initiated). Not run on an emulator or device. |
| 15 | Screen sharing (MediaProjection) | IMPLEMENTED — logic PASS (JVM), real consent/capture NOT TESTED | Built from scratch (no earlier service existed). `ScreenShareControllerTest`/`FrameBudgetTest` (JVM) cover consent/denial/stop/system-stop/no-capture-unless-ACTIVE/honest text; `ScreenShareManifestTest` (emulator) checks the manifest. The real Android consent dialog, virtual display and frame capture were NOT exercised on any emulator or phone: BLOCKED for device testing. |
| 16 | Voice dictation / TTS / STT | BLOCKED | Pre-existing code (system recognizer, OpenAI TTS/STT) never tested on device or with a real key; voice cost is not metered. |
| 17 | MCP client (Streamable HTTP; legacy handshake + modern per-request mode; JSON and SSE replies) | PASS (mock server only) | `McpClientTest`. Not run against any real MCP server. |
| 18 | MCP tools through ToolRegistry: off by default, approval on every call, never read-only/LOW from server hints, audited, tokens never audited | PASS | `McpClientTest`. |
| 19 | Context7 (official remote server preset) | Integration code PASS (mock) / real connection BLOCKED | URL `https://mcp.context7.com/mcp`, Bearer token, tools discovered not assumed. No live call made. |
| 20 | GitHub integration | PASS for pre-existing tools (not re-verified live) / live BLOCKED | `github/*` from an earlier round; needs a user token. |
| 21 | Crash reporting (local, redacted, capped) + Diagnostics report (no keys/content) | PASS | `CrashReporterTest`. |
| 22 | Update checker (release lookup only, no download/install) | PASS (mock HTTP) | `UpdateCheckerTest`. Real release lookup not run; repo may be private. |
| 23 | Usage/Cost/Budget; price form; empty price catalog → UNKNOWN | PASS | `UsageTest` + earlier. No prices shipped. |
| 24 | Audit hash chain + Keystore HMAC anchor | PASS | `AuditChainTest`, `AuditIntegrationTest`. |
| 25 | Prompt-injection posture (file/web/MCP/image text = data; no shell tool; sensitive tools need approval) | PASS by design + targeted tests for MCP/tool policy; no red-team campaign | See SECURITY.md. |
| 26 | Performance on OPPO A3s (2 GB) | BLOCKED — DEVICE | No measurement exists. |
| 27 | Real OPPO A3s test | BLOCKED — DEVICE TEST REQUIRED | Steps: `docs/OPPO_A3S_MANUAL_TEST_AR.md`. |
| 28 | Real meeting / real provider calls | BLOCKED | Needs ≥1–2 user API keys; never run. |
| 29 | Release signing | BLOCKED | Needs the owner's keystore as GitHub Secrets (`docs/RELEASE_SIGNING.md`). Workflow `DRAK AI release` stops with BLOCKED if absent. Debug signing only. |
| 30 | CI on API 27 / 29 / 34 | PASS | Counts above. |
| 31 | Debug APK + SHA-256 | PASS | Above. |

**Verdict: DRAK AI 2.1 is NOT COMPLETE.** Remaining: real MediaProjection consent/capture acceptance on a physical device; audio-file transcription (not implemented); unsupported PDF variants listed above; and every item marked BLOCKED (real keys, a real device, or owner signing/upgrade acceptance).

---
## First-stable-build order (2026-12-18) — status

Identity stays **DRAK AI** (no Dahrooga/Saadoun: the newer order forbids them; the earlier rebrand order was discarded, nothing of it was committed).

**CI state is BLOCKED by GitHub, not by code:** runs after commit `5c98831` fail before starting with *"recent account payments have failed or your spending limit needs to be increased"* (Billing & plans). Last fully verified code commit: `698aae8` — build run 50185518634: unit **198/198**, Lint **0 errors** (19 warnings, 17 info), OSV dependency audit **0 known vulnerabilities in 86 artifacts**. Emulator run 50185518588 on `698aae8`: **85/86** on API 27/29/34; the one failure was my new export-surface test tripping on an exported androidx library receiver (test bug, not an app hole). Fixed in `5c98831` — **not yet verified by CI**.

| Item | Status |
|---|---|
| Launcher problem (returns to DRAK AI after leaving apps) | IMPLEMENTED BUT NOT FULLY TESTED — HOME filter removed from the main activity; optional disabled `activity-alias` + Security switch; Back leaves the app; `LauncherRoleTest` written (not-a-candidate by default, opt-in toggles, no boot receiver, icon exists) — passed on 698aae8 except the export test. A home choice already saved by Android must be changed in system settings (Settings › Default apps › Home app); updating does not change it. Real OPPO A3s: BLOCKED. |
| HIGH vuln: `MainActivity` exported, `EXTRA_COMMAND` ran the agent for any app | FIXED (`82d3da5`), export-surface test added |
| MEDIUM: unbounded HTTP bodies, redirects re-sending custom key headers, provider error bodies not redacted | FIXED (`9ec4163`), `HttpBoundsTest` passed (unit 198/198) |
| Lint error (`StateFlow.value` in composition, MeetingsScreen) | FIXED minimal, no behaviour/design change; lint 0 errors on 698aae8 |
| Holographic face (`CoreFace`, 2D canvas) with states IDLE/LISTENING/THINKING/SPEAKING/EXECUTING/WAITING_APPROVAL/OFFLINE/ERROR/SUCCESS | IMPLEMENTED AND TESTED for state logic (`CoreFaceTest`); visuals NOT seen on a device |
| Face reacts to real speech? | PARTIAL — mouth pulses on real TTS word-boundary events (`onRangeStart`, engine-dependent); otherwise a labelled estimate. Not lip-sync. Not tested with a real TTS engine. |
| Animation stops in background / Lite mode | IMPLEMENTED BUT NOT FULLY TESTED |
| Meeting Room preserved | All meeting tests still in the suite and passing (unit 198/198; emulator 85/86 with the only failure being the new export test). No meeting logic/UI/data changed except the lint fix above. |
| Dependency scan | PASS on 698aae8 (OSV.dev, 86 artifacts); 8 outdated-version lint warnings remain |
| Screen sharing (MediaProjection) | Implemented; device test pending (see row 15) |
| PDF Arabic / CID fonts | PARTIAL — compatible ToUnicode maps covered by `FileExtractTest`; other embedded-font layouts and scans remain unsupported |
| Audio-file transcription | NOT IMPLEMENTED — no audio file is uploaded to a provider |
| Real providers, voice, camera, OPPO A3s, signing | BLOCKED (keys / device / owner keystore) |
| Dahrooga face + expressions (2D) | PASS (JVM mapping + emulator wiring on 27/29/34); look/performance on OPPO A3s NOT TESTED |
| Charter: local stop/forget, reply review, unverified-claim warning | PASS (deterministic JVM tests) |
| Persona kill switch, humor setting, honest voice status | PASS (emulator); real Egyptian TTS NOT TESTED |
| Persona cannot start camera/screen share, grants no permission | PASS (structural + emulator) |
| Voice: mic denial/grant, no Arabic TTS fallback | existing dictation/speaker tests; Egyptian voice on device NOT TESTED; external voice provider NOT STARTED |
| Camera vision (phase B) | Implemented; API 29/34 each SKIPPED 1 camera test; real cameras NOT TESTED |

| Voice: mic denial, TTS Arabic availability, no recognizer, stop during speech | PASS on JVM (Mock engine, 23 tests added); emulator SpeakerTest PASS (real engine status only); Real Device NOT TESTED |
