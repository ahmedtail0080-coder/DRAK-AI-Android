package com.drak.ai

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite: conversations, projects, memory v2, v6→v7 migration. */
@RunWith(AndroidJUnit4::class)
class WorkReposTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun open() = DrakDb(ctx, "wr_${System.nanoTime()}.db".also { names += it })
    @After fun cleanup() = names.forEach { ctx.deleteDatabase(it) }

    @Test fun conversationsAreIsolatedSearchableAndPaged() {
        val db = open(); val r = db.conversations
        val a = r.create("أ"); val b = r.create("ب")
        r.addMessage(a, "user", "كلمة مميزة زبدة"); r.addMessage(b, "user", "رسالة أخرى")
        assertEquals(1, r.count(a)); assertEquals(listOf(a), r.list(query = "زبدة").map { it.id })
        assertEquals(listOf(b), r.list(query = "أخرى").map { it.id })
        assertTrue("search treats % literally", r.list(query = "%").isEmpty())
        (1..45).forEach { r.addMessage(a, "assistant", "m$it") }
        assertEquals(30, r.last(a, 30).size); assertEquals("m45", r.last(a, 30).last().content)
        val before = r.last(a, 30).first().id; assertEquals(16, r.last(a, 30, before).size)
        r.rename(a, "جديد"); assertEquals("جديد", r.get(a)!!.title)
        r.setArchived(a, true); assertTrue(r.list(archived = false).none { it.id == a }); assertTrue(r.list(archived = true).any { it.id == a })
        r.delete(a); assertNull(r.get(a)); assertEquals(0, r.count(a)); assertEquals(1, r.count(b)); db.close()
    }

    @Test fun firstUserMessageNamesADefaultTitledConversationOnly() {
        val db = open(); val r = db.conversations
        val a = r.create(); r.renameIfDefault(a, "  ما هو   الطقس اليوم؟  "); assertEquals("ما هو الطقس اليوم؟", r.get(a)!!.title)
        r.renameIfDefault(a, "غير ذلك"); assertEquals("ما هو الطقس اليوم؟", r.get(a)!!.title); db.close()
    }

    @Test fun projectLifecycleTasksHistoryAndCheckpointRestore() {
        val db = open(); val p = db.projects
        val id = p.create("مشروع", "وصف", "هدف")
        val t1 = p.addTask(id, "مهمة 1"); p.addTask(id, "مهمة 2"); p.setTaskStatus(t1, "DONE")
        val cp = p.checkpoint(id, "قبل التغيير")
        p.update(id, name = "اسم آخر", goals = "هدف جديد"); p.deleteTask(t1); p.addTask(id, "مهمة 3")
        assertEquals(listOf("مهمة 2", "مهمة 3"), p.tasks(id).map { it.title })
        assertTrue(p.restore(cp))
        assertEquals("مشروع", p.get(id)!!.name); assertEquals("هدف", p.get(id)!!.goals)
        assertEquals(listOf("مهمة 1", "مهمة 2"), p.tasks(id).map { it.title }); assertEquals("DONE", p.tasks(id).first().status)
        assertTrue("restore saved the pre-restore state first", p.checkpoints(id).any { it.label.contains("قبل الاستعادة") })
        val kinds = p.events(id, 100).map { it.kind }; assertTrue("CREATED" in kinds && "RESTORED" in kinds && "CHECKPOINT" in kinds)
        assertFalse(p.restore(9999)); db.close()
    }

    @Test fun deletingProjectRemovesItsDataAndDetachesConversationsOnly() {
        val db = open(); val id = db.projects.create("م"); val other = db.projects.create("آخر")
        val c = db.conversations.create("ح", id); db.memory.add("fact", "ذاكرة م", id); db.memory.add("fact", "ذاكرة آخر", other); db.memory.add("fact", "عام")
        db.projects.delete(id)
        assertNull(db.projects.get(id)); assertNull(db.conversations.get(c)!!.projectId)
        assertTrue(db.memory.list(id).isEmpty()); assertEquals(1, db.memory.list(other).size); assertEquals(1, db.memory.list(GLOBAL).size); db.close()
    }

    @Test fun memoryContextIsIsolatedBetweenProjects() {
        val db = open(); val a = db.projects.create("A"); val b = db.projects.create("B"); val m = db.memory
        m.add("fact", "عام للجميع"); m.add("fact", "سر مشروع A", a); m.add("fact", "سر مشروع B", b)
        assertEquals(setOf("عام للجميع", "سر مشروع A"), m.forContext(a).map { it.content }.toSet())
        assertEquals(setOf("عام للجميع", "سر مشروع B"), m.forContext(b).map { it.content }.toSet())
        assertEquals(listOf("عام للجميع"), m.forContext(null).map { it.content }); db.close()
    }

    @Test fun memoryRulesDisabledBlockedSecretExpiryAndConflicts() {
        val db = open(); val m = db.memory
        assertTrue(m.add("fact", "يحب القهوة") > 0)
        assertEquals(MemoryRepo.SECRET, m.add("fact", "password: abc123"))
        m.addBlock("الراتب"); assertEquals(MemoryRepo.BLOCKED, m.add("fact", "راتبي كذا وكذا يخص الراتب"))
        assertEquals("agent tool path obeys the same rules", MemoryRepo.SECRET, db.addMemory("fact", "my api key: sk-abcdefghijklmnopqrstuvwxyz1234"))
        m.enabled = false; assertEquals(MemoryRepo.DISABLED, m.add("fact", "شيء")); assertTrue("disabled memory is not shown to the model", m.forContext(null).isEmpty())
        m.enabled = true
        val old = m.add("fact", "مؤقت", null, "user", null, expiresAt = 1_000, now = 500)
        assertTrue(m.forContext(null, now = 2_000).none { it.id == old }); assertEquals(1, m.purgeExpired(now = 2_000)); assertNull(m.get(old))
        m.add("fact", "يسكن في القاهرة", null, "user", "city"); m.add("fact", "يسكن في الإسكندرية", null, "chat", "city"); m.add("fact", "يحب الشاي", null, "user", "drink")
        val c = m.conflicts(); assertEquals(1, c.size); assertEquals(2, c.single().size); assertTrue(c.single().all { it.topic == "city" })
        assertTrue("both sides kept, nothing auto-resolved", m.list(GLOBAL).count { it.topic == "city" } == 2)
        assertFalse("editing into a secret is refused", m.update(m.add("fact", "عادي"), "token = ghp_abcdefghijklmnopqrstuvwxyz0123"))
        assertTrue(m.exportJson().contains("القاهرة")); assertFalse(m.exportJson().contains("password")); db.close()
    }

    @Test fun legacyChatBecomesFirstConversationOnMigrationAndNothingIsLost() {
        val n = "mg_${System.nanoTime()}.db".also { names += it }; val f = ctx.getDatabasePath(n).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            (0 until 6).forEach { i -> Migrations.steps[i].forEach { d.execSQL(it) } }
            d.execSQL("INSERT INTO chat_messages(role,content,ts) VALUES('user','سؤال قديم',10),('assistant','جواب قديم',20)")
            d.execSQL("INSERT INTO memories(kind,content,created_at) VALUES('fact','ذاكرة قديمة',5)")
            d.version = 6
        }
        val db = DrakDb(ctx, n)
        assertEquals(Migrations.LATEST, db.readableDatabase.version)
        val c = db.conversations.list().single(); assertEquals("المحادثة السابقة", c.title)
        assertEquals(listOf("سؤال قديم", "جواب قديم"), db.conversations.last(c.id).map { it.content })
        assertEquals(listOf("ذاكرة قديمة"), db.memory.list().map { it.content }); assertNull(db.memory.list().single().projectId)
        assertEquals("legacy table untouched", 2, db.recentChat(10).size); db.close()
    }

    @Test fun migrationOfEmptyChatCreatesNoConversation() {
        val n = "mg2_${System.nanoTime()}.db".also { names += it }; val f = ctx.getDatabasePath(n).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d -> (0 until 6).forEach { i -> Migrations.steps[i].forEach { d.execSQL(it) } }; d.version = 6 }
        val db = DrakDb(ctx, n); assertTrue(db.conversations.list().isEmpty()); db.close()
    }
}

