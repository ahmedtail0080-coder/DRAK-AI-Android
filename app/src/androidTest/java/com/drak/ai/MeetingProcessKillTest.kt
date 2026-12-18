package com.drak.ai

import android.content.Intent
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A REAL process kill: a separate app process (":probe", debug-only service) creates a RUNNING meeting with an in-flight call and is
 * killed with SIGKILL while holding it. A fresh DB handle then runs recovery. It kills the probe process, not the UI process.
 */
@RunWith(AndroidJUnit4::class)
class MeetingProcessKillTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "kill_${System.nanoTime()}.db"
    @After fun cleanup() { ctx.deleteDatabase(name) }

    @Test fun killedProcessLeavesMeetingRecoverableWithoutLosingSavedReplies() {
        DrakDb(ctx, name).close()   // create schema first
        ctx.startService(Intent().setClassName(ctx.packageName, "com.drak.ai.debugprobe.MeetingKillProbeService").putExtra("db", name))
        val reader = DrakDb(ctx, name)
        var pid = 0; val end = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < end && pid == 0) { pid = reader.getSetting("probe.pid")?.toIntOrNull() ?: 0; if (pid == 0) Thread.sleep(200) }
        assertTrue("probe process did not start", pid != 0); assertNotEquals(Process.myPid(), pid)
        val id = reader.getSetting("probe.meeting")!!.toLong()
        assertEquals(MeetingStatus.RUNNING, reader.getMeeting(id)!!.status)
        Process.killProcess(pid)
        Thread.sleep(500)
        reader.close()

        val db = DrakDb(ctx, name)   // "app restart"
        assertEquals(1, db.markInterrupted())
        val m = db.getMeeting(id)!!
        assertEquals(MeetingStatus.INTERRUPTED, m.status); assertEquals("APP_STOPPED", m.stopReason)
        assertEquals("completed call survived the kill", CallStatus.COMPLETED, db.callRow(id, "plan")!!.status)
        assertEquals("خطة", db.callRow(id, "plan")!!.output)
        assertEquals("in-flight call must be unknown, never auto-resent", CallStatus.OUTCOME_UNKNOWN, db.callRow(id, "r1:b")!!.status)
        assertEquals(1, db.countMeetingMessages(id))
        db.close()
    }
}
