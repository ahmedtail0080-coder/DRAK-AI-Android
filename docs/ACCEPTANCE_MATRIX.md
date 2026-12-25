# DRAK AI — acceptance matrix (honest status)

Legend: **IT** = IMPLEMENTED AND TESTED (automated: JVM unit tests and/or emulator tests API 27/29/34 on GitHub Actions — NOT the OPPO A3s).
**INDT** = IMPLEMENTED BUT NOT DEVICE-TESTED (code exists, not verified on a real phone / real service).
**BLOCKED** = BLOCKED BY EXTERNAL RESOURCE. **NI** = NOT IMPLEMENTED.
"Emulator" never means the OPPO A3s. Nothing here was run on a real OPPO A3s.

| Area | Feature | Status | Evidence / limit |
|---|---|---|---|
| Home | Centred Dahrooga, portal, status chip (7+ states), greeting, one meeting button, bottom bar | IT (structure, states, navigation) / INDT (look & performance) | `HomeStatusTest`, `HomeUiTest`; visual quality and frame rate on OPPO unverified |
| Character | Dahrooga as 2D vector canvas rig (blink, tilt, mouth, moods, gaze) | IT (logic) / INDT (look) | **Not a designed art asset**: it is code-drawn. A real illustrated/animated asset (Rive/Lottie/sprites) needs an artist or generated art and licence; NI |
| Character | Mouth synced to real TTS boundaries | IT (state logic, fake engine) / INDT (real Arabic TTS) | emulators have no TTS engine |
| Voice | In-app Arabic STT (ar-EG→ar), text shown before send | IT (state machine) / INDT (real recognizer) | |
| Voice | Continuous voice conversation (listen→send→speak→listen, always-visible stop, auto-stop rules) | IT (`ConversationLoopTest`, 11 cases) / INDT (real mic + TTS) | |
| Nav | 5 sections, 20 pages kept | IT | `NavTest` |
| DRAK LLM | Private OpenAI-compatible server config/test, core routing only to it, cloud fallback opt-in | IT (compile + unit) / INDT (never run against a real server) | no server exists |
| DRAK LLM | Release registry, eval gate, rollback | IT (JVM) | in-memory only; not persisted/wired to UI |
| DRAK LLM | Trained weights, training run, benchmark vs other models | **NI / BLOCKED (GPU, data, licence review)** | `docs/DRAK_LLM.md` |
| DRAK LLM | Base model | Provisional: Qwen3-8B (Apache-2.0 per its HF page); Gemma rejected; Llama/Mistral licences not read; Arabic quality unmeasured | `docs/DRAK_LLM.md` |
| Meeting | Roles, multi-model rounds, summary (pre-existing) | IT (mock providers) | no real provider keys tested |
| Learning | Lesson pipeline + DB + review card; meetings propose lessons; approved → memory only | IT (unit) / INDT (UI on device) | no weight training exists (BLOCKED) |
| SD memory | SAF folder pick, AES-GCM snapshots, verify-before-rotate, fallback + sync, restore | IT (JVM: removal/full/corrupt/tamper) / INDT (real SAF + real SD card) | Keystore key lost on reinstall → snapshots unreadable (documented); lessons not in backup codec |
| Backup | JSON backup/restore (pre-existing, keys excluded) | IT | |
| QA | DRAK Device QA Bridge (debug only), JSON/TXT/HTML, PASS/FAIL/BLOCKED/NOT_RUN | IT (report model) / INDT (runner on a phone) | UI-click checks NOT_RUN: need instrumentation |
| Camera/gaze | Opt-in face tracking, indicator | IT (logic) / INDT (device) | |
| Screen share | MediaProjection flow | IT (emulator) / INDT (device) | |
| Signing | Persistent test key flow, cert gate | IT: owner configured the key; run 51645496321 (workflow_dispatch, 2026-12-24) built Debug + `.test` APKs signed with it; `apksigner` verified (v2), CERT_MATCH=OK, cert SHA-256 `cee0b95e91a8c5bfad58a6d6409cb443768c867047b5b6bab5972d2dfa754d23`. Second consecutive build: see CONTINUATION_STATUS. NOT installed/tested on a phone by me | Debug-type APK signed with the persistent TEST key; this is not a Release build |
| Release | Release variant compiles (unsigned) | IT (CI `RELEASE_UNSIGNED_BUILD`) / Release signing still NOT configured (only the test key exists) | not delivered |
| Buttons | 218-control audit | Mostly NOT TESTED individually (see `docs/BUTTON_AUDIT.md`) | |
| Perf | OPPO A3s RAM/CPU/battery | **NOT TESTED on device**; emulator `DRAK_PERF` only | |

| Microphone / camera on phone | Owner-reported 2026-12-24: both work on the OPPO A3s | OWNER REPORT (not measured by me, no device logs) | Re-test with the QA bridge on the installed APK recommended |
| DRAK LLM engine from scratch (`llm/`) | Transformer + BPE + data rules + trainer + int8 + server | IT (CPU unit tests, fixture data) | NO real weights, NO real training, no capability eval: BLOCKED BY OWNER RESOURCE (licensed data + GPU approval) |
