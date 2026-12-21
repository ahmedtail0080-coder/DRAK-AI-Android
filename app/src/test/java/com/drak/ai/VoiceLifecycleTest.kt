package com.drak.ai

import android.speech.tts.TextToSpeech
import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import com.drak.ai.voice.Dictation
import com.drak.ai.voice.ReplySpeaker
import com.drak.ai.voice.SpeakerStatus
import com.drak.ai.voice.TtsEngine
import com.drak.ai.voice.TtsEvents
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

/** JVM tests with a fake engine: they prove DRAK's own state handling, not the quality or behaviour of a real TTS/STT engine. */
class VoiceLifecycleTest {
    private val OK = TextToSpeech.SUCCESS
    private val MISSING = TextToSpeech.LANG_MISSING_DATA
    private val NOT_SUPPORTED = TextToSpeech.LANG_NOT_SUPPORTED
    private val AVAILABLE = TextToSpeech.LANG_AVAILABLE
    private val COUNTRY = TextToSpeech.LANG_COUNTRY_AVAILABLE

    class FakeEngine(val answers: (Locale) -> Int) : TtsEngine {
        val languagesTried = mutableListOf<Locale>()
        val spoken = mutableListOf<Pair<String, String>>()
        var stops = 0; var shutdowns = 0; var accept = true
        override fun setLanguage(locale: Locale): Int { languagesTried += locale; return answers(locale) }
        override fun setRateAndPitch(rate: Float, pitch: Float) {}
        override fun speak(text: String, volume: Float, id: String): Boolean { spoken += text to id; return accept }
        override fun stop() { stops++ }
        override fun shutdown() { shutdowns++ }
    }

    class Rig(initCode: Int = TextToSpeech.SUCCESS, answers: (Locale) -> Int) {
        val scope = TestScope()
        val core = CoreController(scope)
        val engine = FakeEngine(answers)
        lateinit var events: TtsEvents
        val speaker = ReplySpeaker(core) { onInit, ev -> events = ev; engine.also { onInit(initCode) } } // init may even fire synchronously
        val lastId get() = engine.spoken.last().second
    }

    private fun egypt(l: Locale) = if (l.country == "EG") TextToSpeech.LANG_COUNTRY_AVAILABLE else TextToSpeech.LANG_AVAILABLE

