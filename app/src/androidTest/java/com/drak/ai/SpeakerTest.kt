package com.drak.ai

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import com.drak.ai.voice.ReplySpeaker
import com.drak.ai.voice.SpeakerStatus
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Works whether or not the emulator image ships a TTS engine: it must never crash or leave the orb stuck. */
@RunWith(AndroidJUnit4::class)
class SpeakerTest {
    @Test fun speakerReportsRealStatusAndOrbReturnsToIdle() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val core = CoreController(scope)
        val sp = withContext(Dispatchers.Main) { ReplySpeaker(ctx, core) }
        withTimeout(30_000) { while (sp.status.value is SpeakerStatus.Starting) delay(100) }
        val st = sp.status.value
        Log.i("DRAK_PERF", "tts_status=$st")
        if (st is SpeakerStatus.Unavailable) {
            assertTrue(st.reason.isNotBlank())
            assertFalse("speak() must refuse when engine unavailable", sp.speak("مرحبا"))
        } else {
            assertTrue(sp.speak("مرحبا"))
            // A short utterance may finish before a polling loop observes SPEAKING. Observe briefly,
            // then stop deterministically and assert that the orb is never left stuck in SPEAKING.
            val sawSpeaking = withTimeoutOrNull(5_000) {
                while (core.state.value != CoreState.SPEAKING) delay(50)
                true
            } ?: false
            Log.i("DRAK_PERF", "tts_saw_speaking_state=$sawSpeaking")
            sp.stop()
            assertFalse("stop() must clear the speaking flag", sp.speaking.value)
            assertNotEquals(CoreState.SPEAKING, core.state.value)
        }
        sp.shutdown(); scope.cancel()
    }
}
