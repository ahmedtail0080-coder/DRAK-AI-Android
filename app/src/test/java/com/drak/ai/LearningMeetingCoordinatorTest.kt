package com.drak.ai

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.ToolSession
import com.drak.ai.meeting.*
import com.drak.ai.model.ChatTurn
import com.drak.ai.model.Participant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** End-to-end coordinator flow using deterministic mock providers only. */
@OptIn(ExperimentalCoroutinesApi::class)
class LearningMeetingCoordinatorTest {
    private class Script(
        override val id: String,
        private val answer: suspend (String, List<ChatTurn>) -> String,
    ) : AiProvider {
        val prompts = mutableListOf<String>()
        override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String {
            prompts += system
            return answer(system, turns)
        }
    }

    private class Sink : MeetingSink {
        val speakers = mutableListOf<Pair<String, String>>()
        override fun emit(memberId: String, name: String, text: String) { speakers += memberId to text }
        override fun system(text: String) {}
    }

    private val noConflict = """{"conflicts":[],"done":true,"reason":"انتهى الشرح"}"""
    private val summary = """{
        "opinions":{
            "teacher":"شرح المعلّم: شرح أساسيات التدريب بمثال واضح.",
            "student":"إعادة شرح المتعلّم: فهمت كيف يتعلم النموذج من الخطأ."
        },
        "agreements":["اتفق الطرفان على اختبار الفهم بمثال جديد."],
        "disagreements":[],
        "evidence":[],
        "assumptions":[],
        "unverified":[],
        "recommendation":"راجع المثال ثم جرّب مثالًا آخر.",
        "confidence_note":"ملخص جلسة اختبارية"
    }"""

    @Test fun plannerCannotOmitTheLearnerFromASupervisedMeeting() = runTest {
        val teacher = Script("teacher") { system, _ ->
            when {
                system.contains("Plan a structured discussion") ->
                    // Valid JSON, but deliberately omits the student. Both roles are pinned by the app.
                    """{"analysis":"درس","assignments":[{"id":"teacher","role":"ANALYST","task":"اشرح"}],"order":["teacher"],"rounds":1}"""
                system.contains("find real disagreements") -> noConflict
                system.contains("final summary of a multi-AI meeting") -> summary
                else -> "شرح المعلّم: أتعلم كيف يقلّل النموذج خطأ التوقع."
            }
        }
        val student = Script("student") { _, _ ->
            "إعادة شرح المتعلّم: أحاول شرح الفكرة بمثال من عندي."
        }
        val roleInstruction: (MeetingRole) -> String = { role ->
            when (role) {
                MeetingRole.TEACHER -> "LEARNING_TEACHER_RULE"
                MeetingRole.STUDENT -> "LEARNING_STUDENT_RULE"
                else -> role.defaultInstruction
            }
        }
        val sink = Sink()
        val outcome = MeetingCoordinator(
            members = listOf(
                Member(Participant("teacher", "المعلّم", "teacher"), teacher, MeetingRole.TEACHER),
                Member(Participant("student", "دحروجة", "student"), student, MeetingRole.STUDENT),
            ),
            coordinatorId = "teacher",
            config = CoordinatorConfig(maxRounds = 1, roleInstruction = roleInstruction),
            sink = sink,
        ).run("[DRAK_LEARNING_SESSION] درس تجريبي")

        assertEquals(StopReason.FINISHED, outcome.stopReason)
        assertEquals(setOf("teacher", "student"), outcome.plan!!.assignments.map { it.memberId }.toSet())
        assertEquals(setOf(MeetingRole.TEACHER, MeetingRole.STUDENT), outcome.plan!!.assignments.map { it.role }.toSet())
        assertEquals(setOf("teacher", "student"), outcome.plan!!.order.toSet())
        assertTrue("teacher contributed", sink.speakers.any { it.first == "teacher" && it.second.startsWith("شرح المعلّم:") })
        assertTrue("learner contributed", sink.speakers.any { it.first == "student" && it.second.startsWith("إعادة شرح المتعلّم:") })
        assertTrue("teacher instruction applied", teacher.prompts.any { it.contains("LEARNING_TEACHER_RULE") })
        assertTrue("student instruction applied", student.prompts.any { it.contains("LEARNING_STUDENT_RULE") })
        assertTrue(outcome.summary!!.structured)
        assertTrue(outcome.summary!!.opinions.containsKey("student"))
    }
}
