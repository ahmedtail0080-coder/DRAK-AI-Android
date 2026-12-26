package com.drak.ai

import android.speech.tts.TextToSpeech
import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import com.drak.ai.voice.Dictation
import com.drak.ai.voice.ListenPhase
import com.drak.ai.voice.SpeechCallback
import com.drak.ai.voice.SpeechEngine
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

    // ---------- Tests 1 and 3: microphone permission and in-app recognizer ----------
    class FakeSpeech(var isAvailable: Boolean = true) : SpeechEngine {
        var cb: SpeechCallback? = null
        val started = mutableListOf<String>(); var stops = 0; var cancels = 0; var destroys = 0; var failStart: Exception? = null
        override fun available() = isAvailable
        override fun start(language: String, cb: SpeechCallback) { failStart?.let { throw it }; started += language; this.cb = cb }
        override fun stop() { stops++ }
        override fun cancel() { cancels++ }
        override fun destroy() { destroys++ }
    }
    private class DictRig(avail: Boolean = true) {
        val core = CoreController(TestScope())
        val eng = FakeSpeech(avail); val texts = mutableListOf<String>(); val logs = mutableListOf<String>()
        val d = Dictation(core, eng, { texts += it }, { logs += it })
        val state get() = core.state.value
        val ui get() = d.ui.value
    }

    @Test fun deniedMicrophoneNeverListensAndTextStaysAvailable() {
        val r = DictRig(); r.d.onPermissionResult(false)
        assertTrue(r.eng.started.isEmpty()); assertEquals(CoreState.IDLE, r.state); assertEquals(ListenPhase.IDLE, r.ui.phase)
        assertEquals(Dictation.DENIED, r.ui.message)
        assertTrue(Dictation.DENIED.contains("مرفوض") && Dictation.DENIED.contains("الكتابة")); assertEquals(1, r.logs.size)
    }
    @Test fun grantingLaterWorksTheUsualWay() {
        val r = DictRig(); r.d.onPermissionResult(false); r.d.onPermissionResult(true)
        assertEquals(listOf("ar-EG"), r.eng.started); assertEquals(CoreState.LISTENING, r.state); assertEquals(ListenPhase.LISTENING, r.ui.phase)
        r.eng.cb!!.onFinal("مرحبا"); assertEquals(listOf("مرحبا"), r.texts); assertEquals(CoreState.IDLE, r.state); assertEquals(ListenPhase.IDLE, r.ui.phase)
    }
    @Test fun partialResultsAreShownThenFinalIsDeliveredOnlyToTheInputNotSent() {
        val r = DictRig(); r.d.onPermissionResult(true)
        r.eng.cb!!.onPartial("إزيك"); assertEquals("إزيك", r.ui.partial); assertTrue(r.texts.isEmpty())
        r.eng.cb!!.onFinal("إزيك يا دحروجة"); assertEquals(listOf("إزيك يا دحروجة"), r.texts)
    }
    @Test fun missingRecognizerExplainsInArabicAndNeverListens() {
        val r = DictRig(avail = false); r.d.onPermissionResult(true)
        assertEquals(CoreState.IDLE, r.state); assertEquals(Dictation.NO_RECOGNIZER, r.ui.message); assertTrue(r.eng.started.isEmpty())
        assertTrue(Dictation.NO_RECOGNIZER.contains("غير متاح") && Dictation.NO_RECOGNIZER.contains("الكتابة"))
    }
    @Test fun startFailureDoesNotLeaveListening() {
        val r = DictRig(); r.eng.failStart = SecurityException("blocked"); r.d.onPermissionResult(true)
        assertEquals(CoreState.IDLE, r.state); assertEquals(Dictation.NO_RECOGNIZER, r.ui.message); assertEquals(ListenPhase.IDLE, r.ui.phase)
    }
    @Test fun userCancelReturnsToIdleWithoutInventedText() {
        val r = DictRig(); r.d.onPermissionResult(true); r.d.cancel()
        assertEquals(1, r.eng.cancels); assertEquals(CoreState.IDLE, r.state); assertEquals(ListenPhase.IDLE, r.ui.phase); assertTrue(r.texts.isEmpty())
        r.eng.cb!!.onFinal("نص متأخر"); r.eng.cb!!.onPartial("متأخر") // late callbacks of the cancelled session
        assertTrue(r.texts.isEmpty()); assertEquals(ListenPhase.IDLE, r.ui.phase); assertEquals(CoreState.IDLE, r.state)
    }
    @Test fun retryAfterCancelStartsAFreshSession() {
        val r = DictRig(); r.d.onPermissionResult(true); r.d.cancel(); r.d.onPermissionResult(true)
        assertEquals(2, r.eng.started.size); assertEquals(CoreState.LISTENING, r.state)
        r.eng.cb!!.onFinal("تاني"); assertEquals(listOf("تاني"), r.texts)
    }
    @Test fun stopMovesToProcessingThenFinalClears() {
        val r = DictRig(); r.d.onPermissionResult(true); r.d.stop()
        assertEquals(1, r.eng.stops); assertEquals(ListenPhase.PROCESSING, r.ui.phase)
        r.eng.cb!!.onFinal("تمام"); assertEquals(ListenPhase.IDLE, r.ui.phase); assertEquals(CoreState.IDLE, r.state)
    }
    @Test fun blankOrMissingResultIsNotTurnedIntoText() {
        val r = DictRig(); r.d.onPermissionResult(true); r.eng.cb!!.onFinal("  ")
        assertTrue(r.texts.isEmpty()); assertEquals(Dictation.HEARD_NOTHING, r.ui.message); assertEquals(CoreState.IDLE, r.state)
        r.d.onPermissionResult(true); r.eng.cb!!.onFinal(null); assertTrue(r.texts.isEmpty())
    }
    @Test fun recognizerErrorsEndListeningWithAnArabicReason() {
        for (code in listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 14)) {
            val r = DictRig(); r.d.onPermissionResult(true); r.eng.cb!!.onError(code)
            assertEquals("code $code", CoreState.IDLE, r.state); assertEquals(ListenPhase.IDLE, r.ui.phase)
            assertTrue("code $code", !r.ui.message.isNullOrBlank()); assertTrue(r.texts.isEmpty())
        }
    }
    @Test fun egyptianArabicUnavailableFallsBackToGenericArabicOnce() {
        val r = DictRig(); r.d.onPermissionResult(true); r.eng.cb!!.onError(13)
        assertEquals(listOf("ar-EG", "ar"), r.eng.started); assertEquals(CoreState.LISTENING, r.state); assertEquals("ar", r.ui.language)
        r.eng.cb!!.onError(13) // generic Arabic also unavailable: stop, say so
        assertEquals(CoreState.IDLE, r.state); assertEquals(Dictation.messageFor(13), r.ui.message); assertEquals(2, r.eng.started.size)
    }
    @Test fun secondTapWhileListeningDoesNotStartAnotherSession() {
        val r = DictRig(); r.d.onPermissionResult(true); r.d.onPermissionResult(true)
        assertEquals(1, r.eng.started.size)
    }
    @Test fun dictationDoesNotClearAnotherSourcesState() {
        val r = DictRig(); r.core.begin("agent", CoreState.THINKING)
        r.d.onPermissionResult(true); assertEquals(CoreState.LISTENING, r.state); r.d.cancel()
        assertEquals(CoreState.THINKING, r.state)
    }
    @Test fun shutdownDestroysTheEngineAndClearsState() {
        val r = DictRig(); r.d.onPermissionResult(true); r.d.shutdown()
        assertEquals(1, r.eng.destroys); assertEquals(CoreState.IDLE, r.state); assertEquals(ListenPhase.IDLE, r.ui.phase)
    }

    // ---------- refresh after the user installs Arabic voice data (device screen -> back to the app) ----------
    @Test fun refreshReprobesAfterVoiceDataIsInstalled() {
        var installed = false
        val engines = mutableListOf<FakeEngine>()
        val speaker = ReplySpeaker(CoreController(TestScope())) { onInit, _ ->
            FakeEngine { l -> if (installed && l.language == "ar") COUNTRY else NOT_SUPPORTED }.also { engines += it; onInit(OK) }
        }
        assertTrue(speaker.status.value is SpeakerStatus.Unavailable)
        assertTrue(speaker.voiceNote.value.contains("إعادة فحص الصوت"))   // tells the user exactly what to do next
        installed = true
        speaker.refresh()
        assertEquals(SpeakerStatus.Ready, speaker.status.value)
        assertEquals(1, engines[0].shutdowns)                              // the old engine was released
        val before = engines.size
        speaker.refresh()                                                   // ready engine is never torn down
        assertEquals(before, engines.size)
    }
}
