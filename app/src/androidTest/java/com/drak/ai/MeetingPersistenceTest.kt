package com.drak.ai

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.*
import com.drak.ai.model.Message
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite on the emulator: structured meetings, ledger, recovery and migration. No providers involved. */
@RunWith(AndroidJUnit4::class)
class MeetingPersistenceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun name() = "mp_${System.nanoTime()}.db".also { names += it }
    @After fun cleanup() = names.forEach { ctx.deleteDatabase(it) }

    private fun rec() = MeetingRecord(name = "n", goal = "g", context = "c", createdAt = 10, managerId = "a", maxRounds = 3, budgetMicro = 5_000_000, budgetCurrency = "USD", objections = false)
    private fun rows() = listOf(MeetingMemberRow(0, "a", "a", "m1", "COORDINATOR", ord = 0), MeetingMemberRow(0, "b", "b", "m2", "CRITIC", ord = 1))

    @Test fun savesAndRestoresAfterCloseAndReopen() {
        val n = name(); var db = DrakDb(ctx, n)
        val id = db.createStructured(rec(), rows())
        db.beginCall(id, "plan", 0, "PLAN", "a", "m$id|plan", 1); db.completeCall(id, "plan", "خطة", 2)
        db.saveMeetingMessage(id, Message(1, "a", "A", "مرحبا"))
        db.updateMeeting(db.getMeeting(id)!!.copy(summaryJson = "{\"x\":1}", status = MeetingStatus.COMPLETED))
        db.close(); db = DrakDb(ctx, n)
        val back = db.getMeeting(id)!!
        assertEquals(3, back.maxRounds); assertFalse(back.objections); assertEquals(5_000_000L, back.budgetMicro); assertEquals(MeetingStatus.COMPLETED, back.status)
        assertEquals(listOf("a", "b"), db.members(id).map { it.participantId }); assertEquals("CRITIC", db.members(id)[1].role)
        assertEquals("خطة", db.callRow(id, "plan")!!.output); assertEquals(1, db.countMeetingMessages(id))
        assertEquals(1, db.listStructured().size); db.close()
    }

    @Test fun completedCallIsNeverOverwrittenOrReset() {
        val db = DrakDb(ctx, name()); val id = db.createStructured(rec(), rows())
        assertTrue(db.beginCall(id, "k", 1, "RESPONSE", "a", "r", 1)); assertFalse("second begin must be refused", db.beginCall(id, "k", 1, "RESPONSE", "a", "r2", 2))
        db.completeCall(id, "k", "out", 3); db.resetCall(id, "k"); assertEquals(CallStatus.COMPLETED, db.callRow(id, "k")!!.status)
        assertFalse(db.beginCall(id, "k", 1, "RESPONSE", "a", "r3", 4)); db.close()
    }

    @Test fun failedCallCanBeRetriedAndUnknownNeedsManualReset() {
        val db = DrakDb(ctx, name()); val id = db.createStructured(rec(), rows())
        db.beginCall(id, "f", 1, "RESPONSE", "a", "r", 1); db.failCall(id, "f", "HTTP 500", false, 2)
        assertTrue(db.beginCall(id, "f", 1, "RESPONSE", "a", "r", 3))
        db.failCall(id, "f", "timeout", true, 4); assertEquals(CallStatus.OUTCOME_UNKNOWN, db.callRow(id, "f")!!.status)
        assertFalse(db.beginCall(id, "f", 1, "RESPONSE", "a", "r", 5))
        db.resetCall(id, "f"); assertNull(db.callRow(id, "f")); assertTrue(db.beginCall(id, "f", 1, "RESPONSE", "a", "r", 6)); db.close()
    }

    @Test fun killedRunningMeetingIsMarkedInterruptedWithUnknownCalls() {
        val n = name(); var db = DrakDb(ctx, n); val id = db.createStructured(rec(), rows())
        db.updateMeeting(db.getMeeting(id)!!.copy(status = MeetingStatus.RUNNING))
        db.beginCall(id, "plan", 0, "PLAN", "a", "r", 1); db.completeCall(id, "plan", "p", 2); db.beginCall(id, "r1:b", 1, "RESPONSE", "b", "r", 3)
        db.close(); db = DrakDb(ctx, n)   // "process restart"
        assertEquals(1, db.markInterrupted())
        assertEquals(MeetingStatus.INTERRUPTED, db.getMeeting(id)!!.status); assertEquals("APP_STOPPED", db.getMeeting(id)!!.stopReason)
        assertEquals(CallStatus.COMPLETED, db.callRow(id, "plan")!!.status); assertEquals(CallStatus.OUTCOME_UNKNOWN, db.callRow(id, "r1:b")!!.status)
        assertEquals(0, db.markInterrupted()); db.close()
    }

    @Test fun deleteRemovesMeetingMembersCallsAndMessages() {
        val db = DrakDb(ctx, name()); val id = db.createStructured(rec(), rows())
        db.beginCall(id, "plan", 0, "PLAN", "a", "r", 1); db.saveMeetingMessage(id, Message(1, "a", "A", "x"))
        db.deleteMeeting(id)
        assertNull(db.getMeeting(id)); assertTrue(db.members(id).isEmpty()); assertTrue(db.calls(id).isEmpty()); assertEquals(0, db.countMeetingMessages(id)); db.close()
    }

    @Test fun messagesPaginate() {
        val db = DrakDb(ctx, name()); val id = db.createStructured(rec(), rows())
        (1..45).forEach { db.saveMeetingMessage(id, Message(it.toLong(), "a", "A", "m$it")) }
        assertEquals(45, db.countMeetingMessages(id)); assertEquals(20, db.loadMeetingMessages(id, 20, 0).size); assertEquals(5, db.loadMeetingMessages(id, 20, 40).size); db.close()
    }

    @Test fun migrationV5ToV6KeepsLegacyMeetingsAndMessages() {
        val n = name(); val f = ctx.getDatabasePath(n).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            (0 until 5).forEach { i -> Migrations.steps[i].forEach { d.execSQL(it) } }
            d.execSQL("INSERT INTO meetings(topic, started_at) VALUES('قديم', 1)")
            d.execSQL("INSERT INTO messages VALUES(1, 1, 'ChatGPT', 'نص قديم', NULL, 0, 2)")
            d.version = 5
        }
        val db = DrakDb(ctx, n)
        assertEquals(Migrations.LATEST, db.readableDatabase.version); assertTrue(db.exportLatest().contains("نص قديم"))
        assertEquals("legacy meetings are not listed as structured", 0, db.listStructured().size)
        assertTrue(db.createStructured(rec(), rows()) > 0); db.close()
    }
}

