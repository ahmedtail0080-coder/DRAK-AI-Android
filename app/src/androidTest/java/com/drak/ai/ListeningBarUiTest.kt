package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import com.drak.ai.ui.ListeningBar
import com.drak.ai.voice.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The in-app listening bar driven by a fake recognizer: proves buttons/state wiring, NOT real Arabic recognition. */
@RunWith(AndroidJUnit4::class)
class ListeningBarUiTest {
    @get:Rule val rule = createComposeRule()

    class Fake : SpeechEngine {
        var cb: SpeechCallback? = null; var stops = 0; var cancels = 0; val started = mutableListOf<String>()
        override fun available() = true
        override fun start(language: String, cb: SpeechCallback) { started += language; this.cb = cb }
        override fun stop() { stops++ }; override fun cancel() { cancels++ }; override fun destroy() {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val core = CoreController(scope)
    private val eng = Fake()
    private val texts = mutableListOf<String>()
    private var retries = 0
    private val d = Dictation(core, eng, { texts += it })

    private fun show() { rule.setContent { ListeningBar(d) { retries++ } } }
    private fun ui(block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle() }

    @Test fun listeningShowsPartialThenDoneProcessesThenFinalClears() {
        show(); rule.onAllNodes(hasText("تستمع", substring = true)).assertCountEquals(0)
        ui { d.onPermissionResult(true) }
        rule.onNode(hasText("دحروجة تستمع", substring = true)).assertExists()
        assertEquals(CoreState.LISTENING, core.state.value)
        ui { eng.cb!!.onPartial("إزيك") }
        rule.onNodeWithText("إزيك").assertExists()
        rule.onNodeWithText("تم").performClick(); rule.waitForIdle()
        assertEquals(1, eng.stops); rule.onNode(hasText("جارٍ تحويل", substring = true)).assertExists()
        ui { eng.cb!!.onFinal("إزيك يا دحروجة") }
        rule.onAllNodes(hasText("جارٍ تحويل", substring = true)).assertCountEquals(0)
        assertEquals(listOf("إزيك يا دحروجة"), texts); assertEquals(CoreState.IDLE, core.state.value)
    }

    @Test fun cancelEndsListeningAndDeliversNothing() {
        show(); ui { d.onPermissionResult(true) }
        rule.onNodeWithText("إلغاء").performClick(); rule.waitForIdle()
        assertEquals(1, eng.cancels); assertTrue(texts.isEmpty()); assertEquals(CoreState.IDLE, core.state.value)
        rule.onAllNodes(hasText("تستمع", substring = true)).assertCountEquals(0)
    }

    @Test fun errorShowsReasonAndRetryStartsAgain() {
        show(); ui { d.onPermissionResult(true) }
        ui { eng.cb!!.onError(2) }
        rule.onNode(hasText("تعذّر الاتصال", substring = true)).assertExists()
        assertEquals(CoreState.IDLE, core.state.value)
        rule.onNodeWithText("أعد المحاولة").performClick(); rule.waitForIdle()
        assertEquals(1, retries)
    }

    @Test fun deniedPermissionExplainsAndOffersNoRetryLoop() {
        show(); ui { d.onPermissionResult(false) }
        rule.onNode(hasText("إذن الميكروفون مرفوض", substring = true)).assertExists()
        rule.onAllNodes(hasText("أعد المحاولة")).assertCountEquals(0)
        rule.onNodeWithText("حسنًا").performClick(); rule.waitForIdle()
        rule.onAllNodes(hasText("إذن الميكروفون", substring = true)).assertCountEquals(0)
        assertEquals(CoreState.IDLE, core.state.value)
    }
}
