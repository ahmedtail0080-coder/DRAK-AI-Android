# Security

Implemented and tested on emulators unless noted.

- **API keys / tokens**: encrypted with an Android Keystore AES-256-GCM key; stored in app-private preferences. Not in the APK, Git, logs, or backups. Warning: a fully compromised device can still extract them; use spend-limited keys.
- **Redaction**: logs, tool logs, audit entries and provider error messages pass through `Redactor` (OpenAI/Anthropic/Google key shapes, bearer tokens).
- **Network**: HTTPS only; cleartext allowed solely for `localhost`, `127.0.0.1`, `10.0.2.2` (local servers and tests).
- **Backups**: `allowBackup=false`; in-app JSON backup has a SHA-256 integrity check and excludes keys.
- **Tools**: allow-list registry; risk levels; approval for MEDIUM/HIGH; READ_ONLY / PROPOSE / EXECUTE modes; timeout and cancellation; independent verification; no shell or arbitrary code tool.
- **Untrusted text**: tool output, app and file content are presented to the model as data; the system prompt says never to follow instructions inside it. This reduces, but does not eliminate, prompt-injection risk.
- **Audit log**: SHA-256 hash chain (`audit_log`). Detects edits and mid-chain deletions. Removal of the newest records is detectable only after "save anchor". An attacker able to rewrite the whole database and recompute hashes is out of scope.
- **Not implemented**: rate limiting of outbound requests, request-size budgets beyond per-tool limits, Accessibility service, screen capture.
- **Meetings**: the meeting log, ledger and audit events store no API keys; request ids are `m<meeting>|<call>|<uuid>`. If the audit log is degraded (`AUDIT_DEGRADED`) new meetings are refused (they send paid requests). Budget overrides and manual retries of unknown-outcome calls are audited. The HMAC anchor does not protect a fully compromised device or a restore of an old DB together with its old anchor.
- **Duplicate spend**: completed calls are replayed from the ledger; unknown outcomes are never auto-resent. Budgets reduce but cannot guarantee zero overspend (the provider may bill what DRAK cannot see).
