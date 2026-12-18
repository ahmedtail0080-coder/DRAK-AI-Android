# CONTINUATION_STATUS (DRAK-AI-Android)

Resume point for any session. Work branch: `drak-ai-continue` (from `main` @ `800547f09aed765925c3b4d116eb5b60e4d16b30`). The old private repo DRAK-CORE is not touched.

## Baseline (verified by CI on 800547f, per owner's report)
Unit 198/198; emulator 86/86 on API 27/29/34; Lint 0 errors / 19 warnings / 17 info; OSV audit 0 known vulns (86 artifacts). Emulators are NOT a real phone; fake servers are NOT real services.

## This session
- `62d6bae` GitHub read-side completion: commits, PRs, directory listing, file read (text only, ≤1 MB, 20k chars, path traversal rejected), run jobs with failed step names, artifacts with SHA-256 digest, verified artifact download to app cache (never installs). 6 new tools via ToolRegistry (download needs approval). Tests: `GitHubApiExtendedTest` (MockWebServer — mock only). CI result: see below.

## Not done / next (in order)
1. Read CI of the branch; fix failures.
2. Screen sharing (MediaProjection) — not implemented.
3. Audio-file transcription — not implemented.
4. PDF Arabic (CID/embedded fonts) — not implemented; PDF extractor is best-effort for simple PDFs.
5. Workspace: diff/preview before write, restore UI — check `WorkspaceScreen`.
6. Real-device (OPPO A3s), real-provider, Context7/MCP live, release signing: BLOCKED (owner keys/device).

## Owner decisions needed
- Release keystore as GitHub Secrets (see docs/RELEASE_SIGNING.md).
- API keys / a real device for live tests.
