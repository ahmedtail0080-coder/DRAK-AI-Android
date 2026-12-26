package com.drak.ai.brain

/**
 * Distinguishes WHY the private brain does not answer. A reply to a real question only proves the server produced text,
 * not that it reasons well: quality is judged separately by the evaluation suites.
 */
enum class BrainProblem { NOT_CONFIGURED, SERVER_UNREACHABLE, AUTH_REJECTED, MODEL_NOT_FOUND, INFERENCE_FAILED, ANSWERED }

data class BrainDiagnosis(val problem: BrainProblem, val text: String, val answer: String? = null)

object BrainDiagnoser {
    const val QUESTION = "ما هي عاصمة مصر؟ أجب بجملة عربية قصيرة."

    fun classifyTransportError(message: String?): BrainProblem {
        val m = (message ?: "").lowercase()
        return when {
            "401" in m || "403" in m || "unauthorized" in m || "forbidden" in m -> BrainProblem.AUTH_REJECTED
            "unable to resolve" in m || "failed to connect" in m || "connection refused" in m || "timeout" in m || "timed out" in m ||
                "unreachable" in m || "econnrefused" in m || "انتهت المهلة" in m || "ssl" in m || "handshake" in m -> BrainProblem.SERVER_UNREACHABLE
            else -> BrainProblem.INFERENCE_FAILED
        }
    }

    /** null = the server did not list models (some servers do not) or the model is listed. */
    fun modelProblem(listed: List<String>, wanted: String): BrainDiagnosis? =
        if (listed.isNotEmpty() && listed.none { it == wanted })
            BrainDiagnosis(BrainProblem.MODEL_NOT_FOUND, "الخادم يعمل لكنه لا يعرض نموذجًا باسم «$wanted». المتاح: ${listed.take(5).joinToString("، ")}")
        else null

    fun fromError(message: String?, stage: String): BrainDiagnosis {
        val p = classifyTransportError(message)
        val t = when (p) {
            BrainProblem.AUTH_REJECTED -> "الخادم رفض المفتاح (401/403). راجع مفتاح الخادم."
            BrainProblem.SERVER_UNREACHABLE -> "الخادم غير متصل: لا يستجيب على العنوان المضبوط. تأكد أن الخادم يعمل وأن العنوان والمنفذ صحيحان. (${message.orEmpty().take(100)})"
            else -> "الخادم متصل لكن الاستدلال فشل أثناء $stage: ${message.orEmpty().take(140)}"
        }
        return BrainDiagnosis(p, t)
    }

    fun fromAnswer(answer: String?): BrainDiagnosis =
        if (answer.isNullOrBlank()) BrainDiagnosis(BrainProblem.INFERENCE_FAILED, "الخادم متصل لكنه أعاد ردًا فارغًا.")
        else BrainDiagnosis(BrainProblem.ANSWERED, "الخادم أجاب فعليًا عن سؤال عربي. هذا يثبت التشغيل فقط، وليس جودة التفكير.", answer.trim().take(300))
}
