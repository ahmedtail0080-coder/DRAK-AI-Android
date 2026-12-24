package com.drak.ai.tools

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * Safe, deterministic workflow composition over the existing ToolRegistry.
 *
 * This does NOT execute generated source code. A workflow can only call tools already
 * registered in ToolRegistry, so generated workflows cannot create a shell or bypass
 * the existing permission / approval / audit / verification gates.
 */
sealed class WorkflowValue {
    data class Text(val value: String) : WorkflowValue()
    data class Flag(val value: Boolean) : WorkflowValue()
    data class Whole(val value: Long) : WorkflowValue()
    data class Decimal(val value: Double) : WorkflowValue()
    data object Empty : WorkflowValue()
    /** Uses the verified text result of an earlier step as a string argument. */
    data class FromStep(val stepId: String) : WorkflowValue()
}

data class ToolWorkflowStep(
    val id: String,
    val toolName: String,
    val arguments: Map<String, WorkflowValue> = emptyMap(),
    /** Explicit dependencies; FromStep references are also treated as dependencies. */
    val dependsOn: Set<String> = emptySet(),
)

data class ToolWorkflowPlan(
    val id: String,
    val title: String,
    val steps: List<ToolWorkflowStep>,
)

enum class WorkflowRunState { COMPLETED, INVALID, FAILED, NEEDS_ATTENTION }
enum class WorkflowStepState { VERIFIED, FAILED, BLOCKED, NOT_RUN }

data class WorkflowStepResult(
    val stepId: String,
    val toolName: String,
    val state: WorkflowStepState,
    val toolStatus: ToolStatus? = null,
    val detail: String,
)

data class ToolWorkflowResult(
    val planId: String,
    val state: WorkflowRunState,
    val steps: List<WorkflowStepResult>,
    val validationErrors: List<String> = emptyList(),
) {
    val verifiedCount: Int get() = steps.count { it.state == WorkflowStepState.VERIFIED }
    val failedCount: Int get() = steps.count { it.state == WorkflowStepState.FAILED }
    val blockedCount: Int get() = steps.count { it.state == WorkflowStepState.BLOCKED }
    val notRunCount: Int get() = steps.count { it.state == WorkflowStepState.NOT_RUN }
}

/**
 * Runs existing, allow-listed tools sequentially. Sequential execution is intentional for
 * the first version: it makes dependencies, approvals, audit order, and rollback boundaries
 * predictable on low-RAM Android devices.
 */
