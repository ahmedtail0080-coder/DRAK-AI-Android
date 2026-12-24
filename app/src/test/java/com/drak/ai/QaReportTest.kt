package com.drak.ai

import com.drak.ai.qa.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QaReportTest {
    private val dev = QaDevice("CPH1803", 27, "8.1.0", 2048, true)
    private fun rep(vararg c: QaCheck) = QaReport(dev, "0.2.0", "abc1234", 1L, c.toList(), mapOf("heapMb" to "40"))

    @Test fun countsAndFailureFlagIgnoreBlockedAndNotRun() {
        val r = rep(QaCheck("a", "x", "n", QaStatus.PASS, "ok"), QaCheck("b", "x", "n", QaStatus.BLOCKED, "no key"), QaCheck("c", "x", "n", QaStatus.NOT_RUN, "later"))
        assertFalse(r.hasFailures); assertEquals(1, r.count(QaStatus.BLOCKED))
        assertTrue(rep(QaCheck("d", "x", "n", QaStatus.FAIL, "bad")).hasFailures)
    }
    @Test fun jsonIsValidAndCarriesStatusesAndSummary() {
        val j = JSONObject(QaReportWriter.toJson(rep(QaCheck("a", "voice", "tts", QaStatus.BLOCKED, "no voice", 5, "install Arabic voice"))))
        assertEquals("BLOCKED", j.getJSONArray("checks").getJSONObject(0).getString("status"))
        assertEquals(1, j.getJSONObject("summary").getInt("BLOCKED")); assertEquals("abc1234", j.getString("commit"))
    }
    @Test fun secretsAreRedactedAndNewlinesFlattenedInEveryFormat() {
        val c = QaCheck("a", "x", "n", QaStatus.FAIL, "key sk-abcdefghijklmnopqrstuvwx\nsecond line")
        val r = rep(c)
        listOf(QaReportWriter.toJson(r), QaReportWriter.toText(r), QaReportWriter.toHtml(r)).forEach { assertFalse(it.contains("sk-abcdef")) }
        assertFalse(QaReportWriter.toText(r).lines().any { it.trim() == "second line" })
    }
    @Test fun htmlEscapes() {
        assertFalse(QaReportWriter.toHtml(rep(QaCheck("a", "x", "<script>", QaStatus.PASS, "d"))).contains("<script>"))
    }

    @Test fun environmentClassificationDoesNotMistakeCommonEmulatorsForRealPhones() {
        assertEquals(QaEnvironment.EMULATOR, QaEnvironmentClassifier.classify(
            "generic/sdk_gphone64_x86_64", "sdk_gphone64_x86_64", "sdk_gphone64_x86_64", "ranchu",
        ))
        assertEquals(QaEnvironment.EMULATOR, QaEnvironmentClassifier.classify(
            "unknown", "Android SDK built for x86", "google_sdk", "goldfish",
        ))
        assertEquals(QaEnvironment.REAL_DEVICE, QaEnvironmentClassifier.classify(
            "oppo/CPH1803/CPH1803:8.1.0/OPM1.171019.026/123:user/release-keys", "CPH1803", "CPH1803", "qcom",
        ))
        assertEquals(QaEnvironment.UNKNOWN, QaEnvironmentClassifier.classify(null, null, null, null))
    }

    @Test fun jsonMarksEnvironmentAndTargetMatchExplicitly() {
        val device = dev.copy(
            environment = QaEnvironment.REAL_DEVICE,
            manufacturer = "OPPO",
            brand = "OPPO",
            product = "CPH1803",
            matchesTarget = true,
        )
        val r = QaReport(device, "0.3.0", "abc1234", 2L, emptyList(), emptyMap())
        val j = JSONObject(QaReportWriter.toJson(r))
        assertEquals("REAL_DEVICE", j.getJSONObject("device").getString("environment"))
        assertTrue(j.getJSONObject("device").getBoolean("matchesTarget"))
        assertEquals("OPPO", j.getJSONObject("device").getString("manufacturer"))
    }
}
