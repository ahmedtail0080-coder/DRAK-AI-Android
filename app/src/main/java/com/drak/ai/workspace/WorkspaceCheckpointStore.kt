package com.drak.ai.workspace

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

data class WorkspaceCheckpoint(
    val id: String,
    val documentId: String,
    val displayName: String,
    val createdAt: Long,
    val sizeBytes: Int,
    val sha256: String,
)

/**
 * Private, bounded snapshots of project text files. Snapshot payloads stay in app-private storage,
 * are integrity-checked on restore, and are never exported with normal user backups.
 */
class WorkspaceCheckpointStore(
    private val root: File,
    private val maxEntries: Int = MAX_ENTRIES,
    private val maxBytes: Long = MAX_TOTAL_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        require(maxEntries > 0 && maxBytes > 0) { "حدود النسخ غير صالحة" }
        if (!root.exists() && !root.mkdirs()) throw IOException("تعذّر إنشاء مجلد النسخ الداخلية")
        if (!root.isDirectory) throw IOException("مسار النسخ الداخلية ليس مجلدًا")
    }

    @Synchronized
    fun create(documentId: String, displayName: String, content: String): WorkspaceCheckpoint {
        require(documentId.isNotBlank()) { "معرف الملف مطلوب" }
        require(displayName.isNotBlank()) { "اسم الملف مطلوب" }
        val bytes = content.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_FILE_BYTES) { "النسخة أكبر من 512 KB" }
        val id = UUID.randomUUID().toString()
        val digest = sha256(bytes)
        val checkpoint = WorkspaceCheckpoint(id, documentId, displayName, clock(), bytes.size, digest)
        val payload = payloadFile(id)
        val metadata = metadataFile(id)
        atomicWrite(payload, bytes)
        try {
            val json = JSONObject()
                .put("id", checkpoint.id)
                .put("documentId", checkpoint.documentId)
                .put("displayName", checkpoint.displayName)
                .put("createdAt", checkpoint.createdAt)
                .put("sizeBytes", checkpoint.sizeBytes)
                .put("sha256", checkpoint.sha256)
            atomicWrite(metadata, json.toString().toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            payload.delete()
            throw e
        }
        prune()
        return checkpoint
    }

    @Synchronized
    fun list(documentId: String? = null): List<WorkspaceCheckpoint> =
        root.listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { file -> runCatching { readMetadata(file) }.getOrNull() }
            .filter { documentId == null || it.documentId == documentId }
            .sortedByDescending { it.createdAt }

    @Synchronized
    fun readContent(checkpointId: String, expectedDocumentId: String): String {
        val checkpoint = get(checkpointId) ?: throw IOException("النسخة الاحتياطية غير موجودة")
        require(checkpoint.documentId == expectedDocumentId) { "النسخة تخص ملفًا آخر" }
        val file = payloadFile(checkpointId)
        if (!file.isFile) throw IOException("محتوى النسخة غير موجود")
        val bytes = file.readBytes()
        if (bytes.size != checkpoint.sizeBytes || sha256(bytes) != checkpoint.sha256) {
            throw IOException("فشل التحقق من سلامة النسخة الاحتياطية")
        }
        return String(bytes, Charsets.UTF_8)
    }

    @Synchronized
    fun get(checkpointId: String): WorkspaceCheckpoint? {
        if (!isSafeId(checkpointId)) return null
        val file = metadataFile(checkpointId)
        return if (file.isFile) runCatching { readMetadata(file) }.getOrNull() else null
    }

    @Synchronized
    fun delete(checkpointId: String): Boolean {
        if (!isSafeId(checkpointId)) return false
        val a = metadataFile(checkpointId).let { !it.exists() || it.delete() }
        val b = payloadFile(checkpointId).let { !it.exists() || it.delete() }
        return a && b
    }

    private fun readMetadata(file: File): WorkspaceCheckpoint {
        val json = JSONObject(file.readText(Charsets.UTF_8))
        val id = json.getString("id")
        if (!isSafeId(id) || file.name != "$id.json") throw IOException("معرف نسخة غير صالح")
        val size = json.getInt("sizeBytes")
        if (size < 0 || size > MAX_FILE_BYTES) throw IOException("حجم نسخة غير صالح")
        return WorkspaceCheckpoint(
            id = id,
            documentId = json.getString("documentId"),
            displayName = json.getString("displayName"),
            createdAt = json.getLong("createdAt"),
            sizeBytes = size,
            sha256 = json.getString("sha256"),
        )
    }

    private fun prune() {
        val all = list().sortedByDescending { it.createdAt }
        var retainedBytes = 0L
        all.forEachIndexed { index, item ->
            val keep = index < maxEntries && retainedBytes + item.sizeBytes <= maxBytes
            if (keep) retainedBytes += item.sizeBytes else delete(item.id)
        }
    }

    private fun payloadFile(id: String): File {
        require(isSafeId(id)) { "معرف نسخة غير صالح" }
        return File(root, "$id.txt")
    }

    private fun metadataFile(id: String): File {
        require(isSafeId(id)) { "معرف نسخة غير صالح" }
        return File(root, "$id.json")
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val temp = File(root, target.name + ".tmp")
        FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
        if (!temp.renameTo(target)) {
            target.delete()
            if (!temp.renameTo(target)) { temp.delete(); throw IOException("تعذّر حفظ النسخة بأمان") }
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun isSafeId(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    companion object {
        const val MAX_ENTRIES = 20
        const val MAX_TOTAL_BYTES = 10L * 1024 * 1024
        const val MAX_FILE_BYTES = 512 * 1024
    }
}