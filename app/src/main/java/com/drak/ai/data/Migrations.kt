package com.drak.ai.data

/**
 * Ordered schema migrations. steps[i] upgrades version i -> i+1.
 * NEVER edit an existing step after release; append a new one.
 */
object Migrations {
    val steps: List<List<String>> = listOf(
        // v1: meeting room log
        listOf(
            "CREATE TABLE meetings(id INTEGER PRIMARY KEY AUTOINCREMENT, topic TEXT, started_at INTEGER)",
            "CREATE TABLE messages(meeting_id INTEGER, msg_id INTEGER, speaker TEXT, text TEXT, heard TEXT, " +
                "is_system INTEGER, ts INTEGER, PRIMARY KEY(meeting_id, msg_id))",
        ),
        // v2: settings, memory, notes, tasks, chat, logs
        listOf(
            "CREATE TABLE settings(key TEXT PRIMARY KEY, value TEXT)",
            "CREATE TABLE memories(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL)",
            "CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, body TEXT, created_at INTEGER NOT NULL)",
            "CREATE TABLE tasks(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, due_at INTEGER, done INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL)",
            "CREATE TABLE chat_messages(id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, content TEXT NOT NULL, ts INTEGER NOT NULL)",
            "CREATE TABLE event_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, level TEXT, tag TEXT, message TEXT)",
            "CREATE TABLE tool_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, tool TEXT, args TEXT, status TEXT, output TEXT)",
            "CREATE INDEX idx_event_ts ON event_log(ts)",
            "CREATE INDEX idx_tool_ts ON tool_log(ts)",
        ),
        // v3: model providers and persisted agent tasks
        listOf(
            "CREATE TABLE providers(id TEXT PRIMARY KEY, kind TEXT NOT NULL, display_name TEXT NOT NULL, base_url TEXT NOT NULL DEFAULT '', " +
                "model TEXT NOT NULL DEFAULT '', enabled INTEGER NOT NULL DEFAULT 1, last_status TEXT, last_error TEXT, last_ok_at INTEGER)",
            "CREATE TABLE agent_tasks(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, status TEXT NOT NULL, mode TEXT NOT NULL, " +
                "provider TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, result TEXT, error TEXT)",
            "CREATE TABLE task_events(id INTEGER PRIMARY KEY AUTOINCREMENT, task_id INTEGER NOT NULL, ts INTEGER NOT NULL, kind TEXT, detail TEXT)",
            "CREATE INDEX idx_task_events ON task_events(task_id)",
        ),
        // v4: tamper-evident audit log (SHA-256 hash chain)
        listOf(
            "CREATE TABLE audit_log(seq INTEGER PRIMARY KEY, ts INTEGER NOT NULL, source TEXT NOT NULL, task TEXT NOT NULL, tool TEXT NOT NULL, " +
                "approval TEXT NOT NULL, result TEXT NOT NULL, detail TEXT NOT NULL, prev_hash TEXT NOT NULL, hash TEXT NOT NULL)",
        ),
        // v5: usage accounting, price catalog (ships EMPTY: no invented prices), budgets
        listOf(
            "CREATE TABLE usage_log(id INTEGER PRIMARY KEY AUTOINCREMENT, request_id TEXT NOT NULL, started_at INTEGER NOT NULL, ended_at INTEGER NOT NULL, " +
                "provider_id TEXT NOT NULL, provider_name TEXT NOT NULL, provider_kind TEXT NOT NULL, model TEXT NOT NULL, conversation_id TEXT, meeting_id TEXT, task_id TEXT, " +
                "status TEXT NOT NULL, input_tokens INTEGER, output_tokens INTEGER, cached_tokens INTEGER, media_units INTEGER, currency TEXT, cost_micro INTEGER, " +
                "cost_basis TEXT NOT NULL, usage_source TEXT NOT NULL, unavailable_reason TEXT)",
            "CREATE INDEX idx_usage_started ON usage_log(started_at)",
            "CREATE INDEX idx_usage_meeting ON usage_log(meeting_id)",
            "CREATE INDEX idx_usage_task ON usage_log(task_id)",
            "CREATE TABLE price_catalog(id INTEGER PRIMARY KEY AUTOINCREMENT, provider_kind TEXT NOT NULL, model TEXT NOT NULL, currency TEXT NOT NULL, " +
                "input_micro_per_mtok INTEGER NOT NULL, output_micro_per_mtok INTEGER NOT NULL, cached_micro_per_mtok INTEGER, effective_from INTEGER NOT NULL, " +
                "source TEXT NOT NULL, verified_at INTEGER, unit TEXT NOT NULL DEFAULT 'TOKENS_1M')",
            "CREATE TABLE budgets(id INTEGER PRIMARY KEY AUTOINCREMENT, scope TEXT NOT NULL, scope_key TEXT NOT NULL DEFAULT '', currency TEXT NOT NULL, " +
                "limit_micro INTEGER NOT NULL, warn_percent INTEGER NOT NULL DEFAULT 80)",
        ),
        // v6: structured meetings (extends the legacy meetings table; old rows keep kind='LEGACY'), members, call ledger
        listOf(
            "ALTER TABLE meetings ADD COLUMN kind TEXT NOT NULL DEFAULT 'LEGACY'",
            "ALTER TABLE meetings ADD COLUMN name TEXT",
            "ALTER TABLE meetings ADD COLUMN goal TEXT",
            "ALTER TABLE meetings ADD COLUMN context TEXT",
            "ALTER TABLE meetings ADD COLUMN created_at INTEGER",
            "ALTER TABLE meetings ADD COLUMN ended_at INTEGER",
            "ALTER TABLE meetings ADD COLUMN status TEXT",
            "ALTER TABLE meetings ADD COLUMN manager_id TEXT",
            "ALTER TABLE meetings ADD COLUMN max_rounds INTEGER",
            "ALTER TABLE meetings ADD COLUMN max_minutes INTEGER",
            "ALTER TABLE meetings ADD COLUMN budget_micro INTEGER",
            "ALTER TABLE meetings ADD COLUMN budget_currency TEXT",
            "ALTER TABLE meetings ADD COLUMN objections INTEGER",
            "ALTER TABLE meetings ADD COLUMN summary_enabled INTEGER",
            "ALTER TABLE meetings ADD COLUMN stop_reason TEXT",
            "ALTER TABLE meetings ADD COLUMN summary_json TEXT",
            "ALTER TABLE meetings ADD COLUMN rounds_done INTEGER",
            "ALTER TABLE meetings ADD COLUMN error TEXT",
            "CREATE TABLE meeting_members(meeting_id INTEGER NOT NULL, participant_id TEXT NOT NULL, provider_id TEXT NOT NULL, model TEXT NOT NULL, role TEXT, " +
                "status TEXT NOT NULL, ord INTEGER NOT NULL, started_at INTEGER, ended_at INTEGER, error TEXT, PRIMARY KEY(meeting_id, participant_id))",
            "CREATE TABLE meeting_calls(meeting_id INTEGER NOT NULL, call_key TEXT NOT NULL, round INTEGER NOT NULL, kind TEXT NOT NULL, participant_id TEXT NOT NULL, " +
                "status TEXT NOT NULL, request_id TEXT NOT NULL, started_at INTEGER NOT NULL, ended_at INTEGER, output TEXT, error TEXT, PRIMARY KEY(meeting_id, call_key))",
        ),
        // v7: conversations, projects (tasks/events/checkpoints), memory v2 (scope, source, topic, expiry, blocklist)
        listOf(
            "CREATE TABLE projects(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', goals TEXT NOT NULL DEFAULT '', " +
                "status TEXT NOT NULL DEFAULT 'ACTIVE', summary TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
            "CREATE TABLE project_tasks(id INTEGER PRIMARY KEY AUTOINCREMENT, project_id INTEGER NOT NULL, title TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'TODO', created_at INTEGER NOT NULL)",
            "CREATE TABLE project_events(id INTEGER PRIMARY KEY AUTOINCREMENT, project_id INTEGER NOT NULL, ts INTEGER NOT NULL, kind TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '')",
            "CREATE TABLE project_checkpoints(id INTEGER PRIMARY KEY AUTOINCREMENT, project_id INTEGER NOT NULL, ts INTEGER NOT NULL, label TEXT NOT NULL, snapshot TEXT NOT NULL)",
            "CREATE INDEX idx_project_tasks ON project_tasks(project_id)",
            "CREATE INDEX idx_project_events ON project_events(project_id, id)",
            "CREATE TABLE conversations(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, project_id INTEGER, archived INTEGER NOT NULL DEFAULT 0, summary TEXT, " +
                "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
            "CREATE TABLE conv_messages(id INTEGER PRIMARY KEY AUTOINCREMENT, conversation_id INTEGER NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, ts INTEGER NOT NULL)",
            "CREATE INDEX idx_conv_msgs ON conv_messages(conversation_id, id)",
            "CREATE INDEX idx_conv_updated ON conversations(updated_at)",
            "ALTER TABLE memories ADD COLUMN project_id INTEGER",
            "ALTER TABLE memories ADD COLUMN source TEXT",
            "ALTER TABLE memories ADD COLUMN topic TEXT",
            "ALTER TABLE memories ADD COLUMN expires_at INTEGER",
            "ALTER TABLE memories ADD COLUMN updated_at INTEGER",
            "CREATE TABLE memory_blocks(id INTEGER PRIMARY KEY AUTOINCREMENT, pattern TEXT NOT NULL UNIQUE)",
            // the single legacy chat stream becomes the first conversation (nothing is deleted from chat_messages)
            "INSERT INTO conversations(title, created_at, updated_at) SELECT 'المحادثة السابقة', ts, ts FROM chat_messages ORDER BY id DESC LIMIT 1",
            "INSERT INTO conv_messages(conversation_id, role, content, ts) SELECT (SELECT id FROM conversations ORDER BY id LIMIT 1), role, content, ts FROM chat_messages ORDER BY id",
        ),
        // v8: agent plans (orchestrator): plan + steps with persisted state so a plan survives kill/reboot and never silently re-runs an unknown step
        listOf(
            "CREATE TABLE agent_plans(id INTEGER PRIMARY KEY AUTOINCREMENT, goal TEXT NOT NULL, summary TEXT NOT NULL DEFAULT '', status TEXT NOT NULL, conversation_id INTEGER, " +
                "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, error TEXT, report TEXT, fallback INTEGER NOT NULL DEFAULT 0)",
            "CREATE TABLE agent_plan_steps(id INTEGER PRIMARY KEY AUTOINCREMENT, plan_id INTEGER NOT NULL, ord INTEGER NOT NULL, title TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '', tool TEXT, " +
                "risk TEXT NOT NULL DEFAULT 'LOW', needs_approval INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'PROPOSED', result TEXT, error TEXT, started_at INTEGER, ended_at INTEGER)",
            "CREATE INDEX idx_plan_steps ON agent_plan_steps(plan_id, ord)",
        ),
        // v9: imported files (extracted text only; the original bytes are NOT stored)
        listOf(
            "CREATE TABLE files(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, kind TEXT NOT NULL, mime TEXT, size INTEGER NOT NULL, project_id INTEGER, conversation_id INTEGER, " +
                "supported INTEGER NOT NULL, truncated INTEGER NOT NULL DEFAULT 0, note TEXT, part_label TEXT NOT NULL DEFAULT 'جزء', parts TEXT NOT NULL DEFAULT '[]', added_at INTEGER NOT NULL)",
            "CREATE INDEX idx_files_project ON files(project_id)",
        ),
        // v10: learning lessons (candidate -> verified -> approved -> training_ready); text only, secrets redacted before insert
        listOf(
            "CREATE TABLE lessons(id TEXT PRIMARY KEY, skill TEXT NOT NULL, text TEXT NOT NULL, source_model TEXT NOT NULL, context TEXT NOT NULL, sensitive INTEGER NOT NULL DEFAULT 0, " +
                "stage TEXT NOT NULL, reject_reason TEXT, checks TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL)",
        ),
        // v11: saved, versioned declarative tool workflows and durable run evidence (no executable source code).
        listOf(
            "CREATE TABLE tool_workflows(id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', current_version INTEGER NOT NULL, " +
                "enabled INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
            "CREATE TABLE tool_workflow_versions(workflow_id TEXT NOT NULL, version INTEGER NOT NULL, definition_json TEXT NOT NULL, sha256 TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL, PRIMARY KEY(workflow_id, version), FOREIGN KEY(workflow_id) REFERENCES tool_workflows(id) ON DELETE CASCADE)",
            "CREATE TABLE tool_workflow_runs(id INTEGER PRIMARY KEY AUTOINCREMENT, workflow_id TEXT NOT NULL, version INTEGER NOT NULL, state TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, result_json TEXT, error TEXT)",
            "CREATE TABLE tool_workflow_run_steps(run_id INTEGER NOT NULL, ord INTEGER NOT NULL, step_id TEXT NOT NULL, tool_name TEXT NOT NULL, state TEXT NOT NULL, " +
                "tool_status TEXT, detail TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL, PRIMARY KEY(run_id, ord), FOREIGN KEY(run_id) REFERENCES tool_workflow_runs(id) ON DELETE CASCADE)",
            "CREATE INDEX idx_tool_workflow_enabled ON tool_workflows(enabled, updated_at)",
            "CREATE INDEX idx_tool_workflow_runs ON tool_workflow_runs(workflow_id, created_at)",
        ),
        // v12: mark the process that owns each RUNNING workflow so restarts can interrupt stale runs safely.
        listOf(
            "ALTER TABLE tool_workflow_runs ADD COLUMN active_session_id TEXT NOT NULL DEFAULT ''",
        ),
        // v13: serialize active work per workflow, preserving older duplicate rows as interrupted evidence.
        listOf(
            "UPDATE tool_workflow_runs SET state='INTERRUPTED', error='duplicate active run reconciled during schema migration' " +
                "WHERE state='RUNNING' AND id NOT IN (SELECT MAX(id) FROM tool_workflow_runs WHERE state='RUNNING' GROUP BY workflow_id)",
            "CREATE UNIQUE INDEX idx_workflow_single_running ON tool_workflow_runs(workflow_id) WHERE state='RUNNING'",
        ),
        // v14: durable DRAK model release registry and evaluation evidence.
        listOf(
            "CREATE TABLE brain_releases(version TEXT PRIMARY KEY, base_model TEXT NOT NULL, license TEXT NOT NULL, weights_sha256 TEXT NOT NULL, quantization TEXT NOT NULL DEFAULT 'none', status TEXT NOT NULL CHECK(status IN ('CANDIDATE','ACTIVE','RETIRED','REJECTED')), eval_present INTEGER NOT NULL DEFAULT 0, safety_failures INTEGER NOT NULL DEFAULT 0)",
            "CREATE TABLE brain_eval_scores(version TEXT NOT NULL, suite TEXT NOT NULL, score REAL NOT NULL, PRIMARY KEY(version,suite), FOREIGN KEY(version) REFERENCES brain_releases(version) ON DELETE CASCADE)",
            "CREATE TABLE brain_activation_history(id INTEGER PRIMARY KEY AUTOINCREMENT, version TEXT NOT NULL, activated_at INTEGER NOT NULL)",
            "CREATE UNIQUE INDEX idx_brain_single_active ON brain_releases(status) WHERE status='ACTIVE'",
            "CREATE INDEX idx_brain_eval_version ON brain_eval_scores(version)",
        ),
        // v15: bind every evaluation report to exact weights, dataset and evidence digests.
        listOf(
            "CREATE TABLE brain_eval_metadata(version TEXT PRIMARY KEY, weights_sha256 TEXT NOT NULL, dataset_sha256 TEXT NOT NULL, evidence_sha256 TEXT NOT NULL, evaluator_version TEXT NOT NULL, evaluated_at INTEGER NOT NULL, FOREIGN KEY(version) REFERENCES brain_releases(version) ON DELETE CASCADE)",
        ),
    )
    val LATEST = steps.size
}
