package com.drak.ai.core

import android.app.Application
import android.content.Context
import android.net.Uri
import com.drak.ai.data.DrakDb
import com.drak.ai.usage.UnknownCostPolicy
import com.drak.ai.usage.UsageAccountant
import com.drak.ai.security.AuditAnchor
import com.drak.ai.security.KeystoreMacKey
import com.drak.ai.security.PrefsAnchorStorage
import com.drak.ai.data.KeyStore
import com.drak.ai.ai.ProviderManager
import com.drak.ai.orb.CoreController
import com.drak.ai.voice.ReplySpeaker
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.drak.ai.security.PermissionCenter
import com.drak.ai.tools.AndroidAppCatalog
import com.drak.ai.tools.ToolContext
import com.drak.ai.tools.ToolRegistry
import com.drak.ai.tools.defaultTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Process-wide wiring. Everything is lazy so the launcher starts without touching the DB or Keystore. */
class AppContainer(val app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val db by lazy { DrakDb(app, anchor = AuditAnchor(KeystoreMacKey("drak_audit_anchor_hmac"), PrefsAnchorStorage(app))) }
    val keys by lazy { KeyStore(app) }
    val sdMemory by lazy { com.drak.ai.storage.SdMemoryService(app, db) }
    /** Verified local Egyptian ONNX model cache; reuses the user-selected SAF SD tree when available. */
    val egyptianModelStore by lazy {
        com.drak.ai.voice.egyptian.EgyptianModelStore(app, selectedTree = {
            runCatching { db.getSetting("sd.tree")?.takeIf { it.isNotBlank() }?.let(Uri::parse) }.getOrNull()
        })
    }
    val core by lazy { CoreController(appScope) }
    val apps by lazy { AndroidAppCatalog(app) }
    val accountant by lazy {
        UsageAccountant(db, db, db, unknownPolicy = {
            runCatching { UnknownCostPolicy.valueOf(db.getSetting("budget.unknown_policy") ?: "BLOCK") }.getOrDefault(UnknownCostPolicy.BLOCK)
        })
    }
    val providers by lazy { ProviderManager(keys, db, db, accountant = accountant, audit = db).also { it.ensureSeeded() } }
    val meetingRunner by lazy {
        com.drak.ai.meeting.MeetingRunner(
            scope = appScope, repo = db, providerFor = { providers.live(it) }, providerViews = { meetingProviderViews() },
            audit = db, auditHealthy = { !db.auditHealth.value.degraded }, budgets = db, accountant = accountant,
            onOutcome = { id, rec, o ->
                val s = o.summary
                if (s != null && o.stopReason in setOf(com.drak.ai.meeting.StopReason.FINISHED, com.drak.ai.meeting.StopReason.MAX_ROUNDS, com.drak.ai.meeting.StopReason.REPETITION)) {
                    val candidates = if (com.drak.ai.meeting.LearningMeetingContext.isLearning(rec.context)) {
                        val studentId = db.members(id).firstOrNull { it.role == com.drak.ai.meeting.MeetingRole.STUDENT.name }?.providerId.orEmpty()
                        com.drak.ai.learning.LessonExtractor.fromLearningMeeting(
                            id, rec.goal, rec.managerId, studentId, s.opinions, s.agreements, s.recommendation, s.structured,
                        )
                    } else {
                        com.drak.ai.learning.LessonExtractor.fromMeeting(id, rec.goal, s.agreements, s.recommendation, s.structured)
                    }
                    val n = db.lessons.propose(candidates)
                    if (n > 0) db.log("INFO", "learning", "meeting $id: $n candidate lessons (need review)")
                }
            },
        )
    }

    /** Honest labels: "connected" only when a test or call actually succeeded; a saved key alone is "untested". */
    fun meetingProviderViews(): Map<String, com.drak.ai.meeting.ProviderView> = providers.list().associate { p ->
        val label = when {
            !p.config.enabled -> "غير متاح (معطّل)"
            !p.hasKey -> "يحتاج مفتاحًا"
            p.config.lastOkAt != null && p.config.lastStatus == "OK" -> "متصل"
            p.config.lastError != null -> "غير متاح (آخر اختبار فشل)"
            else -> "غير مختبر"
        }
        p.config.id to com.drak.ai.meeting.ProviderView(p.config.id, p.config.displayName, p.config.model, p.config.enabled && p.hasKey, label)
    }

    /** One screen-sharing session at a time; every stage is written to the audit chain (never image data). */
    val screenShare by lazy {
        com.drak.ai.screen.ScreenShareController(audit = { stage, detail -> db.audit("screen", "-", "screen_share", "", stage, detail) })
    }

    /** One camera session at a time; every stage is audited (never image data). */
    val vision by lazy {
        com.drak.ai.camera.VisionController(audit = { stage, detail -> db.audit("camera", "-", "camera_vision", "", stage, detail) })
    }

    /** Temporary expression hints for Dahrooga (welcome, laugh, confusion, curiosity). Idle = no work. */
    val director by lazy { com.drak.ai.orb.DahroogaDirector(appScope) }
    /** The persona kill switch (Settings › دحروجة, or the spoken/typed stop command). Off = the plain DRAK Core face and no persona prompt. */
    val persona by lazy { kotlinx.coroutines.flow.MutableStateFlow(runCatching { db.getSetting("persona.dahrooga") }.getOrNull() != "0") }
    val faceGaze by lazy { com.drak.ai.camera.FaceGaze(app, gazeTracker) }
    val gazeTracker by lazy { com.drak.ai.camera.GazeTracker() }
    /** Opt-in face-position tracking (front camera, local only). Off by default; needs the user's switch AND Android's camera permission. */
    val gazeEnabled by lazy { kotlinx.coroutines.flow.MutableStateFlow(runCatching { db.getSetting("persona.gaze") }.getOrNull() == "1") }
    fun setGaze(on: Boolean) { db.setSetting("persona.gaze", if (on) "1" else "0"); gazeEnabled.value = on; if (!on) gazeTracker.reset() }
    fun setPersona(on: Boolean) { db.setSetting("persona.dahrooga", if (on) "1" else "0"); persona.value = on; if (!on) director.clear() }

    val speaker by lazy { ReplySpeaker(app, core, { keys.openAiKey }, { db.getSetting("voice.cloud") == "1" }) }
    val permissions by lazy { PermissionCenter(app) }
    val toolContext by lazy { ToolContext(app, db, db, db, apps, db) }
    val mcp by lazy { com.drak.ai.mcp.McpManager(db, registry, db, com.drak.ai.mcp.OkHttpMcpTransport(), { keys.mcpToken(it) }, { id, v -> keys.setMcpToken(id, v) }) }
    val registry by lazy {
        ToolRegistry(
            tools = defaultTools(), settings = db, toolLog = db, events = db, audit = db,
            hasPermission = { permissions.isGranted(it) },
        )
    }

    fun isOnline(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
    /** Reads reachability once and tells the orb; called when a screen becomes visible (no background receiver). */
    fun refreshOnline(): Boolean = isOnline().also { core.setOnline(it) }

    /** Low-RAM devices (e.g. 2GB) default to Lite mode: no infinite animations. */
    fun liteMode(): Boolean {
        val saved = runCatching { db.getSetting("perf.mode") }.getOrNull()
        if (saved != null) return saved == "lite"
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        return am.isLowRamDevice || am.memoryClass <= 128
    }
    fun setLiteMode(lite: Boolean) = db.setSetting("perf.mode", if (lite) "lite" else "standard")
}

class DrakApp : Application() {
    lateinit var container: AppContainer
        private set

    val crash by lazy { com.drak.ai.diagnostics.CrashReporter(java.io.File(filesDir, "crash.log")) }

    override fun onCreate() {
        super.onCreate()
        crash.install()
        container = AppContainer(this)
    }
}

val Context.container: AppContainer get() = (applicationContext as DrakApp).container
