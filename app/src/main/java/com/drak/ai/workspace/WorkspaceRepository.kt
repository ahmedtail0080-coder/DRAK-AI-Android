package com.drak.ai.workspace

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.io.IOException

data class WorkspaceEntry(
    val documentId: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long?,
) {
    val isDirectory: Boolean get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
}

/**
 * SAF-backed workspace restricted to a folder explicitly selected by the user.
 * No model-provided string is converted into an arbitrary device filesystem path.
 */
class WorkspaceRepository(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
    private val checkpointStore: WorkspaceCheckpointStore? = null,
) {
    private val rootId = DocumentsContract.getTreeDocumentId(treeUri)

    fun rootDocumentId(): String = rootId

    fun parentDocumentId(documentId: String): String? {
        require(isInsideTree(rootId, documentId)) { "المجلد خارج مساحة المشروع" }
        if (documentId == rootId) return null
        val cut = documentId.lastIndexOf('/')
        if (cut < 0) return rootId
        val parent = documentId.substring(0, cut)
        return if (isInsideTree(rootId, parent)) parent else rootId
    }

    fun list(parentId: String): List<WorkspaceEntry> {
        require(isInsideTree(rootId, parentId)) { "المجلد خارج مساحة المشروع" }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = mutableListOf<WorkspaceEntry>()
        resolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext() && out.size < MAX_ITEMS) {
                val id = cursor.getString(idCol) ?: continue
                if (!isInsideTree(rootId, id)) continue
                val name = cursor.getString(nameCol) ?: "(بدون اسم)"
                val mime = cursor.getString(mimeCol) ?: "application/octet-stream"
                val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else null
                out += WorkspaceEntry(id, name, mime, size)
            }
        } ?: throw IOException("تعذّر قراءة محتويات المجلد")
        return out.sortedWith(compareByDescending<WorkspaceEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun readText(documentId: String): String = decodeLenient(readBytes(documentId))

    /** Strict UTF-8 for the replacement path: a file that is not valid UTF-8 is never rewritten (it would be silently corrupted). */
    fun readTextStrict(documentId: String): String = decodeStrictUtf8(readBytes(documentId))

    private fun readBytes(documentId: String): ByteArray {
        val entry = metadata(documentId)
        require(!entry.isDirectory) { "اختر ملفًا نصيًا" }
        require(isTextFile(entry.name, entry.mimeType)) { "نوع الملف غير مدعوم للتحرير النصي" }
        if (entry.sizeBytes != null && entry.sizeBytes > MAX_TEXT_BYTES) {
            throw IOException("الملف أكبر من الحد المسموح (512 KB)")
        }
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        val input = resolver.openInputStream(uri) ?: throw IOException("تعذّر فتح الملف")
        input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_TEXT_BYTES) throw IOException("الملف أكبر من الحد المسموح (512 KB)")
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    fun createTextFile(parentId: String, requestedName: String, content: String = ""): String {
        require(isInsideTree(rootId, parentId)) { "المجلد خارج مساحة المشروع" }
        val name = safeFileName(requestedName) ?: throw IllegalArgumentException("اسم الملف غير صالح")
        require(isSupportedTextName(name)) { "امتداد الملف غير مدعوم للتحرير النصي" }
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_TEXT_BYTES) { "المحتوى أكبر من 512 KB" }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val created = DocumentsContract.createDocument(resolver, parentUri, "text/plain", name)
            ?: throw IOException("لم يتمكن مزود الملفات من إنشاء الملف")
        val id = DocumentsContract.getDocumentId(created)
        require(isInsideTree(rootId, id)) { "عاد مزود الملفات بموقع خارج مساحة المشروع" }
        if (content.isNotEmpty()) writeRaw(id, content) // brand-new file: nothing existing is replaced
        return id
    }

    /** Raw write used only by [textStore] (the gate) and by creation of a brand-new empty-then-filled file. */
    private fun writeRaw(documentId: String, content: String) {
        val entry = metadata(documentId)
        require(!entry.isDirectory) { "لا يمكن الكتابة داخل مجلد كملف نصي" }
        require(isTextFile(entry.name, entry.mimeType)) { "نوع الملف غير مدعوم للتحرير النصي" }
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_TEXT_BYTES) { "المحتوى أكبر من 512 KB" }
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("تعذّرت الكتابة إلى الملف")
        output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
    }

    fun textStore(): TextStore = object : TextStore {
        override fun displayName(documentId: String) = metadata(documentId).name
        override fun read(documentId: String) = readTextStrict(documentId)
        override fun write(documentId: String, content: String) = writeRaw(documentId, content)
    }

    /** The only way to replace an existing file: propose (no write) → user approves → apply (backup first). */
    fun gate(): ChangeGate = ChangeGate(textStore(), checkpointStore ?: throw IOException("النسخ السابقة غير مفعّلة؛ لا يمكن الاستبدال بأمان"))

    fun listCheckpoints(documentId: String): List<WorkspaceCheckpoint> {
        require(isInsideTree(rootId, documentId)) { "الملف خارج مساحة المشروع" }
        return checkpointStore?.list(documentId).orEmpty()
    }

    fun checkpointContent(documentId: String, checkpointId: String): String {
        require(isInsideTree(rootId, documentId)) { "الملف خارج مساحة المشروع" }
        return (checkpointStore ?: throw IOException("النسخ السابقة غير مفعّلة")).readContent(checkpointId, documentId)
    }

    private fun metadata(documentId: String): WorkspaceEntry {
        require(isInsideTree(rootId, documentId)) { "الملف خارج مساحة المشروع" }
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) throw IOException("الملف لم يعد موجودًا")
            val name = cursor.getString(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)) ?: ""
            val mime = cursor.getString(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE))
                ?: "application/octet-stream"
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else null
            return WorkspaceEntry(documentId, name, mime, size)
        }
        throw IOException("تعذّر قراءة معلومات الملف")
    }

    companion object {
        fun decodeLenient(bytes: ByteArray): String = String(bytes, Charsets.UTF_8)

        fun decodeStrictUtf8(bytes: ByteArray): String = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw IOException("الملف ليس UTF-8 صالحًا؛ لن يُعدَّل حتى لا تتلف بياناته")
        }

        const val MAX_ITEMS = 500
        const val MAX_TEXT_BYTES = 512 * 1024
        private val TEXT_EXTENSIONS = setOf(
            "txt", "md", "kt", "kts", "java", "xml", "json", "yaml", "yml", "properties",
            "gradle", "py", "js", "ts", "html", "css", "sql", "csv", "sh", "toml",
        )

        fun safeFileName(value: String): String? {
            val name = value.trim()
            if (name.isEmpty() || name.length > 120 || name == "." || name == "..") return null
            if (name.startsWith(".") || name.contains("..")) return null
            if (name.any { it.code < 32 || it in charArrayOf('/', '\\', '<', '>', ':', '"', '|', '?', '*') }) return null
            return name
        }

        fun isSupportedTextName(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase() in TEXT_EXTENSIONS

        fun isTextFile(name: String, mimeType: String): Boolean =
            mimeType.startsWith("text/") || mimeType == "application/json" ||
                mimeType == "application/xml" || mimeType == "application/javascript" || isSupportedTextName(name)

        fun isInsideTree(rootId: String, documentId: String): Boolean {
            if (documentId == rootId) return true
            if (!documentId.startsWith(rootId + "/")) return false
            val tail = documentId.removePrefix(rootId + "/")
            return tail.isNotBlank() && tail.split('/').none { it.isBlank() || it == "." || it == ".." }
        }
    }
}
