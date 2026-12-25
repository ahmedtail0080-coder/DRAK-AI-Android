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

class LessonPipeline(private val rights: Map<String, SourceRights> = emptyMap(), initial: List<Lesson> = emptyList()) {
    private val items = LinkedHashMap<String, Lesson>().also { m -> initial.forEach { m[it.id] = it } }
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

/** Default rights: what a meeting concluded may be remembered, but is never training data unless the user's own words. Unknown sources are rejected. */
object LessonRights {
    const val MEETING = "meeting-consensus"
    const val USER = "user"
    val default = mapOf(MEETING to SourceRights(retrievalAllowed = true, trainingAllowed = false), USER to SourceRights(true, true))
}

/** Candidate lessons from a finished meeting: only what the participants AGREED on plus the recommendation. Opinions/disagreements/unverified items are never lessons. */

    /**
     * Learning-session output is stored as reviewable knowledge candidates. It is NOT automatically
     * promoted to weight-training data: external model output rights default to memory-only.
     */
    fun fromLearningMeeting(
        meetingId: Long,
        goal: String,
        teacherId: String,
        studentId: String,
        opinions: Map<String, String>,
        agreements: List<String>,
        recommendation: String,
        structured: Boolean,
    ): List<Lesson> {
        if (!structured) return emptyList()
        val skill = goal.trim().replace(Regex("\\s+"), " ").take(40).ifBlank { "تعلم دحروجة" }
        val texts = buildList {
            opinions[teacherId]?.takeIf { it.length >= 12 }?.let { add("شرح المعلّم: $it") }
            opinions[studentId]?.takeIf { it.length >= 12 }?.let { add("إعادة شرح المتعلّم: $it") }
            agreements.map { it.trim() }.filter { it.length >= 12 }.forEach { add("نقطة تعليمية متفق عليها: $it") }
            recommendation.trim().takeIf { it.length >= 12 }?.let { add("خطوة متابعة مقترحة: $it") }
        }.distinct().take(8)
        return texts.mapIndexed { i, text ->
            Lesson("lm$meetingId-$i", skill, text.take(600), LessonRights.MEETING, "learning-meeting:$meetingId")
        }
    }

object LessonExtractor {
    fun fromMeeting(meetingId: Long, goal: String, agreements: List<String>, recommendation: String, structured: Boolean): List<Lesson> {
        if (!structured) return emptyList()
        val skill = goal.trim().replace(Regex("\\s+"), " ").take(40).ifBlank { "اجتماع" }
        val texts = (agreements.map { it.trim() } + recommendation.trim()).filter { it.length >= 12 }.distinct().take(8)
        return texts.mapIndexed { i, t -> Lesson("m$meetingId-$i", skill, t.take(600), LessonRights.MEETING, "meeting:$meetingId") }
    }
}
