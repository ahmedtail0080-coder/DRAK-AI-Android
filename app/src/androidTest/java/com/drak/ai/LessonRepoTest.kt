package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.DrakDb
import com.drak.ai.learning.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LessonRepoTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "les_${System.nanoTime()}.db"
    private val db = DrakDb(ctx, name)
    @After fun tearDown() { db.close(); ctx.deleteDatabase(name) }

    @Test fun proposeIsIdempotentAndReviewFlowPersists() {
        val l = LessonExtractor.fromMeeting(5, "بناء تطبيق", listOf("اتفقوا على استخدام قاعدة بيانات محلية"), "ابدأ بنموذج أولي صغير ثم اختبره", true)
        assertEquals(2, db.lessons.propose(l)); assertEquals(0, db.lessons.propose(l))      // re-running never duplicates
        val id = l[0].id
        assertEquals(LessonStage.CANDIDATE, db.lessons.approve(id)!!.stage)               // cannot skip verification
        db.lessons.verify(id, "manual-user-check", true); assertEquals(LessonStage.VERIFIED, db.lessons.list().first { it.id == id }.stage)
        db.lessons.propose(l)                                                              // re-proposal does not reset a reviewed lesson
        assertEquals(LessonStage.VERIFIED, db.lessons.list().first { it.id == id }.stage)
        assertEquals(LessonStage.APPROVED, db.lessons.approve(id)!!.stage)
        db.lessons.reject(l[1].id); assertEquals(LessonStage.REJECTED, db.lessons.list().first { it.id == l[1].id }.stage)
        assertTrue(db.lessons.list().first { it.id == id }.checks.contains("pass:manual-user-check"))
    }
    @Test fun secretsAreRedactedBeforeStorage() {
        db.lessons.propose(listOf(Lesson("x1", "s", "المفتاح sk-abcdefghijklmnopqrstuvwx مهم جدا للاستخدام", LessonRights.MEETING, "meeting:1")))
        assertFalse(db.lessons.list().first().text.contains("sk-abcdef"))
    }
    @Test fun unknownSourceIsStoredAsRejected() {
        db.lessons.propose(listOf(Lesson("x2", "s", "نص كافي للدرس هنا", "unknown-vendor", "c")))
        assertEquals(LessonStage.REJECTED, db.lessons.list().first().stage)
    }
}
