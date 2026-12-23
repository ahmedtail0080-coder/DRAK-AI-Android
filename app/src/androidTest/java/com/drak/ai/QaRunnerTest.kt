package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.qa.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real DRAK Device QA Bridge inside the app on an emulator. Emulator results are NOT OPPO A3s results; this proves the tool itself works and never FAILs on a healthy build. */
@RunWith(AndroidJUnit4::class)
class QaRunnerTest {
    @Test fun runnerProducesAValidReportWithoutFailures() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val r = QaRunner.run(ctx)
        val bad = r.checks.filter { it.status == QaStatus.FAIL }
        android.util.Log.i("DRAK_TEST", "QA: pass=${r.count(QaStatus.PASS)} fail=${r.count(QaStatus.FAIL)} blocked=${r.count(QaStatus.BLOCKED)} notRun=${r.count(QaStatus.NOT_RUN)} :: " + r.checks.joinToString("; ") { "${it.id}=${it.status}" })
        assertTrue("QA failures: " + bad.joinToString { "${it.id}: ${it.detail}" }, bad.isEmpty())
        assertTrue(r.count(QaStatus.PASS) >= 8)
        assertTrue(r.checks.any { it.id == "ui.clicks" && it.status == QaStatus.NOT_RUN })     // honest: clicks are not run by this tool
        val j = JSONObject(QaReportWriter.toJson(r)); assertEquals(r.checks.size, j.getJSONArray("checks").length())
        assertTrue(r.device.sdk >= 27)
    }
}
