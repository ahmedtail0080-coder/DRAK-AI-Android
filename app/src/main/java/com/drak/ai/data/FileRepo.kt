package com.drak.ai.data

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.drak.ai.files.Extracted
import org.json.JSONArray

data class StoredFile(
    val id: Long, val name: String, val kind: String, val mime: String?, val size: Long, val projectId: Long?, val conversationId: Long?,
    val supported: Boolean, val truncated: Boolean, val note: String?, val partLabel: String, val parts: List<String>, val addedAt: Long,
) { val text get() = parts.joinToString("\n") }

/** Imported files: only the extracted text is kept (never the original bytes). Deleting a file deletes its text. */
class FileRepo(private val h: SQLiteOpenHelper) {
    private val cols = "id,name,kind,mime,size,project_id,conversation_id,supported,truncated,note,part_label,parts,added_at"
    private fun of(c: android.database.Cursor): StoredFile {
        val arr = JSONArray(c.getString(11)); val parts = List(arr.length()) { arr.getString(it) }
        return StoredFile(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), if (c.isNull(5)) null else c.getLong(5), if (c.isNull(6)) null else c.getLong(6),
            c.getInt(7) == 1, c.getInt(8) == 1, c.getString(9), c.getString(10), parts, c.getLong(12))
    }
    fun add(name: String, mime: String?, size: Long, ex: Extracted, projectId: Long?, conversationId: Long?, now: Long = System.currentTimeMillis()): Long =
        h.writableDatabase.insert("files", null, ContentValues().apply {
            put("name", name.take(200)); put("kind", ex.kind.name); put("mime", mime); put("size", size)
            if (projectId != null) put("project_id", projectId); if (conversationId != null) put("conversation_id", conversationId)
            put("supported", if (ex.supported) 1 else 0); put("truncated", if (ex.truncated) 1 else 0); put("note", ex.note); put("part_label", ex.partLabel)
            put("parts", JSONArray(ex.parts).toString()); put("added_at", now)
        })
    fun get(id: Long): StoredFile? = h.readableDatabase.rawQuery("SELECT $cols FROM files WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) of(it) else null }
    fun list(projectId: Long? = null, limit: Int = 100): List<StoredFile> {
        val (w, a) = if (projectId != null) "WHERE project_id=?" to arrayOf(projectId.toString()) else "" to emptyArray()
        return h.readableDatabase.rawQuery("SELECT $cols FROM files $w ORDER BY id DESC LIMIT $limit", a).use { c -> buildList { while (c.moveToNext()) add(of(c)) } }
    }
    fun setProject(id: Long, projectId: Long?) { h.writableDatabase.execSQL("UPDATE files SET project_id=? WHERE id=?", arrayOf(projectId, id)) }
    fun delete(id: Long) { h.writableDatabase.delete("files", "id=?", arrayOf(id.toString())) }
    fun detachProject(projectId: Long) { h.writableDatabase.execSQL("UPDATE files SET project_id=NULL WHERE project_id=?", arrayOf(projectId)) }
    fun deleteAll() { h.writableDatabase.delete("files", null, null) }
}
