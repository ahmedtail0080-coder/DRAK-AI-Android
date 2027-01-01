package com.drak.ai.voice.egyptian

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface EgyptianModelState {
    data object Idle : EgyptianModelState
    data object Checking : EgyptianModelState
    data class Downloading(val receivedBytes: Long, val totalBytes: Long?) : EgyptianModelState
    data object Ready : EgyptianModelState
    data class Failed(val reason: String) : EgyptianModelState
}

/**
 * Keeps the ONNX asset outside the APK.
 *
 * The active copy is app-private because ONNX Runtime's path-based session API
 * needs a real filesystem path. When the owner selected an SD folder through
 * the existing SAF setting (sd.tree), this store imports from / mirrors to that
 * folder using streaming DocumentProvider I/O. The app-private copy is the
 * runtime cache; SD is the durable optional copy.
 */
class EgyptianModelStore(
    context: Context,
    private val selectedTree: () -> Uri? = { null },
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.MINUTES)
        .callTimeout(4, TimeUnit.MINUTES)
        .build(),
    private val downloadUrl: String = MODEL_URL,
    private val expectedSha256: String = EgyptianOnnxContract.MODEL_SHA256,
    private val modelDirectoryOverride: File? = null,
) {
    private val appContext = context.applicationContext
    private val modelFile = modelDirectoryOverride?.let { File(it, MODEL_FILE_NAME) } ?: modelFileFor(appContext)
    private val modelDir = modelFile.parentFile ?: appContext.filesDir
    private val partFile = File(modelDir, "$MODEL_FILE_NAME.part")
    private val _state = MutableStateFlow<EgyptianModelState>(EgyptianModelState.Idle)
    val state: StateFlow<EgyptianModelState> = _state.asStateFlow()

    /** Call from a coroutine. Returns a checksum-verified app-private file. */
    suspend fun ensureAvailable(): File = withContext(Dispatchers.IO) {
        _state.value = EgyptianModelState.Checking
        try {
            modelDir.mkdirs()
            require(modelDir.isDirectory && modelDir.canWrite()) { "مساحة التطبيق غير قابلة للكتابة" }

            if (isVerified(modelFile)) {
                runCatching { mirrorToSelectedSdIfMissing() }
                _state.value = EgyptianModelState.Ready
                return@withContext modelFile
            }

            // Prefer a previously saved SD copy, but never trust it without re-hashing.
            if (importFromSelectedSd()) {
                _state.value = EgyptianModelState.Ready
                runCatching { mirrorToSelectedSdIfMissing() }
                return@withContext modelFile
            }

            val required = EXPECTED_MODEL_BYTES + MIN_FREE_SPACE_MARGIN
            require(modelDir.usableSpace >= required) {
                "المساحة الداخلية غير كافية لتنزيل نموذج الصوت؛ يلزم نحو 33 ميجابايت فارغة"
            }
            downloadVerified()
            // SD is an optional durable mirror. A removable-card/provider failure
            // must never make a verified internal model unusable.
            runCatching { mirrorToSelectedSdIfMissing() }
            _state.value = EgyptianModelState.Ready
            modelFile
        } catch (e: Exception) {
            partFile.delete()
            val message = e.message?.take(180) ?: "فشل تجهيز نموذج الصوت"
            _state.value = EgyptianModelState.Failed(message)
            throw e
        }
    }

    /** Re-hash before handing a path to ONNX Runtime. */
    suspend fun verifiedFileOrNull(): File? = withContext(Dispatchers.IO) {
        modelFile.takeIf { isVerified(it) }
    }

    private fun downloadVerified() {
        partFile.delete()
        val request = Request.Builder().url(downloadUrl).get().build()
        client.newCall(request).execute().use { response ->
            require(response.isSuccessful) { "تنزيل النموذج فشل: HTTP ${response.code}" }
            val body = response.body ?: throw java.io.IOException("استجابة التنزيل فارغة")
            val declared = body.contentLength()
            require(declared == -1L || declared in 1L..MAX_MODEL_BYTES) {
                "حجم نموذج الصوت أكبر من الحد المسموح"
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            BufferedInputStream(body.byteStream()).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        require(total <= MAX_MODEL_BYTES) { "حجم نموذج الصوت تجاوز الحد المسموح" }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        _state.value = EgyptianModelState.Downloading(total, declared.takeIf { it > 0L })
                    }
                    output.fd.sync()
                }
            }
            require(total > 0L) { "ملف النموذج فارغ" }
            require(declared == -1L || total == declared) { "اكتمل تنزيل ملف النموذج بحجم غير متوقع" }
            val actual = digest.digest().toHex()
            require(actual == expectedSha256) { "بصمة نموذج الصوت غير مطابقة؛ رُفض الملف" }
        }
        replaceAtomically(partFile, modelFile)
    }

    private fun importFromSelectedSd(): Boolean {
        val tree = selectedTree() ?: return false
        modelDir.mkdirs()
        partFile.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            if (!hasPersistedPermission(tree)) return false
            val source = findInTree(tree, MODEL_FILE_NAME) ?: return false
            appContext.contentResolver.openInputStream(source)?.use { raw ->
                copyVerifiedStream(raw, partFile, digest) { count -> total = count }
            } ?: return false
            require(total in 1L..MAX_MODEL_BYTES) { "نسخة نموذج SD بحجم غير صالح" }
            require(digest.digest().toHex() == expectedSha256) { "نسخة نموذج SD تالفة أو غير مطابقة" }
            replaceAtomically(partFile, modelFile)
            return true
        } catch (e: Exception) {
            partFile.delete()
            // A corrupt removable-card copy is not fatal: the pinned HTTPS source remains available.
            return false
        }
    }

    private fun copyVerifiedStream(
        input: InputStream,
        target: File,
        digest: MessageDigest,
        onBytes: (Long) -> Unit,
    ) {
        var total = 0L
        BufferedInputStream(input).use { source ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    require(total <= MAX_MODEL_BYTES) { "نموذج SD أكبر من الحد المسموح" }
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                    onBytes(total)
                }
                output.fd.sync()
            }
        }
    }

    private fun mirrorToSelectedSdIfMissing() {
        val tree = selectedTree() ?: return
        if (!hasPersistedPermission(tree)) return
        val existing = findInTree(tree, MODEL_FILE_NAME)
        if (existing != null && runCatching { hashUri(existing) == expectedSha256 }.getOrDefault(false)) return

        val root = rootDocument(tree)
        val tmpName = "$MODEL_FILE_NAME.part"
        findInTree(tree, tmpName)?.let { runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, it) } }
        val tmp = DocumentsContract.createDocument(
            appContext.contentResolver, root, "application/octet-stream", tmpName,
        ) ?: throw java.io.IOException("تعذّر إنشاء ملف النموذج على بطاقة SD")

        try {
            FileInputStream(modelFile).use { input ->
                appContext.contentResolver.openOutputStream(tmp, "wt")?.use { output ->
                    input.copyTo(output, COPY_BUFFER_BYTES)
                    output.flush()
                } ?: throw java.io.IOException("بطاقة SD لا تسمح بكتابة النموذج")
            }
            require(hashUri(tmp) == expectedSha256) { "تعذّر التحقق من نسخة النموذج على بطاقة SD" }
            val old = findInTree(tree, MODEL_FILE_NAME)
            if (old != null) DocumentsContract.deleteDocument(appContext.contentResolver, old)
            DocumentsContract.renameDocument(appContext.contentResolver, tmp, MODEL_FILE_NAME)
                ?: throw java.io.IOException("مزود بطاقة SD لا يدعم إعادة تسمية ملف النموذج")
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, tmp) }
            throw e
        }
    }

    private fun hashUri(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        appContext.contentResolver.openInputStream(uri)?.use { raw ->
            BufferedInputStream(raw).use { input ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_MODEL_BYTES) { "ملف SD يتجاوز الحجم المسموح" }
                    digest.update(buffer, 0, read)
                }
            }
        } ?: throw java.io.IOException("ملف SD غير قابل للقراءة")
        require(total > 0L) { "ملف SD فارغ" }
        return digest.digest().toHex()
    }

    private fun isVerified(file: File): Boolean =
        file.isFile && file.length() in 1L..MAX_MODEL_BYTES &&
            runCatching { sha256(file) == expectedSha256 }.getOrDefault(false)

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun hasPersistedPermission(tree: Uri): Boolean =
        appContext.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission }

    private fun rootDocument(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun findInTree(tree: Uri, displayName: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree),
        )
        appContext.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == displayName) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                }
            }
        }
        return null
    }

    private fun replaceAtomically(staged: File, destination: File) {
        // Files.move with ATOMIC_MOVE is supported on the app's API 27 private filesystem.
        java.nio.file.Files.move(
            staged.toPath(), destination.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun Long.toHex(): String = java.lang.Long.toHexString(this)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        const val MODEL_DIRECTORY = "models/egyptian"
        const val MODEL_FILE_NAME = "tiny-voca-neural-egyptian-fp32.onnx"
        const val EXPECTED_MODEL_BYTES = 27_285_164L

        /** Single canonical app-private path used by both setup and the runtime voice gate. */
        fun modelFileFor(context: Context): File =
            File(File(context.applicationContext.filesDir, MODEL_DIRECTORY), MODEL_FILE_NAME)
        const val MAX_MODEL_BYTES = 40L * 1024L * 1024L
        private const val MIN_FREE_SPACE_MARGIN = 5L * 1024L * 1024L
        private const val COPY_BUFFER_BYTES = 64 * 1024
        const val MODEL_URL =
            "https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/resolve/608ae27657690b44f18559a44f68b743e7c5604e/tiny-voca-neural-egyptian-fp32.onnx"
    }
}