@RunWith(AndroidJUnit4::class)
class MeetingBackupTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun open() = DrakDb(ctx, "bk_${System.nanoTime()}.db".also { names += it })
    @After fun cleanup() = names.forEach { ctx.deleteDatabase(it) }

    @Test fun structuredMeetingSurvivesBackupAndRestoreWithRemappedIdsAndNoDuplicates() {
        val src = open()
        val id = src.createStructured(MeetingRecord(name = "n", goal = "g", context = "", createdAt = 1, managerId = "a", status = MeetingStatus.COMPLETED, summaryJson = "{\"r\":1}", roundsDone = 1),
            listOf(MeetingMemberRow(0, "a", "a", "m", "COORDINATOR", ord = 0), MeetingMemberRow(0, "b", "b", "m", "CRITIC", ord = 1)))
        src.beginCall(id, "plan", 0, "PLAN", "a", "m$id|plan|u1", 1); src.completeCall(id, "plan", "خطة", 2)
        src.beginCall(id, "r1:b", 1, "RESPONSE", "b", "m$id|r1:b", 3)
        src.saveMeetingMessage(id, com.drak.ai.model.Message(1, "a", "A", "رد"))
        src.insertUsage(com.drak.ai.usage.UsageRecord(0, "m$id|plan|u1", 1, 2, "a", "A", "OPENAI", "m", null, id.toString(), null, "OK", 5, 6, null, null, null, null, com.drak.ai.usage.CostBasis.UNAVAILABLE, "t", "PRICE_UNAVAILABLE"))
        src.setSetting("k", "v")
        val file = BackupManager(src).export()
        assertFalse(file.contains("api_key", true))

        val dst = open()
        dst.createStructured(MeetingRecord(name = "other", goal = "g", context = "", createdAt = 1, managerId = "a"), emptyList())   // pre-existing data is replaced
        BackupManager(dst).restore(file); BackupManager(dst).restore(file)   // restoring twice must not duplicate
        val list = dst.listStructured(); assertEquals(1, list.size)
        val m = list.single(); assertEquals("n", m.name); assertEquals("{\"r\":1}", m.summaryJson); assertEquals(MeetingStatus.COMPLETED, m.status)
        assertEquals(2, dst.members(m.id).size)
        assertEquals("خطة", dst.callRow(m.id, "plan")!!.output); assertTrue(dst.callRow(m.id, "plan")!!.requestId.startsWith("m${m.id}|"))
        assertEquals("a PENDING call becomes unknown after restore", CallStatus.OUTCOME_UNKNOWN, dst.callRow(m.id, "r1:b")!!.status)
        assertEquals(1, dst.countMeetingMessages(m.id))
        val u = dst.recentUsage(100, 0).filter { it.meetingId == m.id.toString() }; assertEquals(1, u.size); assertNull(u.single().costMicro)
        assertEquals("legacy meetings are not polluted by structured ones", 0, dst.exportSnapshot().meetings.size)
        src.close(); dst.close()
    }
}

