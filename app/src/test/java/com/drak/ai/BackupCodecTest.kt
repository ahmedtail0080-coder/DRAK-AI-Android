package com.drak.ai

import com.drak.ai.data.*
import com.drak.ai.brain.BrainRelease
import com.drak.ai.brain.EvalReport
import com.drak.ai.brain.REQUIRED_SUITES
import com.drak.ai.brain.ReleaseStatus
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackupCodecTest {
    private val snap = BackupSnapshot(
        settings = mapOf("perf.mode" to "lite", "favorites" to "a,b"),
        memories = listOf(MemoryItem(1, "preference", "يحب القهوة ☕", 10)),
        notes = listOf(Note(1, "عنوان", "نص \"مقتبس\"\nسطرين", 20)),
        tasks = listOf(TaskItem(1, "مهمة", 99L, false, 30), TaskItem(2, "بدون موعد", null, true, 31)),
        meetings = listOf(BackupMeeting("موضوع", 40, listOf(BackupMessage(1, "ChatGPT", "hi", "heard hi", false, 41), BackupMessage(2, "النظام", "x", null, true, 42)))),
        chat = listOf(ChatRow("user", "سؤال", 50)),
        lessons = listOf(
            BackupLesson(
                com.drak.ai.learning.Lesson(
                    "lesson-1", "الخصوصية", "لا تحفظ مفاتيح API داخل الذاكرة",
                    com.drak.ai.learning.LessonRights.USER, "manual review", false,
                    com.drak.ai.learning.LessonStage.APPROVED, null, listOf("pass:independent-check"),
                ),
                60L,
            ),
        ),
        brainRegistry = BackupBrainRegistry(
            releases = listOf(
                BrainRelease(
                    version = "0.1.0",
                    baseModel = "drak-from-scratch",
                    license = "CC-BY-4.0; https://researchdata.se/en/catalogue/dataset/2024-145/1",
                    weightsSha256 = "a".repeat(64),
                    quantization = "none",
                    status = ReleaseStatus.ACTIVE,
                    eval = EvalReport(
                        scores = REQUIRED_SUITES.associateWith { 0.8 },
                        safetyFailures = 0,
                        weightsSha256 = "a".repeat(64),
                        datasetSha256 = "b".repeat(64),
                        evidenceSha256 = "c".repeat(64),
                        evaluatorVersion = "drak-human-review-v1",
                        evaluatedAt = 1798400000000L,
                    ),
                ),
            ),
            activationHistory = listOf("0.1.0"),
        ),
    )

    @Test fun roundTripPreservesEverything() {
        val back = BackupCodec.decode(BackupCodec.encode(snap, now = 1))
        assertEquals(snap.settings, back.settings)
        assertEquals(snap.memories.map { it.content to it.kind }, back.memories.map { it.content to it.kind })
        assertEquals(snap.notes.map { it.body }, back.notes.map { it.body })
        assertEquals(snap.tasks.map { Triple(it.title, it.dueAt, it.done) }, back.tasks.map { Triple(it.title, it.dueAt, it.done) })
        assertEquals(snap.meetings, back.meetings)
        assertEquals(snap.chat, back.chat)
        assertEquals(snap.lessons, back.lessons)
        assertEquals(snap.brainRegistry, back.brainRegistry)
    }

    @Test fun tamperingIsDetected() {
        val enc = JSONObject(BackupCodec.encode(snap))
        enc.put("payload", enc.getString("payload").replace("hi", "HACKED"))
        val e = runCatching { BackupCodec.decode(enc.toString()) }.exceptionOrNull()
        assertTrue(e is BackupException)
    }

    @Test fun garbageAndWrongFormatAreRejected() {
        assertTrue(runCatching { BackupCodec.decode("not json") }.exceptionOrNull() is BackupException)
        assertTrue(runCatching { BackupCodec.decode("""{"format":"other","version":1}""") }.exceptionOrNull() is BackupException)
        val future = JSONObject(BackupCodec.encode(snap)).put("version", 99).toString()
        assertTrue(runCatching { BackupCodec.decode(future) }.exceptionOrNull() is BackupException)
    }

    @Test fun backupNeverContainsKeysEvenIfSettingsLookLikeKeys() {
        // The snapshot type has no key field and KeyStore lives outside the DB; the file must not mention api keys.
        val encoded = BackupCodec.encode(snap)
        assertFalse(encoded.contains("sk-"))
        assertTrue(encoded.contains("weightsSha256"))
        assertFalse(encoded.contains("modelState"))
        assertFalse(encoded.contains("apiToken"))
    }
}

