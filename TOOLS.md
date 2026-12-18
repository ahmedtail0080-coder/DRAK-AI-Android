# Tools

Allow-listed, schema-described tools executed by `ToolRegistry`: known → mode → permission → approval → timeout/cancel → verification → log + audit.

Standard: search_apps, open_app, open_settings, device_info, create_note, search_notes, create_task, list_tasks, set_timer, prepare_sms (never sends), save_memory (approval), search_memory.
Workspace (approval for writes): list/read/create/write files, checkpoints, restore. GitHub: read, dispatch workflow (user confirmation).
Statuses: VERIFIED, UNVERIFIED, FAILED, DENIED, DISABLED, TIMEOUT, PROPOSED. Success is claimed only on VERIFIED.
Not present: shell, arbitrary code, MCP, Context7, file center, vision.

Meetings are not a tool: they run through `MeetingRunner`, use text-only provider calls (no tools), and treat model output as data.