    // ---------- Test 2: Arabic voice availability ----------
    @Test fun egyptianVoicePresent() {
        val r = Rig { l -> if (l.language == "ar") COUNTRY else NOT_SUPPORTED }
        assertEquals(SpeakerStatus.Ready, r.speaker.status.value)
        assertTrue(r.speaker.voiceNote.value.contains("مصري") && !r.speaker.voiceNote.value.contains("غير مصري"))
    }
    @Test fun genericArabicIsNeverCalledEgyptian() {
        // engine knows Arabic but has no Egyptian data: ar-EG -> missing data, ar -> available
        val r = Rig { l -> if (l.country == "EG") MISSING else if (l.language == "ar") AVAILABLE else NOT_SUPPORTED }
        assertEquals(SpeakerStatus.Ready, r.speaker.status.value)
        assertTrue(r.speaker.voiceNote.value.contains("غير مصري"))
    }
    @Test fun languageOnlyMatchForEgyptianLocaleIsStillGenericArabic() {
        // LANG_AVAILABLE for ar-EG means only the language matched, not the Egyptian variant
        val r = Rig { l -> if (l.language == "ar") AVAILABLE else NOT_SUPPORTED }
        assertEquals(SpeakerStatus.Ready, r.speaker.status.value)
        assertTrue(r.speaker.voiceNote.value.contains("غير مصري"))
    }
    @Test fun noArabicVoiceMeansTextOnlyAndNothingIsSentToAnotherLanguageVoice() {
        val r = Rig { _ -> MISSING }
        val st = r.speaker.status.value
        assertTrue(st is SpeakerStatus.Unavailable && st.reason.isNotBlank())
        assertTrue(r.speaker.voiceNote.value.contains("لا يوجد صوت عربي"))
        assertFalse(r.speaker.speak("مرحبا"))
        assertTrue(r.engine.spoken.isEmpty())
        // the engine was never switched to the device's default (non-Arabic) language
        assertTrue(r.engine.languagesTried.all { it.language == "ar" })
        assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun engineInitFailureIsReportedAndSafe() {
        val r = Rig(TextToSpeech.ERROR) { OK }
        assertTrue(r.speaker.status.value is SpeakerStatus.Unavailable)
        assertTrue(r.speaker.voiceNote.value.contains("لا يوجد محرك"))
        assertFalse(r.speaker.speak("مرحبا"))
        r.speaker.stop(); r.speaker.shutdown() // must not throw
    }
    @Test fun engineThatThrowsOnCreationDoesNotCrash() {
        val core = CoreController(TestScope())
        val sp = ReplySpeaker(core) { _, _ -> throw IllegalStateException("no tts service") }
        assertTrue(sp.status.value is SpeakerStatus.Unavailable)
        assertFalse(sp.speak("مرحبا")); sp.stop(); sp.shutdown()
        assertEquals(CoreState.IDLE, core.state.value)
    }
    @Test fun incompleteVoiceDataDoesNotCrash() {
        val r = Rig { l -> if (l.country == "EG") NOT_SUPPORTED else MISSING }
        assertTrue(r.speaker.status.value is SpeakerStatus.Unavailable)
    }

    // ---------- Test 4: stopping while speaking ----------
    private fun ready() = Rig { egypt(it) }

    @Test fun speakingStateFollowsRealEngineStartNotTheSpeakCall() {
        val r = ready()
        assertTrue(r.speaker.speak("أهلا"))
        assertFalse("queued but not started", r.speaker.speaking.value)
        assertNotEquals(CoreState.SPEAKING, r.core.state.value)
        r.events.onStart(r.lastId)
        assertTrue(r.speaker.speaking.value); assertEquals(CoreState.SPEAKING, r.core.state.value)
        r.events.onDone(r.lastId)
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun stopInterruptsEngineAndClearsEverything() {
        val r = ready(); r.speaker.speak("جملة طويلة"); r.events.onStart(r.lastId); r.events.onRange(r.lastId)
        r.speaker.stop()
        assertEquals(1, r.engine.stops)
        assertFalse(r.speaker.speaking.value)
        assertEquals(CoreState.IDLE, r.core.state.value)
        assertFalse(r.core.levelReal.value)
    }
    @Test fun lateCallbacksAfterStopCannotBringSpeakingBack() {
        val r = ready(); r.speaker.speak("جملة"); val old = r.lastId; r.events.onStart(old)
        r.speaker.stop()
        r.events.onStart(old); r.events.onRange(old); // callbacks that were already in flight
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
        r.events.onStop(old); r.events.onDone(old); r.events.onError(old)
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun oldUtteranceEndingDoesNotCutOffTheNewOne() {
        val r = ready(); r.speaker.speak("الأولى"); val first = r.lastId; r.events.onStart(first)
        r.speaker.speak("الثانية"); val second = r.lastId
        assertNotEquals(first, second)
        r.events.onStop(first)   // the flush of the first arrives after the second was requested
        r.events.onStart(second)
        r.events.onDone(first)   // even later
        assertTrue("new speech must stay active", r.speaker.speaking.value)
        assertEquals(CoreState.SPEAKING, r.core.state.value)
        r.events.onDone(second)
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun stopThenNewSpeechIsIndependent() {
        val r = ready(); r.speaker.speak("أ"); val a = r.lastId; r.events.onStart(a); r.speaker.stop()
        r.speaker.speak("ب"); val b = r.lastId; r.events.onStart(b)
        r.events.onStop(a)
        assertTrue(r.speaker.speaking.value); assertEquals(CoreState.SPEAKING, r.core.state.value)
    }
    @Test fun engineErrorDoesNotLeaveSpeaking() {
        val r = ready(); r.speaker.speak("أ"); r.events.onStart(r.lastId); r.events.onError(r.lastId)
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun rejectedUtteranceLeavesNoState() {
        val r = ready(); r.engine.accept = false
        assertFalse(r.speaker.speak("أ"))
        r.events.onStart(r.lastId)
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun wordBoundaryOnlyCountsWhileSpeaking() {
        val r = ready(); r.events.onRange("drak-0")
        assertFalse(r.core.levelReal.value)
        r.speaker.speak("أ"); r.events.onStart(r.lastId); r.events.onRange(r.lastId)
        assertTrue(r.core.levelReal.value)
    }
    @Test fun wordBoundaryOfTheCurrentUtteranceMovesTheMouth() {
        val r = ready(); r.speaker.speak("أ"); val id = r.lastId; r.events.onStart(id)
        assertFalse(r.core.levelReal.value)
        r.events.onRange(id)
        assertTrue(r.core.levelReal.value); assertEquals(1f, r.core.level.value, 0f)
    }
    @Test fun wordBoundaryOfAnOldUtteranceIsIgnoredWhileANewOneIsActive() {
        val r = ready(); r.speaker.speak("A"); val a = r.lastId; r.events.onStart(a)
        r.speaker.speak("B"); val b = r.lastId
        r.events.onRange(a)   // old utterance, new one already requested (not started yet)
        assertFalse(r.core.levelReal.value); assertEquals(0f, r.core.level.value, 0f)
        r.events.onStart(b)
        r.events.onRange(a)   // still old after B started
        assertFalse(r.core.levelReal.value); assertEquals(0f, r.core.level.value, 0f)
        assertTrue(r.speaker.speaking.value); assertEquals(CoreState.SPEAKING, r.core.state.value)
        r.events.onRange(b)   // the correct one works
        assertTrue(r.core.levelReal.value); assertEquals(1f, r.core.level.value, 0f)
        r.events.onRange(null) // an event without an id is never trusted
        assertTrue(r.speaker.speaking.value)
    }
    @Test fun wordBoundaryAfterStopOrEndIsIgnored() {
        val r = ready(); r.speaker.speak("A"); val a = r.lastId; r.events.onStart(a)
        r.speaker.stop()
        r.events.onRange(a)
        assertFalse(r.core.levelReal.value); assertEquals(0f, r.core.level.value, 0f)
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
        r.speaker.speak("B"); val b = r.lastId; r.events.onStart(b); r.events.onDone(b)
        r.events.onRange(b) // after natural end
        assertFalse(r.core.levelReal.value); assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun shutdownCleansStateAndReleasesTheEngine() {
        val r = ready(); r.speaker.speak("أ"); r.events.onStart(r.lastId)
        r.speaker.shutdown()
        assertEquals(1, r.engine.shutdowns)
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
        assertFalse(r.speaker.speak("بعد الإغلاق"))
        r.events.onStart("drak-0") // late callback after shutdown
        assertFalse(r.speaker.speaking.value); assertEquals(CoreState.IDLE, r.core.state.value)
        r.speaker.shutdown() // idempotent
    }

    // ---------- Tests 1 and 3: microphone permission and recognizer ----------
    private class DictRig(var launchError: Exception? = null) {
        val core = CoreController(TestScope())
        var launches = 0; val notes = mutableListOf<String>(); val logs = mutableListOf<String>()
        val d = Dictation(core, { launches++; launchError?.let { throw it } }, { notes += it }, { logs += it })
    }

    @Test fun deniedMicrophoneNeverListensAndTextStaysAvailable() {
        val r = DictRig()
        r.d.onPermissionResult(false)
        assertEquals(0, r.launches)
        assertEquals(CoreState.IDLE, r.core.state.value)
        assertEquals(listOf(Dictation.DENIED), r.notes)
        assertTrue(Dictation.DENIED.contains("مرفوض") && Dictation.DENIED.contains("الكتابة"))
        assertEquals(1, r.logs.size)
    }
    @Test fun grantingLaterWorksTheUsualWay() {
        val r = DictRig()
        r.d.onPermissionResult(false)
        r.d.onPermissionResult(true)
        assertEquals(1, r.launches); assertEquals(CoreState.LISTENING, r.core.state.value)
        assertEquals("مرحبا", r.d.onRecognizerResult(listOf("مرحبا", "بدائل")))
        assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun missingRecognizerRestoresStateAndExplainsInArabic() {
        val r = DictRig(launchError = RuntimeException("ActivityNotFoundException stand-in: no recognizer"))
        r.d.onPermissionResult(true)
        assertEquals(CoreState.IDLE, r.core.state.value)
        assertEquals(listOf(Dictation.NO_RECOGNIZER), r.notes)
        assertTrue(Dictation.NO_RECOGNIZER.contains("غير متاح") && Dictation.NO_RECOGNIZER.contains("الكتابة"))
    }
    @Test fun anyLaunchFailureDoesNotLeaveListening() {
        val r = DictRig(launchError = SecurityException("blocked"))
        r.d.onPermissionResult(true)
        assertEquals(CoreState.IDLE, r.core.state.value); assertEquals(1, r.notes.size)
    }
    @Test fun userCancelReturnsToIdleWithoutInventedText() {
        val r = DictRig(); r.d.onPermissionResult(true)
        assertEquals(CoreState.LISTENING, r.core.state.value)
        assertNull(r.d.onRecognizerResult(null))
        assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun emptyOrBlankRecognitionIsNotTurnedIntoText() {
        val r = DictRig(); r.d.onPermissionResult(true)
        assertNull(r.d.onRecognizerResult(emptyList())); assertEquals(CoreState.IDLE, r.core.state.value)
        r.d.onPermissionResult(true); assertNull(r.d.onRecognizerResult(listOf("  ")))
        assertEquals(CoreState.IDLE, r.core.state.value)
    }
    @Test fun dictationDoesNotClearAnotherSourcesState() {
        val r = DictRig(); r.core.begin("agent", CoreState.THINKING)
        r.d.onPermissionResult(true); r.d.onRecognizerResult(null)
        assertEquals(CoreState.THINKING, r.core.state.value)
    }
}
