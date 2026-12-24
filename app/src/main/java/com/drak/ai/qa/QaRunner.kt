package com.drak.ai.qa

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.drak.ai.BuildConfig
import com.drak.ai.core.container
import com.drak.ai.data.BackupCodec
import com.drak.ai.data.Migrations
import com.drak.ai.orb.CoreState
import com.drak.ai.orb.moodFor
import com.drak.ai.security.KeystoreCrypto
import com.drak.ai.storage.*
import com.drak.ai.ui.Nav
import com.drak.ai.voice.SpeakerStatus

/**
 * DRAK Device QA Bridge (debug builds only). Runs real, non-destructive checks inside the app process and reports PASS / FAIL / BLOCKED / NOT_RUN.
 * It uses synthetic backup fixtures only; it never reads conversation/file content, audio, or images, never calls a provider, and never changes user data.
 * UI click tests are NOT run here (they need Android instrumentation); they are reported NOT_RUN with the reason.
 */
object QaRunner {
    private inline fun check(out: MutableList<QaCheck>, id: String, area: String, name: String, fix: String? = null, body: () -> Pair<QaStatus, String>) {
        val t0 = SystemClock.elapsedRealtime()
        val (s, d) = try { body() } catch (e: Throwable) { QaStatus.FAIL to "exception ${e.javaClass.simpleName}: ${e.message?.take(120)}" }
        out += QaCheck(id, area, name, s, d, SystemClock.elapsedRealtime() - t0, if (s == QaStatus.PASS) null else fix)
    }

