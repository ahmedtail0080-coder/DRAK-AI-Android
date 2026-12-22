package com.drak.ai.learning

import com.drak.ai.security.Redactor

/** Memory (facts for retrieval) and weight training are separate. A lesson only becomes training data after every gate. */
enum class LessonStage { CANDIDATE, VERIFIED, APPROVED, TRAINING_READY, REJECTED }

data class Lesson(
    val id: String,
    val skill: String,
    val text: String,
    val sourceModel: String,          // who produced it (provenance)
    val context: String,              // meeting/task it came from
    val sensitive: Boolean = false,
    val stage: LessonStage = LessonStage.CANDIDATE,
    val rejectReason: String? = null,
    val checks: List<String> = emptyList(),
)

/** Per-source rights flag: can outputs of this provider be used to train our weights? Unknown = no. */
data class SourceRights(val retrievalAllowed: Boolean, val trainingAllowed: Boolean)

class LessonPipeline(private val rights: Map<String, SourceRights> = emptyMap()) {
    private val items = LinkedHashMap<String, Lesson>()
    fun all() = items.values.toList()
    fun get(id: String) = items[id]

    fun propose(l: Lesson): Lesson {
        val clean = l.copy(text = Redactor.redact(l.text), stage = LessonStage.CANDIDATE)
        val r = rights[l.sourceModel]
        val out = when {
            clean.text.isBlank() -> clean.copy(stage = LessonStage.REJECTED, rejectReason = "empty")
            r == null || !r.retrievalAllowed -> clean.copy(stage = LessonStage.REJECTED, rejectReason = "source rights unknown or not allowed")
            else -> clean
        }
        items[out.id] = out
        return out
    }

    /** Verification needs an independent passing test result; a lesson never verifies itself. */
    fun verify(id: String, testName: String, passed: Boolean): Lesson? {
        val l = items[id] ?: return null
        if (l.stage != LessonStage.CANDIDATE) return l
        val n = if (passed) l.copy(stage = LessonStage.VERIFIED, checks = l.checks + "pass:$testName")
        else l.copy(stage = LessonStage.REJECTED, rejectReason = "failed test $testName", checks = l.checks + "fail:$testName")
        items[id] = n; return n
    }

    /** User approval is explicit; sensitive lessons additionally require [confirmSensitive]. */
    fun approve(id: String, confirmSensitive: Boolean = false): Lesson? {
        val l = items[id] ?: return null
        if (l.stage != LessonStage.VERIFIED) return l
        if (l.sensitive && !confirmSensitive) return l
        val n = l.copy(stage = LessonStage.APPROVED); items[id] = n; return n
    }

    /** Only approved lessons from sources whose terms allow training are exported for fine-tuning review. */
    fun promoteToTraining(id: String): Lesson? {
        val l = items[id] ?: return null
        if (l.stage != LessonStage.APPROVED) return l
        if (rights[l.sourceModel]?.trainingAllowed != true) return l   // stays APPROVED: usable as memory only
        val n = l.copy(stage = LessonStage.TRAINING_READY); items[id] = n; return n
    }

    fun trainingSet() = items.values.filter { it.stage == LessonStage.TRAINING_READY }
    fun memorySet() = items.values.filter { it.stage == LessonStage.APPROVED || it.stage == LessonStage.TRAINING_READY }
}