@RunWith(AndroidJUnit4::class)
class PlanRepoTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun open() = DrakDb(ctx, "pl_${System.nanoTime()}.db".also { names += it })
    @After fun cleanup() = names.forEach { ctx.deleteDatabase(it) }

    @Test fun plansPersistAcrossReopenAndKillMarksStepsUnknown() {
        val n = "pl_${System.nanoTime()}.db".also { names += it }; var db = DrakDb(ctx, n)
        val id = db.plans.createPlan("هدف", "ملخص", null, com.drak.ai.ai.PlanStatus.RUNNING, false,
            listOf(com.drak.ai.ai.NewStep("أ", "", "get_time", com.drak.ai.tools.Risk.LOW, false), com.drak.ai.ai.NewStep("ب", "", null, com.drak.ai.tools.Risk.LOW, false)), 1)
        val s0 = db.plans.steps(id)[0]; db.plans.setStep(s0.id, com.drak.ai.ai.PlanStatus.RUNNING, started = 2)
        db.close(); db = DrakDb(ctx, n)
        assertEquals(1, db.plans.markInterrupted(3))
        assertEquals(com.drak.ai.ai.PlanStatus.INTERRUPTED, db.plans.plan(id)!!.status); assertEquals(com.drak.ai.ai.PlanStatus.OUTCOME_UNKNOWN, db.plans.step(s0.id)!!.status)
        assertEquals(com.drak.ai.ai.PlanStatus.PROPOSED, db.plans.steps(id)[1].status); assertEquals(0, db.plans.markInterrupted(4))
        db.plans.delete(id); assertNull(db.plans.plan(id)); assertTrue(db.plans.steps(id).isEmpty()); db.close()
    }
}
