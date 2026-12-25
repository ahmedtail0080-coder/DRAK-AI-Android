package com.drak.ai.data

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.drak.ai.learning.*

/** Lesson persistence + the review flow. The pipeline rules (learning/LessonPipeline) decide every transition; this only stores them. */
class LessonRepo(private val h: SQLiteOpenHelper) {
    private fun of(c: android.database.Cursor) = Lesson(
        c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5) == 1,
        runCatching { LessonStage.valueOf(c.getString(6)) }.getOrDefault(LessonStage.REJECTED), c.getString(7), c.getString(8).split('\u0001').filter { it.isNotEmpty() },
    )
    fun list(): List<Lesson> = h.readableDatabase.rawQuery("SELECT id,skill,text,source_model,context,sensitive,stage,reject_reason,checks FROM lessons ORDER BY created_at DESC, id", null)
        .use { c -> buildList { while (c.moveToNext()) add(of(c)) } }

    /** Includes the original creation timestamp so backup/restore preserves review history order. */
    fun backupRows(): List<BackupLesson> = h.readableDatabase.rawQuery(
        "SELECT id,skill,text,source_model,context,sensitive,stage,reject_reason,checks,created_at FROM lessons ORDER BY created_at, id", null,
    ).use { c -> buildList { while (c.moveToNext()) add(BackupLesson(of(c), c.getLong(9))) } }

    fun save(l: Lesson, now: Long = System.currentTimeMillis()) {
        h.writableDatabase.insertWithOnConflict("lessons", null, ContentValues().apply {
            put("id", l.id); put("skill", l.skill); put("text", l.text); put("source_model", l.sourceModel); put("context", l.context)
            put("sensitive", if (l.sensitive) 1 else 0); put("stage", l.stage.name); put("reject_reason", l.rejectReason); put("checks", l.checks.joinToString("\u0001")); put("created_at", now)
        }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun deleteAll() { h.writableDatabase.delete("lessons", null, null) }

    private fun pipeline() = LessonPipeline(LessonRights.default, list())
    /** Adds candidates that do not exist yet (re-running an extraction never duplicates or resets a reviewed lesson). */
    fun propose(ls: List<Lesson>): Int { val have = list().map { it.id }.toSet(); val p = pipeline(); var n = 0; ls.filter { it.id !in have }.forEach { save(p.propose(it)); n++ }; return n }
    fun verify(id: String, testName: String, passed: Boolean) = pipeline().verify(id, testName, passed)?.also { save(it) }
    fun approve(id: String, confirmSensitive: Boolean = false) = pipeline().approve(id, confirmSensitive)?.also { save(it) }
    fun reject(id: String) { list().firstOrNull { it.id == id }?.let { save(it.copy(stage = LessonStage.REJECTED, rejectReason = "rejected by user")) } }
}
