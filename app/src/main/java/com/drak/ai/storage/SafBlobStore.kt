package com.drak.ai.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/**
 * BlobStore on a folder the user picked with the Storage Access Framework (typically on the SD card).
 * Writes are atomic in effect: data goes to "<name>.tmp", is read back to the same length, then replaces
 * the target (old file deleted, tmp renamed). A reader that finds only "<name>.tmp" after a crash recovers it.
 * Everything is wrapped so a vanished card yields isAvailable()=false / exceptions the caller handles, never a crash.
 */
class SafBlobStore(private val ctx: Context, private val tree: Uri) : BlobStore {
    private val cr get() = ctx.contentResolver
    private val rootDoc: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    private val children: Uri get() = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    override fun isAvailable(): Boolean = try {
        cr.query(rootDoc, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true
    } catch (e: Exception) { false }

    override fun freeBytes(): Long = try {
        // SAF has no portable free-space call; ask the volume behind the tree when it is a normal path-backed provider.
        val docId = DocumentsContract.getTreeDocumentId(tree)             // e.g. "1234-ABCD:DRAK"
        val vol = docId.substringBefore(':')
        val root = if (vol == "primary") android.os.Environment.getExternalStorageDirectory() else java.io.File("/storage/$vol")
        if (root.exists()) root.usableSpace else Long.MAX_VALUE            // unknown volume: do not block, writes still verify
    } catch (e: Exception) { 0L }

    private fun find(name: String): Pair<Uri, String>? {
        cr.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) {
                val id = c.getString(0)
                return DocumentsContract.buildDocumentUriUsingTree(tree, id) to id
            }
        }
        return null
    }

    override fun writeAtomic(name: String, data: ByteArray) {
        val tmpName = "$name.tmp"
        find(tmpName)?.let { DocumentsContract.deleteDocument(cr, it.first) }
        val tmp = DocumentsContract.createDocument(cr, rootDoc, "application/octet-stream", tmpName) ?: throw java.io.IOException("cannot create $tmpName")
        cr.openOutputStream(tmp, "wt")!!.use { it.write(data); it.flush() }
        val len = cr.openInputStream(tmp)!!.use { it.readBytes().size }
        if (len != data.size) { DocumentsContract.deleteDocument(cr, tmp); throw java.io.IOException("short write") }
        find(name)?.let { DocumentsContract.deleteDocument(cr, it.first) }
        DocumentsContract.renameDocument(cr, tmp, name) ?: throw java.io.IOException("cannot rename to $name")
    }

    override fun read(name: String): ByteArray? {
        val f = find(name) ?: find("$name.tmp") ?: return null      // crash between delete and rename: the verified tmp is the newest copy
        return cr.openInputStream(f.first)?.use { it.readBytes() }
    }

    override fun delete(name: String) { find(name)?.let { DocumentsContract.deleteDocument(cr, it.first) }; find("$name.tmp")?.let { DocumentsContract.deleteDocument(cr, it.first) } }

    override fun list(): List<String> {
        val out = LinkedHashSet<String>()
        cr.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) out += c.getString(0).removeSuffix(".tmp")
        }
        return out.toList()
    }
}

/** Plain files in a directory: the internal fallback (app-private) and the JVM/instrumented test stand-in for a card. */
class DirBlobStore(private val dir: java.io.File) : BlobStore {
    init { dir.mkdirs() }
    override fun isAvailable() = dir.isDirectory && dir.canWrite()
    override fun freeBytes() = dir.usableSpace
    override fun writeAtomic(name: String, data: ByteArray) {
        val tmp = java.io.File(dir, "$name.tmp")
        java.io.FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        if (!tmp.renameTo(java.io.File(dir, name))) { tmp.delete(); throw java.io.IOException("rename failed") }
    }
    override fun read(name: String) = java.io.File(dir, name).takeIf { it.isFile }?.readBytes()
    override fun delete(name: String) { java.io.File(dir, name).delete(); java.io.File(dir, "$name.tmp").delete() }
    override fun list() = dir.listFiles()?.map { it.name }?.filter { !it.endsWith(".tmp") } ?: emptyList()
}
