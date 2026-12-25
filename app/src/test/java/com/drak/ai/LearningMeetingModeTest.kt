package com.drak.ai

import com.drak.ai.learning.LessonExtractor
import com.drak.ai.learning.LessonPipeline
import com.drak.ai.learning.LessonRights
import com.drak.ai.learning.LessonStage
import com.drak.ai.meeting.LearningMeetingContext
import com.drak.ai.meeting.MeetingRole
import com.drak.ai.meeting.MeetingSetup
import com.drak.ai.meeting.MeetingValidator
import com.drak.ai.meeting.ProviderView
import com.drak.ai.meeting.SetupMember
import org.junit.Assert.*
import org.junit.Test

class LearningMeetingModeTest {
    private val providers = mapOf(
        "teacher" to ProviderView("teacher", "Teacher model", "teacher-model", true, "متصل"),
        "dahrooga" to ProviderView("dahrooga", "Dahrooga learner", "gemini-3.8-flash", true, "متصل"),
    )

    @Test fun learningContextPersistsMarkerButHidesItFromUserFacingContext() {
        val raw = "شرح أساسيات بناء نموذج لغوي"
        val encoded = LearningMeetingContext.encode(raw, true)
        assertTrue(LearningMeetingContext.isLearning(encoded))
        assertEquals(raw, LearningMeetingContext.visible(encoded))
        assertFalse(LearningMeetingContext.isLearning(LearningMeetingContext.encode(raw, false)))
        assertEquals(raw, LearningMeetingContext.visible(LearningMeetingContext.encode(raw, false)))
    }

    @Test fun learningMeetingRequiresTwoDistinctModelsStudentRoleAndSpendCap() {
        val valid = MeetingSetup(
            name = "جلسة تعلّم",
            goal = "تعليم دحروجة مبادئ النماذج اللغوية",
            context = "",
            managerId = "teacher",
            members = listOf(
                SetupMember("teacher", null),
                SetupMember("dahrooga", MeetingRole.STUDENT),
            ),
            maxRounds = 2,
            maxMinutes = 10,
            budgetMicro = 1_000_000,
            budgetCurrency = "USD",
            learningSession = true,
        )
        assertTrue(MeetingValidator.validate(valid, providers).isEmpty())
        assertTrue(MeetingValidator.validate(valid.copy(budgetMicro = null, budgetCurrency = null), providers).any { it.contains("ميزانية") })
        assertTrue(MeetingValidator.validate(valid.copy(members = listOf(SetupMember("teacher", null), SetupMember("dahrooga", MeetingRole.ANALYST))), providers).any { it.contains("المتعلّم") })
        assertTrue(MeetingValidator.validate(valid.copy(members = listOf(SetupMember("teacher", null), SetupMember("teacher", MeetingRole.STUDENT))), providers).any { it.contains("مشارك مكرر") })
    }

    @Test fun learningMeetingExtractsTeacherTeachBackAndAgreementAsReviewableLessons() {
        val lessons = LessonExtractor.fromLearningMeeting(
            meetingId = 22,
            goal = "أساسيات تدريب النماذج اللغوية",
            teacherId = "teacher",
            studentId = "dahrooga",
            opinions = mapOf(
                "teacher" to "شرح المعلّم: يبدأ التدريب بتهيئة الأوزان عشوائيًا ثم يتعلم توقع الرمز التالي.",
                "dahrooga" to "إعادة شرح المتعلّم: النموذج يعدّل أوزانه لتقليل خطأ التنبؤ بالرمز التالي.",
            ),
            agreements = listOf("اتفق المشاركان على ضرورة تقسيم البيانات إلى تدريب وتحقق واختبار."),
            recommendation = "ابدأ بمثال صغير ثم اختبر انخفاض خسارة التحقق.",
            structured = true,
        )
        assertEquals(4, lessons.size)
        assertTrue(lessons.all { it.stage == LessonStage.CANDIDATE })
        assertTrue(lessons.all { it.sourceModel == LessonRights.MEETING })
        assertTrue(lessons.any { it.text.startsWith("شرح المعلّم:") })
        assertTrue(lessons.any { it.text.startsWith("إعادة شرح المتعلّم:") })

        val pipeline = LessonPipeline(LessonRights.default)
        lessons.forEach { pipeline.propose(it) }
        assertTrue(pipeline.all().all { it.stage == LessonStage.CANDIDATE })
        pipeline.all().forEach { pipeline.verify(it.id, "human-review", true); pipeline.approve(it.id); pipeline.promoteToTraining(it.id) }
        assertTrue(pipeline.trainingSet().isEmpty())
        assertEquals(lessons.size, pipeline.memorySet().size)
        assertTrue(LessonExtractor.fromLearningMeeting(23, "موضوع", "teacher", "dahrooga", emptyMap(), emptyList(), "", false).isEmpty())
    }
}
