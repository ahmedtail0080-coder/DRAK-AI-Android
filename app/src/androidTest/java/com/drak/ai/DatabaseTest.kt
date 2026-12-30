package com.drak.ai

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.*
import com.drak.ai.model.Message
import com.drak.ai.meeting.RoomEvent
import com.drak.ai.meeting.RoomEventKind
import com.drak.ai.meeting.ROOM_LOG_LIMIT
import com.drak.ai.usage.*
import com.drak.ai.learning.Lesson
import com.drak.ai.learning.LessonRights
import com.drak.ai.learning.LessonStage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun fresh(n: String) = DrakDb(ctx, n).also { names += n }
    @After fun cleanup() = names.forEach { ctx.deleteDatabase(it) }

    @Test fun migratesV1ToLatestKeepingData() {
        val name = "mig_${System.nanoTime()}.db"; names += name
        val f = ctx.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            Migrations.steps[0].forEach { db.execSQL(it) }
            db.execSQL("INSERT INTO meetings(topic, started_at) VALUES('قديم', 1)")
            db.execSQL("INSERT INTO messages VALUES(1, 1, 'ChatGPT', 'نص قديم', NULL, 0, 2)")
            db.version = 1
        }
        val db = DrakDb(ctx, name)
        assertEquals(Migrations.LATEST, db.readableDatabase.version)
        assertTrue(db.exportLatest().contains("نص قديم"))   // old data survived
        assertEquals("نص قديم", db.loadRoomEvents(1).single().text) // legacy messages are backfilled as transcript events
        assertEquals("قديم", db.listRoomMeetings().single().topic)
        assertTrue(db.addNote("t", "b") > 0)                 // new tables exist
        assertTrue(db.addTask("x", null) > 0)
        assertTrue(db.addMemory("fact", "m") > 0)
        db.setSetting("k", "v"); assertEquals("v", db.getSetting("k"))
        db.close()
    }

    @Test fun logsAreRedactedAndPurged() {
        val db = fresh("log_${System.nanoTime()}.db")
        db.log("ERROR", "t", "failed with key sk-proj-abcdefghijklmnopqrstu")
        db.logTool("x", """{"k":"sk-ant-abcdefghijklmnop"}""", "FAILED", "no")
        assertFalse(db.recentEvents(5).first().message.contains("abcdefghijklmnop"))
        assertFalse(db.recentTools(5).first().args.contains("abcdefghijklmnop"))
        db.writableDatabase.execSQL("UPDATE event_log SET ts = 1")
        db.purgeLogs(1)
        assertTrue(db.recentEvents(5).isEmpty())
        db.close()
    }

    @Test fun memoryCrudAndDedup() {
        val db = fresh("mem_${System.nanoTime()}.db")
        val a = db.addMemory("fact", "يحب الشاي"); val b = db.addMemory("fact", "يحب الشاي")
        assertEquals(a, b)
        db.updateMemory(a, "يحب القهوة"); assertEquals("يحب القهوة", db.getMemory(a)!!.content)
        assertEquals(1, db.searchMemories("قهوة").size)
        db.deleteMemory(a); assertNull(db.getMemory(a))
        db.close()
    }

    @Test fun backupRestoreIntoFreshDatabase() {
        val src = fresh("src_${System.nanoTime()}.db")
        src.addNote("ملاحظة", "محتوى"); src.addTask("مهمة", 5L); src.addMemory("preference", "ذاكرة")
        src.setSetting("perf.mode", "lite"); src.addChat("user", "مرحبا")
        src.lessons.save(Lesson("approved-lesson", "الخصوصية", "لا تحفظ كلمات المرور أو مفاتيح API", LessonRights.USER,
            "user-approved", false, LessonStage.APPROVED, null, listOf("pass:owner-check")), now = 77L)
        val id = src.createMeeting("اجتماع")
        src.saveMessage(id, Message(1, "chatgpt", "ChatGPT", "كلام", heardText = "سمعت"))
        val file = BackupManager(src).export()
        assertFalse(file.contains("sk-"))

        val dst = fresh("dst_${System.nanoTime()}.db")
        dst.addNote("سيُمسح", "x")
        BackupManager(dst).restore(file)
        assertEquals(listOf("ملاحظة"), dst.searchNotes("").map { it.title })
        assertEquals("lite", dst.getSetting("perf.mode"))
        assertEquals(1, dst.listMemories().size)
        assertEquals(5L, dst.listTasks(true).single().dueAt)
        assertTrue(dst.exportLatest().contains("سمعت"))
        assertEquals("مرحبا", dst.recentChat(5).single().content)
        val restoredLesson = dst.lessons.list().single()
        assertEquals("approved-lesson", restoredLesson.id)
        assertEquals(LessonStage.APPROVED, restoredLesson.stage)
        assertEquals(listOf("pass:owner-check"), restoredLesson.checks)
        assertEquals(77L, dst.lessons.backupRows().single().createdAt)
        src.close(); dst.close()
    }

    @Test fun restoringLegacyBackupPreservesLessonsThatWereNotInItsFormat() {
        val db = fresh("legacy_backup.db")
        val kept = Lesson("keep-lesson", "الذاكرة", "حقيقة راجعها المستخدم ولا يجب فقدها", LessonRights.USER,
            "already on device", false, LessonStage.APPROVED, null, listOf("pass:review"))
        db.lessons.save(kept, now = 123L)
        val root = JSONObject(BackupManager(db).export())
        val payload = JSONObject(root.getString("payload")).apply { remove("lessons") }.toString()
        root.put("version", 3).put("payload", payload).put("sha256", BackupCodec.sha256(payload))
        db.lessons.save(kept.copy(id = "newer-device-lesson"), now = 456L)
        BackupManager(db).restore(root.toString())
        assertEquals(setOf("keep-lesson", "newer-device-lesson"), db.lessons.list().map { it.id }.toSet())
        db.close()
    }

    @Test fun roomEventsPersistAcrossReopenAndStayBoundedPerMeeting() {
        val name = "room_history_${System.nanoTime()}.db"
        val db = fresh(name)
        val meetingId = db.createMeeting("اجتماع محفوظ")
        repeat(ROOM_LOG_LIMIT + 7) { index ->
            val seq = index + 1L
            db.saveEvent(
                meetingId,
                RoomEvent(seq, 10_000L + seq, RoomEventKind.REPLY, "chatgpt", "رد رقم $seq", seq),
            )
        }
        val events = db.loadRoomEvents(meetingId)
        assertEquals(ROOM_LOG_LIMIT, events.size)
        assertEquals(8L, events.first().seq)
        assertEquals((ROOM_LOG_LIMIT + 7).toLong(), events.last().seq)
        assertEquals(ROOM_LOG_LIMIT, db.listRoomMeetings().single().eventCount)
        db.close()

        val reopened = DrakDb(ctx, name)
        assertEquals("اجتماع محفوظ", reopened.listRoomMeetings().single().topic)
        assertEquals(ROOM_LOG_LIMIT, reopened.loadRoomEvents(meetingId).size)
        assertEquals(8L, reopened.loadRoomEvents(meetingId).first().seq)
        reopened.close()
    }

    @Test fun audioSecondPricingAndEstimatedUsagePersistInSqlite() {
        val db = fresh("audio_price_${System.nanoTime()}.db")
        val price = PriceEntry(
            providerKind = "OPENAI",
            model = "gpt-transcribe",
            currency = "USD",
            inputMicroPerMTok = 0L,
            outputMicroPerMTok = 0L,
            cachedMicroPerMTok = null,
            effectiveFrom = 1L,
            source = "owner-configured-test",
            verifiedAt = 1L,
            unit = "AUDIO_SECOND",
            mediaMicroPerUnit = 75L,
        )
        db.upsertPrice(price)
        assertEquals(75L, db.prices().single().mediaMicroPerUnit)

        db.insertUsage(
            UsageRecord(
                requestId = "audio-db-test",
                startedAt = 1_000L,
                endedAt = 1_001L,
                providerId = "openai",
                providerName = "OpenAI",
                providerKind = "OPENAI",
                model = "gpt-transcribe",
                conversationId = null,
                meetingId = null,
                taskId = null,
                status = "OK",
                inputTokens = null,
                outputTokens = null,
                cachedTokens = null,
                mediaUnits = 60L,
                currency = "USD",
                costMicro = 4_500L,
                costBasis = CostBasis.ESTIMATED,
                usageSource = "openai.audio.transcriptions.duration_estimate",
                unavailableReason = null,
                mediaUnit = "AUDIO_SECOND",
            ),
        )
        val stored = db.recentUsage(10, 0L).single()
        assertEquals("AUDIO_SECOND", stored.mediaUnit)
        assertEquals(60L, stored.mediaUnits)
        assertEquals(4_500L, db.sumCost("USD", 0L, 2_000L, null, null, null))
        db.close()
    }

    @Test fun corruptBackupDoesNotTouchData() {
        val db = fresh("bad_${System.nanoTime()}.db")
        db.addNote("باقٍ", "x")
        val good = BackupManager(db).export()
        val bad = good.replace("باقٍ", "مخترق")
        assertTrue(runCatching { BackupManager(db).restore(bad) }.exceptionOrNull() is BackupException)
        assertEquals("باقٍ", db.searchNotes("").single().title)
        db.close()
    }
}
