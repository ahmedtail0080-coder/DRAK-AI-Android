# DRAK AI Architecture and Implementation Boundaries

## Product model

DRAK AI is intended to be a personal AI operating environment on Android. Its core loop:

1. User submits a request by text or explicitly invoked voice action.
2. Conversation/agent layer determines intent and allowed context.
3. Provider routing selects a configured model based on declared capabilities.
4. The model may request only registered tools.
5. Tool Registry enforces execution mode, permission, approval, timeout and verification.
6. Tasks, events, conversations and memory persist locally.
7. UI reports actual outcomes: waiting, unverified, denied, failed, cancelled or completed.

The DRAK Core visual is a lightweight state-driven 2D orb. A 3D avatar is permanently out of scope.

## Existing code map

| Responsibility | Main code |
|---|---|
| Android entry/navigation | \`MainActivity.kt\` |
| Dependency wiring | \`core/DrakApp.kt\` |
| Provider adapters | \`ai/AiProvider.kt\`, \`OpenAiProvider.kt\`, \`AnthropicProvider.kt\`, \`GeminiProvider.kt\`, \`ProviderManager.kt\` |
| Routing and agent loop | \`ai/ModelRouter.kt\`, \`ai/DrakAgent.kt\` |
| Meeting orchestration | \`meeting/MeetingManager.kt\`, \`ui/MeetingViewModel.kt\`, \`ui/MeetingScreen.kt\` |
| Voice | \`voice/VoiceChannel.kt\`, \`voice/ReplySpeaker.kt\` |
| Orb | \`orb/CoreState.kt\`, \`orb/CoreOrb.kt\` |
| Tool policy and implementations | \`tools/Tool.kt\`, \`ToolRegistry.kt\`, \`tools/DefaultTools.kt\`, \`tools/impl/*\` |
| Project workspace | \`workspace/WorkspaceRepository.kt\`, \`workspace/tools/WorkspaceTools.kt\`, \`ui/WorkspaceScreen.kt\` |
| Persistence/backup | \`data/DrakDb.kt\`, \`Stores.kt\`, \`Backup.kt\`, \`Migrations.kt\` |
| Secrets/security | \`data/KeyStore.kt\`, \`security/KeystoreCrypto.kt\`, \`PermissionCenter.kt\`, \`Redactor.kt\` |
| Optional launcher | \`launcher/HomeActivity.kt\`, \`SystemLauncher.kt\` |
| UI | \`ui/*Screen.kt\` |
| CI | \`.github/workflows/drakai-build.yml\`, \`drakai-emulator.yml\` |

## Architectural invariants

- Providers are replaceable adapters; they do not own Android permissions or persistence policy.
- Model output does not authorize actions.
- Tool execution always passes through Tool Registry.
- Tool/provider output, files and web content are untrusted data.
- Credentials remain in app-private encrypted storage and are excluded from normal backup.
- Unknown OpenAI-compatible endpoints are text-only until capabilities are explicitly verified.
- Configured local providers may be attempted when general internet reachability is unavailable.
- Android privileged actions require documented APIs and applicable user consent.
- There is no unrestricted shell or arbitrary model-directed code execution.
- External side effects must be verified before retry to avoid duplicate operations.

## Provider contract

Each provider has stable identity, protocol adapter, configuration, model selection, credential state, connection state and capability declaration. New adapters require tests for request/response formatting, failure, timeouts and cancellation. Capabilities must not be inferred solely from an API-compatible URL.

## Tool contract

Every tool declares name, input schema, risk, required Android permissions, execution mode, approval policy, timeout and truthful result status. A source file is not an available tool until registered in \`defaultTools()\` and tested.

Current tool categories include apps, notes, tasks, timer, settings, device information, memory and the workspace tools below.

## Implemented workspace increment

The Android Storage Access Framework folder picker lets the user select one project folder and persist read/write permission. \`WorkspaceRepository\`:
- lists child documents under the selected tree;
- reads supported text files only;
- creates supported text files;
- replaces text content of a supported file;
- enforces a 512 KB read/write limit and 500-entry listing cap;
- validates document IDs remain inside the selected tree;
- rejects unsafe file names and traversal-like segments.

The workspace UI offers folder browsing and a bounded text editor. The agent has four registered tools:
- \`list_project_files\` — read-only;
- \`read_project_file\` — read-only;
- \`create_project_file\` — approval-gated;
- \`write_project_file\` — approval-gated.

Create/write tools verify by listing/reopening the file. This is a **first safe workspace increment**, not a complete IDE: no Git client, diff UI, checkpoints/rollback, binary editing, build compiler or external build runner is integrated yet.

## Planned project and GitHub integration

The next workspace layer should include:
- project IDs and metadata;
- reviewed diffs;
- versioned checkpoints and rollback;
- explicit Git operations;
- scoped GitHub credentials;
- repository/branch browsing;
- commit/PR review;
- workflow dispatch, run status/logs and artifact download;
- constrained external Android build execution.

Do not introduce an unrestricted shell tool. Build jobs should run in a constrained environment and require approval for repository writes, pushes, releases or other external effects.

## Planned vision and screen understanding

Route selected images/files only to providers with tested media support and bounded MIME/size. Screen capture (implemented, `screen/`): MediaProjection consent, visible state (notification + banner on every tab), stop on user/system/denial, newest frame held in memory only, a still frame is produced only on the user's request and goes through the existing image-confirm dialog before any provider sees it. Respect secure-window restrictions.

## Planned MCP/plugin host

Discover tools from schemas, validate input, scope credentials per server, enforce per-tool permissions, expose disconnect/revoke controls and treat remote descriptions/results as untrusted data.

## Structured meetings (implemented)

`ui/MeetingsScreen` → `MeetingRunner` (app-scope coroutine, one meeting at a time) → `MeetingCoordinator` (plan, rounds, conflicts, objections, summary) → `MeteredProvider` (budget precheck, usage rows). Every provider call goes through the `CallLedger` (`meeting_calls`, PK meeting+key): COMPLETED is replayed, PENDING/OUTCOME_UNKNOWN is never auto-resent, FAILED may be retried. DB v6 adds meeting columns (`kind='STRUCTURED'`), `meeting_members`, `meeting_calls`. At startup `markInterrupted()` turns RUNNING meetings into INTERRUPTED and PENDING calls into OUTCOME_UNKNOWN. Costs come from the Phase C usage log via `MeetingCostReport`.

## Current major gaps

- No in-app GitHub project editor, workflow dispatcher, logs or artifact manager.
- No generic MCP client/plugin marketplace.
- No complete camera/image/file/screen-understanding workflow.
- Voice input is delegated to Android recognition intent rather than a maintained streaming session.
- Meeting voice relay is sequential TTS/playback/STT, not a live multi-party audio call.
- Agent has persistent tasks and approval, but robust checkpoint/replay and idempotent recovery still need work.
- No actual OPPO A3s test yet. Emulator passes do not prove device operation.

This document distinguishes implemented behavior from planned work; it is not a claim that all DRAK AI 1.0 capabilities exist.
- Structured meetings: no Compose UI tests, not in JSON backup, never run with real providers/device.
- Master phases E–H not started.