@RunWith(AndroidJUnit4::class)
class WorkBackupTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun open() = DrakDb(ctx, "wb_${System.nanoTime()}.db".also { names += it })
    @After fun cleanup() = names.forEach { ctx.deleteDatabase(it) }

    @Test fun conversationsProjectsAndMemoryRoundTripWithRemappedIdsAndScopes() {
        val src = open()
        val p = src.projects.create("مشروع", "وصف", "هدف"); src.projects.addTask(p, "مهمة"); src.projects.checkpoint(p, "نقطة")
        val c1 = src.conversations.create("في المشروع", p); src.conversations.addMessage(c1, "user", "سؤال"); src.conversations.addMessage(c1, "assistant", "جواب")
        val c2 = src.conversations.create("عامة"); src.conversations.setArchived(c2, true); src.conversations.setSummary(c1, "ملخص")
        src.memory.add("fact", "عام"); src.memory.add("fact", "خاص بالمشروع", p, "user", "t"); src.memory.addBlock("ممنوع")
        val file = BackupManager(src).export()
        assertFalse(file.contains("api_key", true))

        val dst = open(); dst.projects.create("سيُستبدل"); dst.conversations.create("سيُستبدل")
        BackupManager(dst).restore(file); BackupManager(dst).restore(file)
        val projects = dst.projects.list(true); assertEquals(1, projects.size)
        val np = projects.single(); assertEquals("مشروع", np.name); assertEquals(listOf("مهمة"), dst.projects.tasks(np.id).map { it.title }); assertEquals(1, dst.projects.checkpoints(np.id).size)
        val convs = dst.conversations.list(false) + dst.conversations.list(true); assertEquals(2, convs.size)
        val inProject = convs.single { it.title == "في المشروع" }; assertEquals(np.id, inProject.projectId); assertEquals("ملخص", inProject.summary)
        assertEquals(listOf("سؤال", "جواب"), dst.conversations.last(inProject.id).map { it.content })
        assertTrue(convs.single { it.title == "عامة" }.archived)
        assertEquals(listOf("عام"), dst.memory.list(GLOBAL).map { it.content }); assertEquals(listOf("خاص بالمشروع"), dst.memory.list(np.id).map { it.content })
        assertEquals(listOf("ممنوع"), dst.memory.blocks().map { it.second })
        src.close(); dst.close()
    }

    @Test fun oldBackupWithOnlyChatBecomesAConversation() {
        val v2 = BackupCodec.encode(BackupSnapshot(emptyMap(), listOf(MemoryItem(0, "fact", "قديمة", 1)), emptyList(), emptyList(), emptyList(), listOf(ChatRow("user", "مرحبا", 5), ChatRow("assistant", "أهلا", 6))))
        val dst = open(); BackupManager(dst).restore(v2)
        val c = dst.conversations.list().single(); assertEquals(listOf("مرحبا", "أهلا"), dst.conversations.last(c.id).map { it.content })
        assertEquals(listOf("قديمة"), dst.memory.list().map { it.content }); dst.close()
    }
}
