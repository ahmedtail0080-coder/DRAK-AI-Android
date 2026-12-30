package com.drak.ai.brain

import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import org.json.JSONArray
import org.json.JSONObject

enum class ToolSpecAuditSeverity { ERROR, WARNING }

data class ToolSpecAuditFinding(
    val tool: String,
    val code: String,
    val severity: ToolSpecAuditSeverity,
    val detail: String,
)

data class ToolSpecAuditReport(
    val totalTools: Int,
    val validSchemas: Int,
    val elevatedRiskTools: Int,
    val elevatedRiskWithApproval: Int,
    val toolsWithVerification: Int,
    val findings: List<ToolSpecAuditFinding>,
) {
    val errors: Int get() = findings.count { it.severity == ToolSpecAuditSeverity.ERROR }
    val warnings: Int get() = findings.count { it.severity == ToolSpecAuditSeverity.WARNING }
    val passed: Boolean get() = errors == 0
}

/**
 * Static governance audit over the actual registered ToolSpec allow-list.
 * This does not execute tools or infer safety from their names. Runtime approval and
 * ToolRegistry verification remain authoritative; this report catches metadata drift.
 */
object ToolSpecAuditor {
    private val supportedJsonTypes = setOf("string", "number", "integer", "boolean", "array", "object", "null")

    fun inspect(specs: List<ToolSpec>): ToolSpecAuditReport {
        val findings = mutableListOf<ToolSpecAuditFinding>()
        val validSchemas = mutableSetOf<String>()
        val elevated = specs.filter { it.risk != Risk.LOW }

        specs.groupBy { it.name }.filter { it.key.isBlank() || it.value.size > 1 }.forEach { (name, duplicates) ->
            findings += ToolSpecAuditFinding(
                tool = name.ifBlank { "(اسم فارغ)" },
                code = "DUPLICATE_OR_EMPTY_NAME",
                severity = ToolSpecAuditSeverity.ERROR,
                detail = if (name.isBlank()) "اسم الأداة فارغ." else "اسم الأداة مكرر ${duplicates.size} مرات؛ سيؤدي التسجيل بالاسم إلى استبدال تعريف."
            )
        }

        specs.forEach { spec ->
            if (spec.name.isBlank() || spec.name.length > 128 || spec.name.any { it.isWhitespace() }) {
                findings += ToolSpecAuditFinding(
                    spec.name.ifBlank { "(اسم فارغ)" }, "INVALID_NAME", ToolSpecAuditSeverity.ERROR,
                    "اسم الأداة يجب ألا يكون فارغًا أو يتجاوز 128 محرفًا أو يحتوي مسافات."
                )
            }

            val schemaIssue = inspectSchema(spec.schemaJson)
            if (schemaIssue == null) validSchemas += spec.name
            else findings += ToolSpecAuditFinding(spec.name, "INVALID_SCHEMA", ToolSpecAuditSeverity.ERROR, schemaIssue)

            if (spec.risk != Risk.LOW && !spec.requiresApproval) {
                findings += ToolSpecAuditFinding(
                    spec.name, "ELEVATED_RISK_WITHOUT_APPROVAL", ToolSpecAuditSeverity.ERROR,
                    "الأداة متوسطة/عالية الخطورة ولا تشترط موافقة المستخدم."
                )
            }

            if (!spec.readOnly && spec.verification.isBlank()) {
                findings += ToolSpecAuditFinding(
                    spec.name, "MISSING_VERIFICATION_CONTRACT", ToolSpecAuditSeverity.WARNING,
                    "الأداة ليست للقراءة فقط ولا تشرح كيف يُتحقق من الأثر بعد التنفيذ."
                )
            }

            if (spec.permissions.any { it.isBlank() }) {
                findings += ToolSpecAuditFinding(
                    spec.name, "EMPTY_PERMISSION", ToolSpecAuditSeverity.ERROR,
                    "قائمة الصلاحيات تحتوي اسم صلاحية فارغًا."
                )
            }
        }

        return ToolSpecAuditReport(
            totalTools = specs.size,
            validSchemas = validSchemas.size,
            elevatedRiskTools = elevated.size,
            elevatedRiskWithApproval = elevated.count { it.requiresApproval },
            toolsWithVerification = specs.count { it.verification.isNotBlank() },
            findings = findings.sortedWith(
                compareBy<ToolSpecAuditFinding> { it.severity.ordinal }
                    .thenBy { it.tool }
                    .thenBy { it.code }
            ),
        )
    }

    private fun inspectSchema(raw: String): String? {
        return try {
            val root = JSONObject(raw)
            if (root.optString("type") != "object") return "مخطط الإدخال يجب أن يكون JSON object."
            if (root.has("properties") && root.optJSONObject("properties") == null) return "properties يجب أن تكون JSON object."
            val properties = root.optJSONObject("properties") ?: JSONObject()
            val required = if (root.has("required")) root.optJSONArray("required")
                ?: return "required يجب أن تكون JSON array." else JSONArray()

            val seen = HashSet<String>()
            for (i in 0 until required.length()) {
                val key = required.optString(i)
                if (key.isBlank()) return "قائمة required تحتوي اسمًا فارغًا."
                if (!seen.add(key)) return "الحقل '$key' مكرر في required."
                if (!properties.has(key)) return "الحقل المطلوب '$key' غير موجود في properties."
            }

            val keys = properties.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val property = properties.optJSONObject(name)
                    ?: return "تعريف الحقل '$name' يجب أن يكون JSON object."
                if (property.has("type")) {
                    when (val type = property.opt("type")) {
                        is String -> if (type !in supportedJsonTypes) return "نوع الحقل '$name' غير صالح أو غير مدعوم."
                        is JSONArray -> {
                            if (type.length() == 0) return "قائمة أنواع الحقل '$name' فارغة."
                            for (i in 0 until type.length()) {
                                if (type.optString(i) !in supportedJsonTypes) return "نوع الحقل '$name' غير صالح أو غير مدعوم."
                            }
                        }
                        else -> return "نوع الحقل '$name' يجب أن يكون نصًا أو قائمة أنواع."
                    }
                }
            }
            null
        } catch (e: Exception) {
            "JSON schema غير صالح: ${e.message?.take(100) ?: e.javaClass.simpleName}"
        }
    }
}
