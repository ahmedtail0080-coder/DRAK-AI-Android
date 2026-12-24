package com.drak.ai.ai

import com.drak.ai.meeting.JsonExtract
import com.drak.ai.tools.ToolSpec
import com.drak.ai.tools.ToolWorkflowEngine
import com.drak.ai.tools.ToolWorkflowPlan
import com.drak.ai.tools.ToolWorkflowStep
import com.drak.ai.tools.WorkflowValue
import org.json.JSONArray
import org.json.JSONObject

/** Strict parser for model-proposed declarative workflows. It never accepts executable source code. */
object ToolWorkflowPlanParser {
    fun parse(
        raw: String,
        workflowId: String,
        specs: List<ToolSpec>,
        maxSteps: Int = ToolWorkflowEngine.DEFAULT_MAX_STEPS,
    ): ToolWorkflowPlan {
        require(workflowId.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}"))) { "معرّف سير العمل غير صالح" }
        val root = JsonExtract.firstObject(raw) ?: throw IllegalArgumentException("لم يرجع النموذج JSON صالحًا")
        val title = root.optString("title").trim().take(120)
        require(title.isNotBlank()) { "عنوان سير العمل مطلوب" }
        val array = root.optJSONArray("steps") ?: throw IllegalArgumentException("قائمة الخطوات غير موجودة")
        require(array.length() in 1..maxSteps) { "عدد الخطوات يجب أن يكون بين 1 و$maxSteps" }

        val byName = specs.associateBy { it.name }
        val steps = List(array.length()) { index ->
            val row = array.optJSONObject(index) ?: throw IllegalArgumentException("الخطوة ${index + 1} ليست كائن JSON")
            val stepId = row.optString("id").trim()
            val toolName = row.optString("tool").trim()
            val spec = byName[toolName] ?: throw IllegalArgumentException("الأداة غير موجودة أو غير مفعلة: $toolName")
            val argsObject = row.optJSONObject("arguments") ?: JSONObject()
            val args = parseArguments(argsObject, spec)
            val depsArray = row.optJSONArray("dependsOn") ?: JSONArray()
            val deps = buildSet {
                for (i in 0 until depsArray.length()) {
                    add(depsArray.optString(i).trim().also { require(it.isNotBlank()) { "اعتماد فارغ في الخطوة $stepId" } })
                }
            }
            ToolWorkflowStep(stepId, toolName, args, deps)
        }

        val plan = ToolWorkflowPlan(workflowId, title, steps)
        val validator = ToolWorkflowEngine(
            toolExists = { name -> byName.containsKey(name) },
            invoke = { _, _, _ -> com.drak.ai.tools.ToolResult(com.drak.ai.tools.ToolStatus.FAILED, "parse-only") },
            maxSteps = maxSteps,
        )
        val errors = validator.validate(plan)
        require(errors.isEmpty()) { errors.joinToString("؛ ") }
        return plan
    }

    private fun parseArguments(args: JSONObject, spec: ToolSpec): Map<String, WorkflowValue> {
        val schema = runCatching { JSONObject(spec.schemaJson) }.getOrElse {
            throw IllegalArgumentException("مخطط مدخلات الأداة غير صالح: ${spec.name}")
        }
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        val requiredArray = schema.optJSONArray("required") ?: JSONArray()
        val required = (0 until requiredArray.length()).map { requiredArray.getString(it) }.toSet()
        val keys = args.keys().asSequence().toSet()
        val unknown = keys - properties.keySetCompat()
        require(unknown.isEmpty()) { "مدخلات غير معروفة للأداة ${spec.name}: ${unknown.joinToString()}" }
        val missing = required - keys
        require(missing.isEmpty()) { "مدخلات مطلوبة ناقصة للأداة ${spec.name}: ${missing.joinToString()}" }

        return buildMap {
            for (key in keys) {
                val property = properties.optJSONObject(key) ?: throw IllegalArgumentException("مخطط المدخل $key غير صالح")
                put(key, parseValue(args.get(key), property.optString("type")))
            }
        }
    }

    private fun parseValue(raw: Any, expectedType: String): WorkflowValue {
        if (raw == JSONObject.NULL) return WorkflowValue.Empty
        if (raw is JSONObject) {
            val from = raw.optString("$" + "fromStep")
            require(from.isNotBlank() && raw.length() == 1 && expectedType == "string") {
                "المرجع بين الخطوات يجب أن يكون {$" + ""fromStep"" + ": "stepId"} لمدخل نصي"
            }
            return WorkflowValue.FromStep(from)
        }
        return when (expectedType) {
            "string" -> WorkflowValue.Text(raw as? String ?: throw IllegalArgumentException("القيمة يجب أن تكون نصًا"))
            "boolean" -> WorkflowValue.Flag(raw as? Boolean ?: throw IllegalArgumentException("القيمة يجب أن تكون true أو false"))
            "integer" -> {
                val n = raw as? Number ?: throw IllegalArgumentException("القيمة يجب أن تكون عددًا صحيحًا")
                val d = n.toDouble()
                require(d.isFinite() && d % 1.0 == 0.0 && d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()) {
                    "القيمة يجب أن تكون عددًا صحيحًا صالحًا"
                }
                WorkflowValue.Whole(n.toLong())
            }
            "number" -> {
                val n = raw as? Number ?: throw IllegalArgumentException("القيمة يجب أن تكون رقمًا")
                val d = n.toDouble()
                require(d.isFinite()) { "القيمة الرقمية غير صالحة" }
                WorkflowValue.Decimal(d)
            }
            else -> throw IllegalArgumentException("نوع المدخل غير مدعوم: $expectedType")
        }
    }

    private fun JSONObject.keySetCompat(): Set<String> {
        val out = linkedSetOf<String>()
        val iterator = keys()
        while (iterator.hasNext()) out += iterator.next()
        return out
    }
}
