package com.drak.ai.workspace

import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/** Minimal text storage the gate works on. The SAF repository implements it; unit tests use an in-memory fake. */
interface TextStore {
    fun displayName(documentId: String): String
    fun read(documentId: String): String
    fun write(documentId: String, content: String)
}

data class ContentVersion(val sha256: String, val sizeBytes: Int) {
    companion object {
        fun of(content: String): ContentVersion {
            val bytes = content.toByteArray(Charsets.UTF_8)
            val hex = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            return ContentVersion(hex, bytes.size)
        }
    }
}

enum class DiffKind(val mark: Char) { SAME(' '), ADDED('+'), REMOVED('-') }
data class DiffLine(val kind: DiffKind, val text: String)

object DiffEngine {
    private const val MAX_CELLS = 4_000_000L

    /** Line diff. Common prefix/suffix are trimmed, the middle uses LCS (or a coarse replace when too large). */
    fun diff(old: String, new: String): List<DiffLine> {
        val a = splitLines(old); val b = splitLines(new)
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var endA = a.size; var endB = b.size
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) { endA--; endB-- }
        val out = ArrayList<DiffLine>()
        for (i in 0 until start) out += DiffLine(DiffKind.SAME, a[i])
        val ma = a.subList(start, endA); val mb = b.subList(start, endB)
        if (ma.size.toLong() * mb.size.toLong() > MAX_CELLS) {
            ma.forEach { out += DiffLine(DiffKind.REMOVED, it) }
            mb.forEach { out += DiffLine(DiffKind.ADDED, it) }
        } else {
            val n = ma.size; val m = mb.size
            val lcs = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
                lcs[i][j] = if (ma[i] == mb[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
            var i = 0; var j = 0
            while (i < n && j < m) {
                when {
                    ma[i] == mb[j] -> { out += DiffLine(DiffKind.SAME, ma[i]); i++; j++ }
                    lcs[i + 1][j] >= lcs[i][j + 1] -> { out += DiffLine(DiffKind.REMOVED, ma[i]); i++ }
                    else -> { out += DiffLine(DiffKind.ADDED, mb[j]); j++ }
                }
            }
            while (i < n) { out += DiffLine(DiffKind.REMOVED, ma[i]); i++ }
            while (j < m) { out += DiffLine(DiffKind.ADDED, mb[j]); j++ }
        }
        for (i in endA until a.size) out += DiffLine(DiffKind.SAME, a[i])
        return out
    }

    /** Compact text for approval dialogs: changed lines with up to [context] unchanged lines around them. */
    fun render(lines: List<DiffLine>, context: Int = 2, maxChars: Int = 6000): String {
        if (lines.none { it.kind != DiffKind.SAME }) return "(لا يوجد أي تغيير)"
        val keep = BooleanArray(lines.size)
        lines.forEachIndexed { i, l ->
            if (l.kind != DiffKind.SAME) for (k in (i - context)..(i + context)) if (k in lines.indices) keep[k] = true
        }
        val sb = StringBuilder(); var skipped = false
        lines.forEachIndexed { i, l ->
            if (keep[i]) { sb.append(l.kind.mark).append(' ').append(l.text).append('\n'); skipped = false }
            else if (!skipped) { sb.append("…\n"); skipped = true }
        }
        if (sb.length <= maxChars) return sb.toString()
        val shown = sb.substring(0, maxChars)
        val shownChanged = shown.lines().count { it.startsWith("+ ") || it.startsWith("- ") }
        val total = lines.count { it.kind != DiffKind.SAME }
        return shown + "\n[⚠ المعاينة مقتطعة: ظهر $shownChanged من $total سطرًا متغيّرًا. سيُطبَّق التغيير الكامل عند الموافقة؛ راجع الملف كاملًا قبل الموافقة.]"
    }

    private fun splitLines(s: String): List<String> = if (s.isEmpty()) emptyList() else s.split("\n")
}

/** A proposed replacement, bound to one document and the exact content version it was computed against. */
class WriteProposal(
    val id: String,
    val documentId: String,
    val displayName: String,
    val baseVersion: ContentVersion,
    val newContent: String,
    val diff: List<DiffLine>,
    val createdAt: Long,
) {
    val added get() = diff.count { it.kind == DiffKind.ADDED }
    val removed get() = diff.count { it.kind == DiffKind.REMOVED }
    val changed get() = added + removed > 0
    fun preview(): String = "$displayName: +$added / -$removed سطر\n" + DiffEngine.render(diff)
}

class StaleProposalException(message: String) : IOException(message)
data class AppliedChange(val checkpoint: WorkspaceCheckpoint, val oldVersion: ContentVersion, val newVersion: ContentVersion)

/**
 * The only path that may replace the content of an existing file.
 * propose() never touches the file. apply() re-reads the file, rejects a stale proposal, snapshots the current content
 * (a failed snapshot blocks the write), writes, reads back, and rolls back if the readback differs.
 */
class ChangeGate(
    private val store: TextStore,
    private val checkpoints: WorkspaceCheckpointStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun propose(documentId: String, newContent: String): WriteProposal {
        require(newContent.toByteArray(Charsets.UTF_8).size <= WorkspaceCheckpointStore.MAX_FILE_BYTES) { "المحتوى أكبر من 512 KB" }
        val current = store.read(documentId)
        return WriteProposal(
            UUID.randomUUID().toString(), documentId, store.displayName(documentId), ContentVersion.of(current),
            newContent, DiffEngine.diff(current, newContent), clock(),
        )
    }

    fun proposeRestore(documentId: String, checkpointId: String): WriteProposal =
        propose(documentId, checkpoints.readContent(checkpointId, documentId))

    /**
     * SAF has no compare-and-swap, so a change made by another app between the version check and the write cannot be
     * excluded; the mitigation is the backup (restorable) plus the read-back check. Applies are serialized in-process.
     */
    fun apply(p: WriteProposal): AppliedChange = synchronized(APPLY_LOCK) {
        val current = store.read(p.documentId)
        val oldVersion = ContentVersion.of(current)
        if (oldVersion != p.baseVersion) {
            throw StaleProposalException("الملف تغيّر بعد إنشاء المعاينة؛ أُلغيت المعاينة القديمة ولم يُكتب شيء. أنشئ معاينة جديدة.")
        }
        if (current == p.newContent) throw IOException("لا يوجد تغيير لتطبيقه")
        val backup = checkpoints.create(p.documentId, p.displayName, current)
        var writeError: Exception? = null
        try { store.write(p.documentId, p.newContent) } catch (e: Exception) { writeError = e }
        val after = runCatching { store.read(p.documentId) }.getOrNull()
        if (writeError != null || after != p.newContent) {
            val rolled = runCatching { store.write(p.documentId, current); store.read(p.documentId) == current }.getOrDefault(false)
            throw IOException(
                (if (writeError != null) "فشلت الكتابة" else "فشل التحقق بعد الكتابة") + "؛ " +
                    (if (rolled) "أُعيد المحتوى الأصلي وتم التحقق منه." else "تعذّرت إعادة المحتوى الأصلي تلقائيًا — استعد النسخة ${backup.id} يدويًا.") +
                    " النسخة ${backup.id} محفوظة.",
            )
        }
        AppliedChange(backup, oldVersion, ContentVersion.of(after))
    }

    private companion object { val APPLY_LOCK = Any() }
}

/** In-memory, short-lived store of proposals made by the agent so approval can show the real diff. */
object ProposalStore {
    private const val MAX = 20
    private const val TTL_MS = 30 * 60 * 1000L
    private val items = LinkedHashMap<String, WriteProposal>()

    @Synchronized fun put(p: WriteProposal): String {
        purge(p.createdAt)
        items[p.id] = p
        while (items.size > MAX) items.remove(items.keys.first())
        return p.id
    }
    @Synchronized fun get(id: String, now: Long = System.currentTimeMillis()): WriteProposal? {
        purge(now); return items[id]
    }
    @Synchronized fun remove(id: String) { items.remove(id) }
    @Synchronized fun clear() = items.clear()
    private fun purge(now: Long) { items.values.removeAll { now - it.createdAt > TTL_MS } }
}
