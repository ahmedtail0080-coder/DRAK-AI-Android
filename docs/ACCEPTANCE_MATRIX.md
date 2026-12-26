# DRAK AI — acceptance matrix (honest status)

Legend: **IT** = IMPLEMENTED AND TESTED (automated: JVM unit tests and/or emulator tests API 27/29/34 on GitHub Actions — NOT the OPPO A3s).
**INDT** = IMPLEMENTED BUT NOT DEVICE-TESTED (code exists, not verified on a real phone / real service).
**PARTIAL** = implemented or demonstrated in a limited experiment, but not accepted for production.
**BLOCKED** = BLOCKED BY EXTERNAL RESOURCE. **NI** = NOT IMPLEMENTED.
"Emulator" never means the OPPO A3s. No automated result in this matrix is a real OPPO A3s test.

| Area | Feature | Status | Evidence / limit |
|---|---|---|---|
| Home | Centred Dahrooga, portal, status chip (7+ states), greeting, one meeting button, bottom bar | IT (structure, states, navigation) / INDT (look & performance) | `HomeStatusTest`, `HomeUiTest`; visual quality and frame rate on OPPO unverified |
| Character | Dahrooga as 2D vector canvas rig (blink, tilt, mouth, moods, gaze) | IT (logic) / INDT (look) | **Not a designed art asset**: it is code-drawn. A real illustrated/animated asset needs a separately licensed art asset; NI |
| Character | Mouth synced to real TTS boundaries | IT (state logic, fake engine) / INDT (real Arabic TTS) | Emulators do not prove a real Arabic TTS engine is installed |
| Voice | In-app Arabic STT (ar-EG→ar), text shown before send | IT (state machine) / INDT (real recognizer) | Real OPPO recognition, offline behavior, and Egyptian locale still need device evidence |
| Voice | Continuous voice conversation (listen→send→speak→listen, always-visible stop, auto-stop rules) | IT (`ConversationLoopTest`) / INDT (real mic + TTS) | No attached OPPO A3s QA report proving the full loop |
| Nav | 5 sections, 20 pages kept | IT | `NavTest` |
| DRAK LLM | Private OpenAI-compatible server config/test, core routing only to it, cloud fallback opt-in | IT (compile + unit) / INDT (never run against a live DRAK server) | No owner-controlled server is provisioned |
| DRAK LLM | Release registry, eval gate, rollback | IT (JVM helper tests) / PARTIAL (production wiring) | In-memory only; not persisted/wired to production brain activation or chat route |
| DRAK LLM | Real-corpus from-scratch Arabic training experiment | PARTIAL | Run 51986719695: 1,004,416 random-init parameters, vocab 4,000, 8,000 resumed CPU steps; final train loss 4.44046, validation loss 4.65138, perplexity 104.7295. Artifact 17932110927. Report says `usable_as_assistant=false`; capability suites NOT RUN; not integrated |
| DRAK LLM | Production-ready DRAK weights and six capability suites | NI / BLOCKED | No candidate passed Arabic chat, Egyptian dialect, reasoning, summary, code, and refusal-safety gates |
| DRAK LLM | Base-model candidate | Provisional: Qwen3-0.6B GGUF Q4_K_M, permitted for controlled evaluation only | Candidate is not downloaded into the repository, built for API 27, or tested on OPPO; it is pretrained third-party material, not DRAK-trained weights |
| Meeting | Roles, multi-model rounds, summary (pre-existing) | IT (mock providers) | No live provider/server keys tested |
| Learning | Lesson pipeline + DB + review card; meetings propose lessons; approved → memory only | IT (unit) / INDT (UI on device) | No automatic training on private chat/meeting data; weight-training integration is not approved |
| SD memory | SAF folder pick, AES-GCM snapshots, verify-before-rotate, fallback + sync, restore | IT (JVM) / INDT (real SAF + real SD card) | Must verify actual SD card behavior and preserve user data on device |
| Backup | JSON backup/restore (pre-existing, keys excluded) | IT | Verify lessons and all required records remain included in actual backup/restore |
| QA | DRAK Device QA Bridge (debug only), JSON/TXT/HTML, PASS/FAIL/BLOCKED/NOT_RUN | IT (report model) / INDT (runner on a phone) | UI-click checks remain NOT_RUN until an instrumented/device session records them |
| Camera/gaze | Opt-in face tracking, indicator | IT (logic) / INDT (device) | Owner previously reported camera works; no evidence report attached to this acceptance record |
| Screen share | MediaProjection flow | IT (emulator) / INDT (device) | Real Android consent, projection and rotation behavior must be tested on OPPO |
| Signing | Persistent signing identity and certificate gate | IT (CI signing self-test and certificate match) | Signed Release APK from run 51988303021 is verified in CI; certificate SHA-256 `cee0b95e91a8c5bfad58a6d6409cb443768c867047b5b6bab5972d2dfa754d23`. Not an OPPO installation test |
| Release | Release APK build and artifact verification | IT (CI) / INDT (installation) | Build run 51988303021 succeeded; GitHub Actions artifact is not the same as a public GitHub Release; real-device installation/upgrade still required |
| Buttons | Individual visible-control audit | PARTIAL | Automated coverage exists for selected controls; every visible control has not been exercised on the actual phone |
| Perf | OPPO A3s RAM/CPU/battery/heat | BLOCKED BY OWNER DEVICE SESSION | Not measured on real hardware |
| Microphone / camera on phone | Owner-reported 2026-12-24: both worked on OPPO A3s | OWNER REPORT, NOT INDEPENDENTLY VERIFIED | Attach a fresh QA report from the signed 0.3.3 APK; owner report is not a full acceptance pass |
