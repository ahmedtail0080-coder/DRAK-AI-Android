# DRAK Tool Workflows — implementation status

## Purpose
Compose existing registered tools into a bounded, auditable workflow. A workflow is a plan over the app's existing allow-listed tools; it is not an arbitrary code-execution facility.

## Implemented in this change
- `ToolWorkflowEngine` validates a plan before executing any step.
- `ToolWorkflowRepo` persists declarative workflow definitions in SQLite, including immutable version rows, SHA-256 integrity checks, enable/disable state, execution history, and per-step status evidence.
- Schema migration v11 adds the workflow catalog and run-history tables without editing earlier migration steps.
- Schema migration v12 adds a process-session marker to each run; on a new app process, runs left `RUNNING` by an older process become `INTERRUPTED`.
- Schema migration v13 reconciles duplicate legacy active rows and adds a SQLite partial unique index, preventing two `RUNNING` runs for the same workflow even if separate repository instances race.
- Step evidence insertion and the current-process ownership check share one SQLite write transaction, so crash recovery cannot interleave between the check and insert.
- A recovered run is never replayed automatically. The previous step evidence is retained, stale callbacks from an older process cannot append steps or mark the run complete, and the owner must inspect the outcome before starting a fresh run.
- `ToolWorkflowPlanParser` converts a model-proposed JSON plan into typed values only after checking registered tool names, required/unknown arguments, JSON schema types, bounded dependencies, and earlier-step references.
- `MeetingViewModel.createWorkflow` asks the private DRAK brain by default for a structured workflow proposal, saves it disabled, and requires owner review before enabling.
- `PlansScreen` now includes an Arabic workflow factory panel to create, inspect, enable/disable, run, and roll back saved workflow versions.
- `DrakAgent.executeSavedWorkflow` runs a saved version through the existing tool gates and records status-only history (not raw tool outputs).
- Step IDs and argument names are constrained; plans are bounded (32 steps by default).
- Dependencies and output references must point to earlier steps. Forward references are rejected, making the execution order deterministic and preventing cycles.
- Only tools currently enabled in the existing `ToolRegistry` are accepted by the registry-bound factory.
- Execution is sequential in v1, which limits memory spikes and keeps approval/audit order predictable on the OPPO A3s.
- A step's output may be passed to a later step only after the existing registry returns `VERIFIED`.
- `FAILED` and `TIMEOUT` stop the workflow. `DENIED`, `DISABLED`, `PROPOSED`, and `UNVERIFIED` stop it as `NEEDS_ATTENTION`. Remaining steps are explicitly `NOT_RUN`.
- Every invocation goes through `ToolRegistry.run`, retaining its existing permission checks, approval flow, audit events, timeout, execution mode, and verification.
- A callback receives step status updates so an app-level owner can persist them in the existing task/event log.

## Minimal integration point
The Android owner can bind the engine to existing components without creating another tool execution path:

```kotlin
val engine = ToolWorkflowEngine.bind(
    registry = container.registry,
    context = container.toolContext,
    approve = { spec, args -> requestOwnerApproval(spec, args) },
)
val result = engine.execute(plan, taskId = taskId.toString()) { step ->
    container.db.addTaskEvent(taskId, "workflow_step", "${step.stepId}: ${step.state}")
}
```

The approval function above is an integration placeholder; it must be wired to the app's real approval UI, not replaced by an automatic allow callback.

## Example plan
A generation tool can produce a project description, a build tool can consume that verified output, and a test tool can consume the verified build artifact:

```kotlin
val plan = ToolWorkflowPlan(
    id = "createApp",
    title = "Create and verify an Android app",
    steps = listOf(
        ToolWorkflowStep("generate", "project.generate",
            mapOf("brief" to WorkflowValue.Text("A simple notes app"))),
        ToolWorkflowStep("build", "project.build",
            mapOf("source" to WorkflowValue.FromStep("generate"))),
        ToolWorkflowStep("test", "project.test",
            mapOf("artifact" to WorkflowValue.FromStep("build"))),
    ),
)
```

Those sample tool names are illustrative. The engine refuses to execute them unless matching tools are actually registered and enabled.

## Not yet implemented by this change
- The workflow factory is exposed in the existing Plans screen, not as a fully conversational one-sentence workflow interaction inside chat.
- A durable workflow catalog and immutable version history exist, but automatic resume of a half-completed workflow run is intentionally not enabled: after process death, the owner must inspect uncertain outcomes before retrying.
- No dynamically compiled Kotlin/Python/shell code is allowed or run by the tool factory. A declarative workflow can only compose already registered tools; creating and safely installing an entirely new executable tool package is still future work.
- No parallel execution or automatic retry is enabled.
- No candidate application is installed by the workflow engine.
- Real-device execution still depends on the separate DRAK Device Lab and Android's owner-consent requirements.

## Safety and acceptance rules
- Generated workflows can only compose tools already registered in the app.
- A future generated tool must pass static review, sandboxing, signature/version checks, explicit registration, and tests before it can be enabled.
- No step may claim success unless the underlying tool reports `VERIFIED`.
- Never treat emulator or mock results as OPPO A3s evidence.
- Never send private files, recordings, images, credentials, or user conversations to a remote service without explicit owner approval.