class ToolWorkflowEngine(
    private val toolExists: (String) -> Boolean,
    private val invoke: suspend (toolName: String, arguments: JSONObject, taskId: String) -> ToolResult,
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
) {
    fun validate(plan: ToolWorkflowPlan): List<String> {
        val errors = mutableListOf<String>()
        if (!validId(plan.id)) errors += "معرّف سير العمل غير صالح"
        if (plan.title.isBlank() || plan.title.length > MAX_TITLE) errors += "عنوان سير العمل فارغ أو طويل"
        if (plan.steps.isEmpty()) errors += "سير العمل لا يحتوي على خطوات"
        if (plan.steps.size > maxSteps) errors += "عدد الخطوات يتجاوز الحد $maxSteps"

        val seen = linkedSetOf<String>()
        plan.steps.forEachIndexed { index, step ->
            if (!validId(step.id)) errors += "معرّف خطوة غير صالح عند الموضع ${index + 1}"
            if (!seen.add(step.id)) errors += "معرّف خطوة مكرر: ${step.id}"
            if (!validId(step.toolName)) errors += "اسم أداة غير صالح في الخطوة ${step.id}"
            else if (!toolExists(step.toolName)) errors += "الأداة غير مسجلة أو غير مفعلة: ${step.toolName}"
            if (step.arguments.size > MAX_ARGUMENTS) errors += "عدد مدخلات الخطوة ${step.id} كبير"
            if (step.arguments.keys.any { !validArgumentName(it) }) errors += "اسم مدخل غير صالح في الخطوة ${step.id}"

            val refs = step.arguments.values.filterIsInstance<WorkflowValue.FromStep>().map { it.stepId }.toSet()
            (step.dependsOn + refs).forEach { dependency ->
                val earlier = plan.steps.take(index).any { it.id == dependency }
                if (!earlier) errors += "الخطوة ${step.id} تعتمد على خطوة غير سابقة أو غير موجودة: $dependency"
            }
            step.arguments.forEach { (key, value) ->
                when (value) {
                    is WorkflowValue.Text -> if (value.value.length > MAX_TEXT_VALUE) errors += "قيمة النص طويلة جدًا: ${step.id}.$key"
                    is WorkflowValue.Decimal -> if (!value.value.isFinite()) errors += "قيمة رقمية غير صالحة: ${step.id}.$key"
                    is WorkflowValue.FromStep -> if (!validId(value.stepId)) errors += "مرجع خطوة غير صالح: ${step.id}.$key"
                    else -> Unit
                }
            }
        }
        return errors.distinct()
    }

    suspend fun execute(
        plan: ToolWorkflowPlan,
        taskId: String = plan.id,
        onStep: (suspend (WorkflowStepResult) -> Unit)? = null,
    ): ToolWorkflowResult {
        val errors = validate(plan)
        if (errors.isNotEmpty()) return ToolWorkflowResult(plan.id, WorkflowRunState.INVALID, emptyList(), errors)

        val results = mutableListOf<WorkflowStepResult>()
        val verifiedOutputs = linkedMapOf<String, String>()
        plan.steps.forEachIndexed { index, step ->
            val args = resolveArguments(step, verifiedOutputs)
            val result = try {
                invoke(step.toolName, args, "$taskId:${step.id}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ToolResult(ToolStatus.FAILED, "تعذر تشغيل الأداة: ${failure.javaClass.simpleName}")
            }
            val stepResult = when (result.status) {
                ToolStatus.VERIFIED -> {
                    verifiedOutputs[step.id] = result.text.take(MAX_OUTPUT_VALUE)
                    WorkflowStepResult(step.id, step.toolName, WorkflowStepState.VERIFIED, result.status, result.text.take(MAX_DETAIL))
                }
                ToolStatus.FAILED, ToolStatus.TIMEOUT -> WorkflowStepResult(
                    step.id, step.toolName, WorkflowStepState.FAILED, result.status, result.text.take(MAX_DETAIL),
                )
                else -> WorkflowStepResult(
                    step.id, step.toolName, WorkflowStepState.BLOCKED, result.status,
                    "توقفت السلسلة لأن نتيجة الأداة لم تكن مؤكدة: ${result.status}. ${result.text}".take(MAX_DETAIL),
                )
            }
            results += stepResult
            notify(onStep, stepResult)

            if (stepResult.state != WorkflowStepState.VERIFIED) {
                plan.steps.drop(index + 1).forEach { remaining ->
                    val notRun = WorkflowStepResult(
                        remaining.id, remaining.toolName, WorkflowStepState.NOT_RUN, null,
                        "لم تُنفذ بسبب توقف الخطوة ${step.id}",
                    )
                    results += notRun
                    notify(onStep, notRun)
                }
                val state = if (stepResult.state == WorkflowStepState.FAILED) WorkflowRunState.FAILED else WorkflowRunState.NEEDS_ATTENTION
                return ToolWorkflowResult(plan.id, state, results)
            }
        }
        return ToolWorkflowResult(plan.id, WorkflowRunState.COMPLETED, results)
    }

    private suspend fun notify(
        callback: (suspend (WorkflowStepResult) -> Unit)?,
        result: WorkflowStepResult,
    ) {
        try {
            callback?.invoke(result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Reporting must not cause a verified tool action to be repeated.
        }
    }

    private fun resolveArguments(step: ToolWorkflowStep, outputs: Map<String, String>): JSONObject =
        JSONObject().apply {
            step.arguments.forEach { (key, value) ->
                when (value) {
                    is WorkflowValue.Text -> put(key, value.value)
                    is WorkflowValue.Flag -> put(key, value.value)
                    is WorkflowValue.Whole -> put(key, value.value)
                    is WorkflowValue.Decimal -> put(key, value.value)
                    WorkflowValue.Empty -> put(key, JSONObject.NULL)
                    is WorkflowValue.FromStep -> put(key, outputs.getValue(value.stepId))
                }
            }
        }

    private fun validId(value: String) = value.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}"))
    private fun validArgumentName(value: String) = value.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,63}"))

    companion object {
        /** Binds the workflow engine to the app's existing registry; no new execution path is introduced. */
        fun bind(
            registry: ToolRegistry,
            context: ToolContext,
            approve: suspend (ToolSpec, JSONObject) -> Boolean,
            maxSteps: Int = DEFAULT_MAX_STEPS,
        ): ToolWorkflowEngine = ToolWorkflowEngine(
            toolExists = { name -> registry.enabledSpecs().any { it.name == name } },
            invoke = { name, args, taskId ->
                registry.run(name, args, context, taskId) { spec, toolArgs -> approve(spec, toolArgs) }
            },
            maxSteps = maxSteps,
        )

        const val DEFAULT_MAX_STEPS = 32
        private const val MAX_TITLE = 120
        private const val MAX_ARGUMENTS = 24
        private const val MAX_TEXT_VALUE = 8_192
        private const val MAX_OUTPUT_VALUE = 8_192
        private const val MAX_DETAIL = 600
    }
}
