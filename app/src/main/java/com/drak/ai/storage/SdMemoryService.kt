package com.drak.ai.storage

import android.content.Context
import android.net.Uri
import com.drak.ai.data.BackupManager
import com.drak.ai.data.DrakDb
import com.drak.ai.security.KeystoreCrypto
import kotlinx.coroutines.flow.MutableStateFlow

/** What the user sees about the SD memory. */
data class SdUi(val configured: Boolean, val cardAvailable: Boolean, val freeMb: Long, val snapshots: Int, val pending: Int, val lastMessage: String?)

/**
 * Wires the SD folder the user chose (SAF, persisted permission) to encrypted memory snapshots.
 * Without a chosen folder, snapshots stay in app-private storage and the UI says so. Never throws to the UI.
 */
class SdMemoryService(private val ctx: Context, private val db: DrakDb) {
    private val key = "sd.tree"
    val ui = MutableStateFlow(SdUi(false, false, 0, 0, 0, null))
    private val fallbackDir get() = java.io.File(ctx.filesDir, "memory-snapshots")

    private object Absent : BlobStore {
        override fun isAvailable() = false
        override fun freeBytes() = 0L
        override fun writeAtomic(name: String, data: ByteArray) = throw java.io.IOException("no card")
        override fun read(name: String): ByteArray? = null
        override fun delete(name: String) {}
        override fun list() = emptyList<String>()
    }

    private fun treeUri(): Uri? = runCatching { db.getSetting(key)?.takeIf { it.isNotBlank() }?.let(Uri::parse) }.getOrNull()
    private fun store() = ResilientStore(treeUri()?.let { SafBlobStore(ctx, it) } ?: Absent, DirBlobStore(fallbackDir))
    private fun snapshots(st: ResilientStore = store()) = MemorySnapshots(
        st, AesGcmCipher { KeystoreCrypto().secretKey() }, { BackupManager(db).export() }, { BackupManager(db).restore(it) },
    )

    fun choose(tree: Uri) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        db.setSetting(key, tree.toString()); refresh("تم اختيار المجلد")
    }
    fun forget() { treeUri()?.let { u -> runCatching { ctx.contentResolver.releasePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }; db.setSetting(key, ""); refresh("أُلغي ربط البطاقة؛ النسخ تبقى داخل التطبيق") }

    fun refresh(msg: String? = ui.value.lastMessage) {
        val st = store(); val s = st.status(); val n = runCatching { snapshots(st).snapshots().size }.getOrDefault(0)
        ui.value = SdUi(treeUri() != null, s.primaryAvailable, s.primaryFree / (1024 * 1024), n, s.pending, msg)
    }

    /** Blocking: call from IO. */
    fun saveNow(): String {
        val st = store()
        val m = try {
            when (snapshots(st).save()) {
                SaveResult.SAVED_PRIMARY -> "حُفظت نسخة مشفّرة على البطاقة"
                SaveResult.SAVED_FALLBACK_PENDING -> "البطاقة غير متاحة أو ممتلئة: حُفظت النسخة داخل التطبيق وستُنقل لاحقًا"
                SaveResult.FAILED -> "فشل حفظ النسخة (لم تتغير النسخ السابقة)"
            }
        } catch (e: Exception) { "فشل حفظ النسخة: ${e.message?.take(80)}" }
        db.log("INFO", "sd-memory", m); refresh(m); return m
    }
    @Volatile private var lastAuto = 0L
    /** Called when the app leaves the screen: saves at most every 10 minutes, only if the user chose a folder. Blocking. */
    fun autoSaveIfDue(now: Long = System.currentTimeMillis()) {
        if (treeUri() == null || now - lastAuto < 10 * 60_000L) return
        lastAuto = now; saveNow()
    }
    fun syncPending(): Int { val n = runCatching { store().sync() }.getOrDefault(0); refresh(); return n }
    fun restoreNow(): String {
        val m = try {
            when (val r = snapshots().restoreLatest()) {
                is RestoreResult.Restored -> "تمت الاستعادة من ${r.name}" + if (r.skippedBad > 0) " (تم تخطي ${r.skippedBad} نسخة تالفة)" else ""
                RestoreResult.NothingFound -> "لا توجد نسخ محفوظة"
                is RestoreResult.AllUnreadable -> "كل النسخ (${r.count}) غير قابلة للقراءة (مفتاح التشفير تغيّر أو الملفات تالفة)"
                is RestoreResult.ImportFailed -> "رُفضت النسخة ${r.name}: ${r.reason}"
            }
        } catch (e: Exception) { "فشلت الاستعادة: ${e.message?.take(80)}" }
        db.log("INFO", "sd-memory", m); refresh(m); return m
    }
}
