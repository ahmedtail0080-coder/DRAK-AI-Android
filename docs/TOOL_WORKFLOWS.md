# DRAK Tool Workflows — implementation status

## Purpose
Compose existing registered tools into a bounded, auditable workflow. A workflow is a plan over the app's existing allow-listed tools; it is not an arbitrary code-execution facility.

## Implemented in this change
- `ToolWorkflowEngine` validates a plan before executing any step.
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
- No workflow editor or natural-language planner UI is wired into chat.
- No durable workflow-plan catalog or crash-resume database is added yet.
- No dynamically compiled Kotlin/Python/shell code is allowed or run by the tool factory.
- No parallel execution or automatic retry is enabled.
- No candidate application is installed by the workflow engine.
- Real-device execution still depends on the separate DRAK Device Lab and Android's owner-consent requirements.

## Safety and acceptance rules
- Generated workflows can only compose tools already registered in the app.
- A future generated tool must pass static review, sandboxing, signature/version checks, explicit registration, and tests before it can be enabled.
- No step may claim success unless the underlying tool reports `VERIFIED`.
- Never treat emulator or mock results as OPPO A3s evidence.
- Never send private files, recordings, images, credentials, or user conversations to a remote service without explicit owner approval.
