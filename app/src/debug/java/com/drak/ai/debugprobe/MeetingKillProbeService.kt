package com.drak.ai.debugprobe

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.drak.ai.data.*

/**
 * Debug-only. Runs in its own process (":probe"), writes a RUNNING meeting with one completed and one in-flight (PENDING)
 * provider call into the real app database, records its pid, then idles so the test can kill the process.
 * No provider is contacted.
 */
class MeetingKillProbeService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val name = intent?.getStringExtra("db") ?: return START_NOT_STICKY
        Thread {
            val db = DrakDb(applicationContext, name)
            val id = db.createStructured(
                MeetingRecord(name = "probe", goal = "g", context = "", createdAt = 1, managerId = "a"),
                listOf(MeetingMemberRow(0, "a", "a", "m", "COORDINATOR", ord = 0), MeetingMemberRow(0, "b", "b", "m", "CRITIC", ord = 1)),
            )
            db.updateMeeting(db.getMeeting(id)!!.copy(status = MeetingStatus.RUNNING))
            db.beginCall(id, "plan", 0, "PLAN", "a", "m$id|plan", 1); db.completeCall(id, "plan", "خطة", 2)
            db.saveMeetingMessage(id, com.drak.ai.model.Message(1, "a", "A", "رد محفوظ"))
            db.beginCall(id, "r1:b", 1, "RESPONSE", "b", "m$id|r1:b", 3)    // in flight when the process dies
            db.setSetting("probe.meeting", id.toString()); db.setSetting("probe.pid", android.os.Process.myPid().toString())
            // stay alive (not closing the DB cleanly) until killed
            Thread.sleep(60_000)
        }.start()
        return START_NOT_STICKY
    }
}
