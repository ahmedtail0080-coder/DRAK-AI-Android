> **AMENDMENT 2026-12-20 (newer owner decision, supersedes the scope statements below; the old text is kept as history).**
> The work branch is now `drak-ai-continue` (the earlier name `drak-ai-meeting-room` is historical). The "3D avatar cancelled" decision still stands for **3D**: no 3D engine, no VRM/GLB, no rigging. The owner has since approved a **2D** character, **Dahrooga (دحروجة)**, as a new phase (Phase C): a Compose-canvas pearl sphere with state-driven expressions, an Egyptian-Arabic conversational persona and a deterministic honesty charter. See `docs/DAHROOGA_CHARACTER_SPEC.md`. This does not authorise DRAK Studio, Video Studio, Learning & Research, or any second character.

# DRAK AI — MASTER BUILD ORDER 2.1 FINAL
## Complete Personal AI Operating Environment for Android

**Repository:** \`ahmedtail0080-coder/DRAK-AI-Android\`  
**Work branch:** \`drak-ai-meeting-room\`  
**Android project:** \`\`  
**Application ID:** \`com.drak.ai\`  
**Minimum Android:** 8.1 / API 27  
**Current device priority:** OPPO A3s, 2GB RAM  
**Visual identity:** lightweight blue/white 2D DRAK Core Orb  
**3D character:** permanently removed from scope

This is the consolidated product and engineering contract for DRAK AI. It preserves the original Master Build Order 2.0 vision except for the explicit removal of the 3D character. It is both a product definition and a staged engineering acceptance plan. It does not imply every listed capability already exists.

## 1. Product mission

DRAK AI is intended to become a personal AI operating environment that lives on Android and can coordinate AI models, tools, user-authorized phone functions, knowledge and projects through one coherent system.

It must not become only:
- a single-provider chat wrapper;
- a static AI meeting-room interface;
- a set of unrelated screens;
- an unrestricted automation app that bypasses Android security;
- a cloud-only product that becomes useless without internet.

The product must provide one integrated user experience and one consistent identity, while keeping providers, tools, project workspaces and platform integrations replaceable.

## 2. Non-negotiable scope decision

The 3D avatar is cancelled permanently. Do not create or request Blender/VRoid assets, VRM/GLB character models, rigging, skeletons, facial animation, lip sync or a 3D character engine.

Replace it with a 2D Compose-based DRAK Core Orb:
- blue and white identity;
- idle, listening, thinking, speaking, meeting, executing, offline and error states;
- state changes driven by actual system activity;
- reduced animation or static mode for low-memory devices;
- no continuous work when the app is backgrounded unless a user-requested operation requires it.

This decision does not cancel any other product capability.

## 3. User experience

The application should offer:
1. Home / DRAK Core Orb.
2. Text chat.
3. User-invoked voice input and spoken responses.
4. AI model management.
5. Multi-model meeting room.
6. Agent task center.
7. Tools and integrations.
8. Long-term memory.
9. Projects and workspace.
10. Files and media understanding.
11. Android integration and optional Home launcher.
12. Security, permissions and audit history.
13. Diagnostics, backups and updates.

Navigation must remain readable on a small phone. Core functions should be reachable without forcing the user into a heavy development dashboard.

## 4. Independent core and orchestration

Implement a provider-independent Agent Orchestrator that:
- identifies the user's intent;
- retrieves only relevant conversation/project context;
- evaluates task requirements and risk;
- creates a plan and dependency graph;
- selects an appropriate model;
- selects only registered tools;
- asks for permission when required;
- runs bounded steps;
- validates tool results;
- records task events;
- resumes safely after interruption;
- returns a truthful report.

Supported modes:
- **READ_ONLY:** inspect and explain; no changes.
- **PROPOSE:** prepare a plan or diff without applying it.
- **EXECUTE:** perform allowed actions within permissions and approvals.

Model output is never itself an authorization. Tool outputs, files, web pages and remote model messages are untrusted data.

## 5. Multi-model system and meeting room

Provider architecture must be modular and support provider adapters for OpenAI, Anthropic, Gemini, OpenAI-compatible servers and future services.

Each provider must expose configuration, model ID, connection state, authentication state, tested capabilities, errors and usage information when available.

Do not assume all models support tools, images, audio, streaming or long context. Do not assume an OpenAI-compatible endpoint supports function calling.

The meeting room must support:
- multiple configured providers;
- user-assigned roles;
- direct messages and group prompts;
- sequential model responses;
- optional bounded model-to-model discussion;
- interruption and stop;
- model response comparison and synthesis;
- a saved meeting record;
- a clear distinction between text discussion and actual audio relay.

Voice relay must not be described as a live full-duplex audio call unless implemented and tested as one. Provider costs and usage limits must be visible when the provider supplies that information.

## 6. Voice

The voice subsystem should support:
- user-triggered speech recognition;
- Arabic, including Egyptian Arabic where the recognition provider supports it;
- text-to-speech through an available local engine or selected provider;
- visible microphone/listening status;
- stop and interruption;
- language/voice availability feedback;
- audio focus and lifecycle handling;
- fallback to text when voice is unavailable.

Continuous listening must be explicitly opt-in, visible and compliant with Android background-execution rules. Never listen secretly.

Local TTS capability depends on installed Android engines and voice data. Cloud speech services may require an API key and paid usage. State these boundaries honestly.

## 7. Memory and data

Use a local database for conversations, messages, projects, tasks, provider settings, tool metadata, events, audit records and backup metadata.

Separate:
- current conversation context;
- explicitly saved personal memory;
- project memory;
- task checkpoints;
- operational/audit data.

Users must be able to inspect, edit, delete and export saved memory. Secrets such as API keys, passwords and payment details must never be copied into ordinary memory.

Database migrations, backups and restores must be transactional and integrity-checked. Normal exports must not include API secrets.

## 8. Android operating environment

DRAK may be selected as an optional Android Home launcher. It must not force a launcher replacement and must provide an obvious route to the original launcher and Android Home settings.

Phone integration must use documented Android capabilities:
- intents for launching apps and supported actions;
- Storage Access Framework for user-selected files/folders;
- runtime permissions for microphone/camera;
- MediaProjection for user-approved screen capture;
- AccessibilityService only where justified, disclosed and explicitly enabled by the user.

No claim of root/system privileges. Do not circumvent secure windows, lock screens, password fields or other app protections. If Android blocks an action, explain the user-assisted route.

## 9. Vision, screen and files

Planned capabilities:
- user-selected images and camera capture;
- OCR/vision via models that support the supplied media;
- supported document formats;
- summaries, extraction, comparison and structured outputs;
- screen understanding only after MediaProjection consent;
- safe chunking for large files.

Never state that the model saw the whole screen or file unless the data was actually supplied to it. Redact or avoid secrets where possible.

## 10. Tools and extension system

Use a central Tool Registry. Every tool must declare:
- unique name and version;
- input schema;
- risk level;
- platform permissions;
- required approval;
- timeout/resource bound;
- execution mode;
- result status and verification method.

Tool categories may include Android apps/settings, notes/tasks, files, search, Git/GitHub, build pipelines, media and user-configured services.

Planned MCP/plugin support must use schema validation, isolated credentials, per-tool permissions, revocation and untrusted-output handling. Do not install or execute arbitrary plugins automatically.

## 11. Project workspace and software building

The product vision includes creating, inspecting and modifying projects from the phone. Implement this through a project workspace, not a chat transcript pretending to be an IDE.

A safe workspace must:
- use user-selected document roots;
- persist only the folder permissions the user grants;
- normalize paths and block traversal outside the selected root;
- maintain project metadata and file inventory;
- support reading, creating and editing appropriate files;
- show a diff/preview before significant changes;
- checkpoint changes and provide rollback;
- track Git state and commits;
- invoke constrained external build systems such as GitHub Actions;
- report build logs, test results and downloadable artifacts.

Do not expose arbitrary shell execution to a model. Build operations should run in a constrained local or external environment and require explicit authorization for repository writes, pushes, releases or other external effects.

## 12. Security, privacy and trust

- Store API credentials using Android Keystore-backed encryption.
- Never commit API keys, signing keys, tokens or user secrets.
- Use HTTPS for remote services.
- Allow cleartext HTTP only for explicitly supported loopback/local endpoints.
- Enforce tool allow-lists and least privilege.
- Require user approval for sensitive side effects.
- Redact credentials from logs and diagnostics.
- Treat all external content as untrusted.
- Limit requests, task duration and resource use.
- Record meaningful audit events.
- Keep local data under user control.
- Never report unverified operations as successful.

## 13. Offline operation and cost

Offline-capable local functions should include access to saved conversations, local memory, local project metadata, settings, backups and queued requests. A configured local model should still be attempted when general internet connectivity is unavailable.

Cloud models, external search, remote GitHub and cloud speech require the relevant connection and credentials. The app must show when a task is waiting for network rather than pretending it can complete offline.

No paid provider is mandatory for installation or local app features. Require configuration and consent before any paid API request. Avoid promising that hosted models are free.

## 14. Device and performance constraints

Minimum supported OS is Android 8.1 / API 27. Optimize first for OPPO A3s with 2GB RAM.

Requirements:
- avoid persistent background services without user need;
- avoid heavy 3D/game engines;
- avoid large local models on low-memory devices;
- lazily load screens and large data;
- cap caches and file sizes;
- handle process death and Android background limits;
- offer low-resource mode;
- measure memory, cold start, jank, storage and battery;
- distinguish emulator measurements from real-phone measurements.

## 15. Engineering architecture

Keep separate, testable boundaries for:
- UI / navigation;
- core state and orb;
- conversation;
- voice;
- provider adapters and model router;
- meeting orchestration;
- agent orchestration and task persistence;
- tool registry and executor;
- memory and database;
- security and permissions;
- Android integrations;
- project workspace;
- GitHub/CI adapter;
- files and vision;
- diagnostics and backup/update.

Do not over-modularize before a boundary is needed. Preserve sound existing code and add tests before risky refactors.

## 16. Branch and repository protection

Repository: \`ahmedtail0080-coder/DRAK-AI-Android\`. Work only on \`drak-ai-meeting-room\` for DRAK AI.

Do not modify \`main\` or \`aflight-shadow-summoner\`. Keep DRAK GAME/AFlight workflows and files isolated. No force push, history rewrite or destructive cleanup. Use normal, reviewable commits.

## 17. Required test strategy

Unit tests:
- provider request/response parsing;
- provider routing and fallback;
- URL validation;
- meeting directory lifecycle and loop prevention;
- tool allow-list, permissions and approvals;
- database migrations, persistence and recovery;
- memory operations;
- task state and retry behavior;
- redaction and backup integrity.

Instrumentation:
- app startup and navigation;
- database and Keystore behavior;
- TTS/recognition behavior when supported;
- missing microphone/TTS engine handling;
- launcher hand-off;
- permission denial;
- file picker interactions.

CI emulator matrix:
- API 27;
- API 29;
- API 34.

Physical device acceptance:
- OPPO A3s install/update;
- cold start and launcher selection;
- chat and configured provider;
- microphone permission and voice recognition;
- TTS engine/Arabic voice availability;
- low-memory behavior;
- storage and backup;
- battery and process lifecycle.

Emulator pass is not proof of physical phone compatibility.

## 18. Delivery gates

A debug APK is an engineering artifact, not a production release. A release candidate requires:
- successful compile, unit tests and lint;
- instrumented tests for supported API matrix;
- documented known issues;
- verified APK checksum;
- release signing held outside source control;
- physical device validation;
- no claims beyond the tested behavior.

Every feature must be classified as IMPLEMENTED AND TESTED, IMPLEMENTED BUT NOT FULLY TESTED, PARTIAL, PLANNED or BLOCKED.

## 19. Staged implementation order

A. Audit current code and preserve a rollback point.  
B. Stabilize data, security, provider and tool boundaries.  
C. Polish lightweight 2D orb, chat, voice and navigation.  
D. Complete dynamic provider management and meeting-room persistence.  
E. Strengthen agent planning, resumable tasks and safe retries.  
F. Build user-selected project workspace with diff/checkpoint/rollback.  
G. Add GitHub repository and CI integration with scoped credentials.  
H. Add file/image/screen understanding with user consent.  
I. Add MCP/plugin host and extension lifecycle.  
J. Complete backups, offline behavior, diagnostics and update handling.  
K. Run API 27/29/34 matrix and physical OPPO A3s acceptance.

Parallelize only independent modules; do not break core contracts to appear faster.

## 20. Definition of DRAK AI 1.0

DRAK AI 1.0 is not declared complete until the core user journey works end to end:
- launch DRAK as an app or optional Home screen;
- chat by text and supported voice;
- configure and use multiple real providers;
- convene multiple providers in a meeting room;
- run approved registered tools through the agent;
- persist and manage memory and tasks;
- work with user-selected files/projects;
- run a real external build and retrieve its artifact;
- understand selected media within provider capabilities;
- maintain security, auditability and offline local access;
- pass the automated matrix and physical-device acceptance.

Do not mark unavailable integrations as complete. Do not use mocks as proof of live provider or device functionality.

**Final product identity:** DRAK AI — Complete Personal AI Operating Environment for Android, powered by an independent orchestrator, multiple AI providers, safe tools, persistent memory and a lightweight 2D DRAK Core Orb.