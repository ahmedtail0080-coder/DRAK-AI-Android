# DRAK AI — Personal AI Environment for Android

DRAK AI is an Android application under active development toward a personal AI operating environment, not a single-provider chat wrapper.

- **Repository:** \`ahmedtail0080-coder/DRAK-AI-Android\`
- **Work branch:** `main`
- **Android project:** `./`
- **Application ID:** \`com.drak.ai\`
- **Minimum Android:** 8.1 / API 27
- **Approved UI:** lightweight blue/white 2D DRAK Core Orb
- **3D character:** permanently out of scope

See [MASTER_BUILD_ORDER_2.1_FINAL.md](MASTER_BUILD_ORDER_2.1_FINAL.md) for the product contract and [ARCHITECTURE.md](ARCHITECTURE.md) for implementation boundaries and gaps.

## Current verified implementation

| Area | Implemented | Boundary / remaining work |
|---|---|---|
| Android UI | Kotlin + Jetpack Compose, minSdk 27 | Physical OPPO A3s validation still required |
| DRAK Core Orb | State-driven 2D Compose Canvas and low-resource mode | No 3D avatar or game engine |
| Chat | Text conversation, persistent history and agent connection | Requires a configured reachable provider |
| Voice input | Android speech-recognition intent with microphone permission | Not continuous full-duplex; depends on device recognition service |
| Voice output | Android TextToSpeech wrapper with state and stop | Installed TTS engine and Arabic voice data vary by device |
| Providers | OpenAI, Anthropic, Gemini and user-configurable OpenAI-compatible endpoints | Real cloud use requires credentials; local endpoint requires a reachable local server |
| Model routing | Capability-aware ranking, optional fallback and text-only compatible providers | Price/speed tiers are heuristics, not live price quotations |
| Meetings (structured) | Tab "الاجتماعات": create/edit/run/stop/resume, roles, manager plan (visible fallback), conflict check, bounded objections, structured summary, SQLite persistence, recovery after kill, idempotent paid calls, per-participant/round cost | Never run against a real provider or a real device; Compose UI not UI-tested; not in JSON backup |
| Free-form meeting room | Dynamic provider roster, sequential turns, bounded debate, repetition guard, interruption | Meeting voice relay is sequential TTS/playback/STT and uses OpenAI audio; not a live full-duplex conference |
| Agent | Tool loop, persistent task/event records, READ_ONLY / PROPOSE / EXECUTE and approval flow | No unrestricted shell or arbitrary model-directed code execution |
| Standard tools | App discovery/open, notes, tasks, timer, settings, device information and memory | Tool registry is an allow-list, not an unrestricted plugin runtime |
| Project workspace | User-selected SAF folder, bounded text read/create/edit, agent list/read/create/write tools, app-private checkpoints, SHA-256 restore and approval-gated rollback | Text files only up to 512 KB; no Git commit client or project compiler yet |
| GitHub / Actions | Encrypted personal token, repository/branch/workflow/run browsing, user-confirmed workflow dispatch, agent read/dispatch tools | No commit/push/PR editor; artifact details open in GitHub; token permissions and live account access require user setup |
| Workspace safety | Uses persisted user-granted tree URI, safe filename/document-ID checks and read-back verification; agent create/write asks approval | Actual behavior with the user's storage provider still needs physical-device test |
| Data/security | SQLite-backed records, Android Keystore-backed secret protection, redaction and backup integrity | Further physical-device and security testing required |
| Launcher | Optional Android HOME activity and route to another launcher | Android controls default Home selection |
| CI | Unit tests, lint, debug APK and emulator instrumentation | Emulator pass is not physical-device proof |

## Migration baseline and verification status

This repository is a clean-history copy of the DRAK AI Android application from source branch `drak-ai-meeting-room`, source commit `45d1205af26400d3406481a7378d83b9d684de16`. Only the Android application and its own build workflows and documentation are included.

The workflows must run in this new repository before its CI status can be considered verified. Historical build results from the source repository are not treated as verification of this copy. The acceptance matrix documents known gaps; this application is still under development and is not declared complete or production-ready.

## Build locally

Expected build environment: JDK 17, Gradle Wrapper 8.9, compileSdk 34.

\`\`\`bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
\`\`\`

GitHub Actions:
- \`.github/workflows/drakai-build.yml\`: unit tests, lint, debug APK and SHA-256 artifact.
- \`.github/workflows/drakai-emulator.yml\`: Android instrumentation on API 27, 29 and 34.

Always check CI for the exact code commit being installed.

## First launch and project workspace

1. Install the debug APK.
2. Open **النماذج** and configure a provider.
3. Enter required API keys in **الإعدادات**. Credentials are not bundled in the APK and are excluded from normal backups.
4. Run the provider connection test.
5. Use **DRAK** for chat/agent tasks or **الغرفة** for multi-model meetings.
6. Open **المشاريع** and choose a folder with Android's folder picker.
7. The user-selected folder is then available to the workspace UI and agent tools. Reading is limited to supported text files; creating or replacing a file through the agent requires approval.

A normal ChatGPT or Claude subscription is not itself an API key. Cloud API calls may have separate costs. A configured local server can be used without a cloud API key.

## Major remaining work before full DRAK AI 1.0

- Full project workspace: reviewed diffs, project metadata, more file formats and an on-device-safe project build runner.
- GitHub integration: reviewed commits/PRs, artifact download into Android Documents and stronger token-scope/expiry UX.
- Constrained external Android build orchestration from the agent.
- Image/file understanding and user-authorized screen capture.
- Generic MCP client/plugin host with schema validation, permissions, isolation and revocation.
- More durable agent planning/checkpoint/resume and idempotent recovery of external side effects.
- Richer streaming voice sessions, audio focus and interruption behavior.
- Meeting history reopen, richer role management and provider-specific audio capability UX.
- More complete offline behavior and resource measurement.
- Physical OPPO A3s validation: install/update, cold start, memory, voice, storage, battery and project-folder access.
- Release signing and production/release validation; the current artifact is a debug APK.

## Project isolation

This repository contains only the DRAK AI Android application. Other project source trees and histories were not copied. Never commit API keys, signing keys, keystores, or private user data.