class BackupStructuredCodecTest {
    private fun snap() = BackupSnapshot(emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), listOf(
        BackupStructured(
            MeetingRecord(7, "n", "g", "c", 5, 6, 7, MeetingStatus.COMPLETED, "a", 3, 10, 9_000_000, "USD", false, true, null, "{\"x\":1}", 2, null),
            listOf(MeetingMemberRow(7, "a", "a", "m", "COORDINATOR", "DONE", 0, 1, 2, null)),
            listOf(CallRow(7, "plan", 0, "PLAN", "a", CallStatus.COMPLETED, "m7|plan", 1, 2, "خطة", null)),
            listOf(BackupMessage(1, "A", "نص", null, false, 3)),
            listOf(com.drak.ai.usage.UsageRecord(0, "m7|plan|u", 1, 2, "a", "A", "OPENAI", "m", null, "7", null, "OK", 5, 6, null, null, null, null, com.drak.ai.usage.CostBasis.UNAVAILABLE, "t", "PRICE_UNAVAILABLE")),
        ),
    ))

    @Test fun structuredMeetingsRoundTripWithUnknownCostStayingNull() {
        val back = BackupCodec.decode(BackupCodec.encode(snap(), now = 1)).structured.single()
        assertEquals("خطة", back.calls.single().output); assertEquals(CallStatus.COMPLETED, back.calls.single().status)
        assertEquals(9_000_000L, back.meeting.budgetMicro); assertFalse(back.meeting.objections); assertEquals("{\"x\":1}", back.meeting.summaryJson)
        assertNull("unknown cost must stay unknown, not become 0", back.usage.single().costMicro); assertEquals(5L, back.usage.single().inputTokens)
    }

    @Test fun backupContainsNoKeyMaterialAndTamperingIsDetected() {
        val enc = BackupCodec.encode(snap(), now = 1)
        assertFalse(enc.contains("api_key", ignoreCase = true)); assertFalse(enc.contains("sk-"))
        val root = org.json.JSONObject(enc); root.put("payload", root.getString("payload").replace("خطة", "ملعوب"))
        assertTrue(runCatching { BackupCodec.decode(root.toString()) }.exceptionOrNull() is BackupException)
    }

    @Test fun version1BackupsStillRestore() {
        val v1 = org.json.JSONObject(BackupCodec.encode(snap(), now = 1))
        val payload = org.json.JSONObject(v1.getString("payload")); payload.remove("structured"); payload.remove("lessons")
        val p = payload.toString(); v1.put("version", 1).put("payload", p).put("sha256", BackupCodec.sha256(p))
        val decoded = BackupCodec.decode(v1.toString())
        assertTrue(decoded.structured.isEmpty())
        assertNull("v1-v3 backup does not claim to contain lessons", decoded.lessons)
    }

    @Test fun legacyVersionThreeBackupWithoutLessonsRemainsReadable() {
        val root = org.json.JSONObject(BackupCodec.encode(snap(), now = 1))
        val payload = org.json.JSONObject(root.getString("payload")).apply { remove("lessons") }.toString()
        root.put("version", 3).put("payload", payload).put("sha256", BackupCodec.sha256(payload))
        val decoded = BackupCodec.decode(root.toString())
        assertNull(decoded.lessons)
        assertEquals("older structured data remains readable", 1, decoded.structured.size)
    }
}


class BrainBackupCodecTest {
    @Test fun brainRegistryEvaluationMetadataRoundTripsWithoutModelWeights() {
        val digest = "a".repeat(64)
        val release = com.drak.ai.brain.BrainRelease(
            version = "0.3.0",
            baseModel = "drak-transformer-from-scratch",
            license = "CC-BY-4.0",
            weightsSha256 = digest,
            quantization = "none",
            status = com.drak.ai.brain.ReleaseStatus.ACTIVE,
            eval = com.drak.ai.brain.EvalReport(
                scores = com.drak.ai.brain.REQUIRED_SUITES.associateWith { 0.8 },
                weightsSha256 = digest,
                datasetSha256 = "b".repeat(64),
                evidenceSha256 = "c".repeat(64),
                evaluatorVersion = "drak-human-review-v1",
                evaluatedAt = 1798400000000L,
            ),
        )
        val snapshot = BackupSnapshot(
            settings = emptyMap(),
            memories = emptyList(),
            notes = emptyList(),
            tasks = emptyList(),
            meetings = emptyList(),
            chat = emptyList(),
            brainRegistry = BackupBrainRegistry(listOf(release), listOf("0.3.0")),
        )

        val encoded = BackupCodec.encode(snapshot, now = 7L)
        val decoded = BackupCodec.decode(encoded)

        assertEquals(release, decoded.brainRegistry!!.releases.single())
        assertEquals(listOf("0.3.0"), decoded.brainRegistry.activationHistory)
        assertFalse(encoded.contains("modelState"))
        assertFalse(encoded.contains("weightsBytes"))
    }

    @Test fun legacyBackupWithoutBrainRegistryRemainsAbsent() {
        val snapshot = BackupSnapshot(
            settings = emptyMap(),
            memories = emptyList(),
            notes = emptyList(),
            tasks = emptyList(),
            meetings = emptyList(),
            chat = emptyList(),
        )
        assertNull(BackupCodec.decode(BackupCodec.encode(snapshot)).brainRegistry)
    }
}
