package com.drak.ai.data

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.drak.ai.brain.BrainRelease
import com.drak.ai.brain.EvalReport
import com.drak.ai.brain.ModelRegistry
import com.drak.ai.brain.ReleaseStatus

/**
 * Durable release registry. Model bytes remain on the owner's inference server; the phone stores
 * only immutable release identity, licence, hashes, human-evaluation evidence, activation state
 * and rollback history.
 */
class BrainReleaseRepo(private val helper: SQLiteOpenHelper) {
    @Synchronized
    fun loadRegistry(): ModelRegistry {
        val db = helper.readableDatabase
        val releases = db.rawQuery(
            "SELECT version,base_model,license,weights_sha256,quantization,status,eval_present,safety_failures,tokenizer_sha256 FROM brain_releases ORDER BY rowid",
            null,
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val version = c.getString(0)
                    val scores = db.rawQuery(
                        "SELECT suite,score FROM brain_eval_scores WHERE version=? ORDER BY suite",
                        arrayOf(version),
                    ).use { rows ->
                        buildMap {
                            while (rows.moveToNext()) put(rows.getString(0), rows.getDouble(1))
                        }
                    }
                    val eval = if (c.getInt(6) == 1) {
                        val metadata = db.rawQuery(
                            "SELECT weights_sha256,dataset_sha256,evidence_sha256,evaluator_version,evaluated_at,tokenizer_sha256 FROM brain_eval_metadata WHERE version=?",
                            arrayOf(version),
                        ).use { m ->
                            if (m.moveToFirst()) {
                                listOf(
                                    m.getString(0),
                                    m.getString(1),
                                    m.getString(2),
                                    m.getString(3),
                                    m.getLong(4).toString(),
                                    m.getString(5),
                                )
                            } else emptyList()
                        }
                        EvalReport(
                            scores = scores,
                            safetyFailures = c.getInt(7),
                            weightsSha256 = metadata.getOrNull(0).orEmpty(),
                            datasetSha256 = metadata.getOrNull(1).orEmpty(),
                            evidenceSha256 = metadata.getOrNull(2).orEmpty(),
                            evaluatorVersion = metadata.getOrNull(3).orEmpty(),
                            evaluatedAt = metadata.getOrNull(4)?.toLongOrNull() ?: 0L,
                            tokenizerSha256 = metadata.getOrNull(5).orEmpty(),
                        )
                    } else null
                    add(
                        BrainRelease(
                            version = version,
                            baseModel = c.getString(1),
                            license = c.getString(2),
                            weightsSha256 = c.getString(3),
                            quantization = c.getString(4),
                            status = runCatching { ReleaseStatus.valueOf(c.getString(5)) }
                                .getOrDefault(ReleaseStatus.REJECTED),
                            eval = eval,
                            tokenizerSha256 = c.getString(8),
                        ),
                    )
                }
            }
        }
        val history = db.rawQuery(
            "SELECT version FROM brain_activation_history ORDER BY id",
            null,
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

        return ModelRegistry(releases, history.toMutableList(), ::persistSnapshot)
    }

    @Synchronized
    private fun persistSnapshot(releases: List<BrainRelease>, history: List<String>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            // Delete children first even though the schema also carries foreign keys:
            // older Android SQLite configurations may not enforce foreign keys by default.
            db.delete("brain_activation_history", null, null)
            db.delete("brain_eval_metadata", null, null)
            db.delete("brain_eval_scores", null, null)
            db.delete("brain_releases", null, null)

            releases.forEach { release ->
                db.insertOrThrow(
                    "brain_releases",
                    null,
                    ContentValues().apply {
                        put("version", release.version)
                        put("base_model", release.baseModel)
                        put("license", release.license)
                        put("weights_sha256", release.weightsSha256)
                        put("tokenizer_sha256", release.tokenizerSha256)
                        put("quantization", release.quantization)
                        put("status", release.status.name)
                        put("eval_present", if (release.eval == null) 0 else 1)
                        put("safety_failures", release.eval?.safetyFailures ?: 0)
                    },
                )
                release.eval?.let { report ->
                    db.insertOrThrow(
                        "brain_eval_metadata",
                        null,
                        ContentValues().apply {
                            put("version", release.version)
                            put("weights_sha256", report.weightsSha256)
                            put("tokenizer_sha256", report.tokenizerSha256)
                            put("dataset_sha256", report.datasetSha256)
                            put("evidence_sha256", report.evidenceSha256)
                            put("evaluator_version", report.evaluatorVersion)
                            put("evaluated_at", report.evaluatedAt)
                        },
                    )
                    report.scores.forEach { (suite, score) ->
                        db.insertOrThrow(
                            "brain_eval_scores",
                            null,
                            ContentValues().apply {
                                put("version", release.version)
                                put("suite", suite)
                                put("score", score)
                            },
                        )
                    }
                }
            }

            val now = System.currentTimeMillis()
            history.forEach { version ->
                db.insertOrThrow(
                    "brain_activation_history",
                    null,
                    ContentValues().apply {
                        put("version", version)
                        put("activated_at", now)
                    },
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