    fun run(ctx: Context, onProgress: (Int) -> Unit = {}): QaReport {
        val c = ctx.applicationContext.container
        val out = mutableListOf<QaCheck>()
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val environment = QaEnvironmentClassifier.classify(Build.FINGERPRINT, Build.MODEL, Build.PRODUCT, Build.HARDWARE)
        val matchesTarget = Build.MODEL.contains("CPH1803", true) || Build.DEVICE.contains("CPH1803", true) ||
            (Build.MANUFACTURER.contains("OPPO", true) && Build.MODEL.contains("A3s", true))

        check(out, "env.api", "device", "Android version supported") {
            (if (Build.VERSION.SDK_INT >= 27) QaStatus.PASS else QaStatus.FAIL) to "API ${Build.VERSION.SDK_INT} (min 27)"
        }; onProgress(out.size)
        check(out, "db.open", "storage", "Database opens at latest migration", "clear app data or reinstall the debug build") {
            val v = c.db.readableDatabase.version
            (if (v == Migrations.LATEST) QaStatus.PASS else QaStatus.FAIL) to "version=$v latest=${Migrations.LATEST}"
        }; onProgress(out.size)
        check(out, "audit.chain", "security", "Audit chain healthy") {
            val h = c.db.auditHealth.value
            (if (!h.degraded) QaStatus.PASS else QaStatus.FAIL) to if (!h.degraded) "ok" else "degraded"
        }; onProgress(out.size)
        check(out, "nav.map", "ui", "Navigation: 5 sections, every page labelled once") {
            val all = Nav.allPages()
            val ok = Nav.sections.size == 5 && all.size == all.toSet().size && all.all { Nav.label(it) != "؟" }
            (if (ok) QaStatus.PASS else QaStatus.FAIL) to "sections=${Nav.sections.size} pages=${all.size}"
        }; onProgress(out.size)
        check(out, "dahrooga.moods", "dahrooga", "A mood exists for every core state") {
            CoreState.values().forEach { moodFor(it, c.director.hints.value) }
            QaStatus.PASS to "${CoreState.values().size} states"
        }; onProgress(out.size)
        check(out, "voice.tts", "voice", "Text-to-speech engine ready", "install a Google/Arabic TTS voice in system settings") {
            when (val s = c.speaker.status.value) {
                SpeakerStatus.Ready -> QaStatus.PASS to "ready"
                SpeakerStatus.Starting -> QaStatus.BLOCKED to "engine still starting; run again"
                is SpeakerStatus.Unavailable -> QaStatus.BLOCKED to s.reason.take(120)
            }
        }; onProgress(out.size)
        check(out, "voice.stt", "voice", "Speech recognition service present", "install/enable Google speech services") {
            val ok = SpeechRecognizer.isRecognitionAvailable(ctx)
            (if (ok) QaStatus.PASS else QaStatus.BLOCKED) to if (ok) "available" else "no recognition service"
        }; onProgress(out.size)
        for ((perm, label) in listOf(Manifest.permission.RECORD_AUDIO to "microphone", Manifest.permission.CAMERA to "camera")) {
            check(out, "perm.$label", "permissions", "Permission: $label", "grant it from the app when asked (never granted by this tool)") {
                val g = ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED
                (if (g) QaStatus.PASS else QaStatus.BLOCKED) to if (g) "granted" else "not granted (by design: only on user request)"
            }
        }; onProgress(out.size)
        check(out, "camera.hw", "camera", "Camera hardware present") {
            val any = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY); val front = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
            (if (any) QaStatus.PASS else QaStatus.BLOCKED) to "any=$any front=$front"
        }; onProgress(out.size)
        check(out, "crypto.roundtrip", "security", "Keystore AES-GCM encrypt/decrypt", "device Keystore problem: report this") {
            val ci = AesGcmCipher { KeystoreCrypto().secretKey() }; val data = ByteArray(2048) { it.toByte() }
            val ok = ci.decrypt(ci.encrypt(data))?.contentEquals(data) == true
            val tampered = ci.encrypt(data).also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            (if (ok && ci.decrypt(tampered) == null) QaStatus.PASS else QaStatus.FAIL) to "roundtrip=$ok tamperRejected=${ci.decrypt(tampered) == null}"
        }; onProgress(out.size)
        check(out, "backup.codec", "backup", "Synthetic backup codec round-trip (no user data)") {
            val fixture = com.drak.ai.data.BackupSnapshot(
                settings = mapOf("qa.fixture" to "true"),
                memories = emptyList(),
                notes = emptyList(),
                tasks = emptyList(),
                meetings = emptyList(),
                chat = emptyList(),
            )
            val encoded = BackupCodec.encode(fixture)
            val decoded = BackupCodec.decode(encoded)
            (if (decoded.settings["qa.fixture"] == "true" && decoded.chat.isEmpty() && decoded.memories.isEmpty())
                QaStatus.PASS else QaStatus.FAIL) to "syntheticBytes=${encoded.length}; userDataAccess=none"
        }; onProgress(out.size)
        check(out, "snap.dryrun", "storage", "Encrypted snapshot save + verify + restore dry-run (cache dir)") {
            val dir = java.io.File(ctx.cacheDir, "qa-snap").apply { deleteRecursively() }
            try {
                val store = ResilientStore(DirBlobStore(java.io.File(dir, "p")), DirBlobStore(java.io.File(dir, "f")), 0)
                var imported = 0
                val fixture = com.drak.ai.data.BackupSnapshot(
                    settings = mapOf("qa.fixture" to "snapshot"),
                    memories = emptyList(), notes = emptyList(), tasks = emptyList(), meetings = emptyList(), chat = emptyList(),
                )
                val ms = MemorySnapshots(store, AesGcmCipher { KeystoreCrypto().secretKey() }, { BackupCodec.encode(fixture) }, {
                    val decoded = BackupCodec.decode(it)
                    check(decoded.settings["qa.fixture"] == "snapshot" && decoded.chat.isEmpty())
                    imported++
                }, 2)
                val s = ms.save(); val r = ms.restoreLatest()
                (if (s == SaveResult.SAVED_PRIMARY && r is RestoreResult.Restored && imported == 1) QaStatus.PASS else QaStatus.FAIL) to "save=$s restore=${r::class.simpleName}"
            } finally { dir.deleteRecursively() }
        }; onProgress(out.size)
        check(out, "sd.card", "storage", "SD folder chosen and writable", "choose the SD folder in Memory → SD card") {
            val sd = c.sdMemory; sd.refresh(); val u = sd.ui.value
            when {
                !u.configured -> QaStatus.BLOCKED to "no SD folder chosen yet"
                !u.cardAvailable -> QaStatus.FAIL to "folder configured but card/folder not available"
                else -> QaStatus.PASS to "free=${u.freeMb} MB snapshots=${u.snapshots} pending=${u.pending}"
            }
        }; onProgress(out.size)
        check(out, "providers.keys", "meeting", "External model providers configured") {
            val l = c.providers.list().filter { it.config.enabled }; val k = l.count { it.hasKey }
            (if (k > 0) QaStatus.PASS else QaStatus.BLOCKED) to "enabled=${l.size} withKey=$k (no live call is made by QA)"
        }; onProgress(out.size)
        check(out, "brain.status", "drak-llm", "DRAK LLM private server configured and last test OK", "Models tab → DRAK LLM: enter the server address and run the connection test") {
            val b = c.providers.brain()
            when {
                b == null -> QaStatus.BLOCKED to "no private server configured; no trained DRAK weights exist"
                b.lastStatus == "OK" -> QaStatus.PASS to "last connection test OK (not re-run by QA)"
                b.lastStatus == "FAILED" -> QaStatus.FAIL to "last connection test failed"
                else -> QaStatus.BLOCKED to "configured but never tested"
            }
        }; onProgress(out.size)
        check(out, "crash.log", "stability", "No recorded crashes") {
            val has = (ctx.applicationContext as com.drak.ai.core.DrakApp).crash.hasCrash()
            (if (!has) QaStatus.PASS else QaStatus.FAIL) to if (!has) "none" else "crash log present (see Diagnostics; contents not copied here)"
        }; onProgress(out.size)
        listOf("ui.clicks" to "All buttons/controls (218 inventory)", "voice.mouth" to "Mouth motion sync with real speech", "voice.live" to "Continuous voice conversation", "face.gaze" to "Face tracking").forEach { (id, n) ->
            out += QaCheck(id, "manual/instrumented", n, QaStatus.NOT_RUN, "needs UI automation or a person; see docs/BUTTON_AUDIT.md and docs/DEVICE_TEST_PLAN_OPPO_A3S.md")
        }
        check(out, "device.target", "device", "OPPO A3s target identity", "verify that this report came from the owner's CPH1803 device") {
            when {
                environment == QaEnvironment.REAL_DEVICE && matchesTarget -> QaStatus.PASS to "real device target identity matched (${Build.MODEL})"
                environment == QaEnvironment.EMULATOR -> QaStatus.BLOCKED to "emulator report; never counts as OPPO A3s evidence"
                !matchesTarget -> QaStatus.BLOCKED to "device identity does not match OPPO A3s/CPH1803 (${Build.MODEL})"
                else -> QaStatus.BLOCKED to "device environment could not be classified"
            }
        }; onProgress(out.size)
        val rt = Runtime.getRuntime()
        val perf = mapOf(
            "javaHeapUsedMb" to ((rt.totalMemory() - rt.freeMemory()) / 1048576).toString(), "javaHeapMaxMb" to (rt.maxMemory() / 1048576).toString(),
            "nativeHeapMb" to (Debug.getNativeHeapAllocatedSize() / 1048576).toString(), "systemAvailMb" to (mi.availMem / 1048576).toString(), "systemLowMemory" to mi.lowMemory.toString(),
        )
        return QaReport(
            QaDevice(
                model = Build.MODEL,
                sdk = Build.VERSION.SDK_INT,
                release = Build.VERSION.RELEASE,
                ramMb = mi.totalMem / 1048576,
                lowRam = am.isLowRamDevice,
                environment = environment,
                manufacturer = Build.MANUFACTURER,
                brand = Build.BRAND,
                product = Build.PRODUCT,
                matchesTarget = matchesTarget,
            ),
            BuildConfig.VERSION_NAME, BuildConfig.GIT_SHA, System.currentTimeMillis(), out, perf,
        )
    }
}
