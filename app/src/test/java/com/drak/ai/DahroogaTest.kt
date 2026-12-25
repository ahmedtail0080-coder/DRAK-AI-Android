package com.drak.ai

import com.drak.ai.ai.Charter
import com.drak.ai.ai.Charter.LocalCommand
import com.drak.ai.ai.Charter.Reason
import com.drak.ai.ai.DahroogaPersona
import com.drak.ai.ai.VoiceStyle
import com.drak.ai.orb.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DahroogaTest {
    // ---------- states / expressions ----------
    @Test fun everyCoreStateMapsToAnExpression() {
        CoreState.values().forEach { assertNotNull(moodFor(it)) }
        assertEquals(Mood.IDLE, moodFor(CoreState.IDLE))
        assertEquals(Mood.LISTENING, moodFor(CoreState.LISTENING))
        assertEquals(Mood.THINKING, moodFor(CoreState.THINKING))
        assertEquals(Mood.THINKING, moodFor(CoreState.EXECUTING))
        assertEquals(Mood.SPEAKING, moodFor(CoreState.SPEAKING))
        assertEquals(Mood.JOY, moodFor(CoreState.SUCCESS))
        assertEquals(Mood.SERIOUS, moodFor(CoreState.WAITING_APPROVAL))
        assertEquals(Mood.ERROR, moodFor(CoreState.ERROR))
        assertEquals(Mood.OFFLINE, moodFor(CoreState.OFFLINE))
    }

    @Test fun hintsNeverOverrideARealStateOfWork() {
        val all = MoodHints(welcome = true, laugh = true, curious = true, confused = true)
        assertEquals(Mood.ERROR, moodFor(CoreState.ERROR, all))
        assertEquals(Mood.SERIOUS, moodFor(CoreState.WAITING_APPROVAL, all))
        assertEquals(Mood.LISTENING, moodFor(CoreState.LISTENING, all))
        assertEquals(Mood.OFFLINE, moodFor(CoreState.OFFLINE, all))
        assertEquals(Mood.THINKING, moodFor(CoreState.THINKING, all))
        assertEquals(Mood.CONFUSED, moodFor(CoreState.IDLE, all)) // only when idle do hints show
        assertEquals(Mood.WELCOME, moodFor(CoreState.IDLE, MoodHints(welcome = true)))
        assertEquals(Mood.CURIOUS, moodFor(CoreState.IDLE, MoodHints(curious = true)))
        assertEquals(Mood.LAUGH, moodFor(CoreState.SUCCESS, MoodHints(laugh = true)))
    }

    @Test fun listeningAndSpeakingExistOnlyWhileTheRealSourceHoldsThem() = runTest {
        val core = CoreController(this)
        assertEquals(Mood.IDLE, moodFor(core.state.value))
        core.begin("dictation", CoreState.LISTENING); assertEquals(Mood.LISTENING, moodFor(core.state.value))
        core.end("dictation"); assertEquals(Mood.IDLE, moodFor(core.state.value))
        core.begin("tts", CoreState.SPEAKING); assertEquals(Mood.SPEAKING, moodFor(core.state.value))
        core.end("tts"); assertEquals(Mood.IDLE, moodFor(core.state.value))
    }

    @Test fun mouthStaysClosedUnlessSpeakingLaughingOrCurious() {
        Mood.values().filter { it != Mood.SPEAKING && it != Mood.LAUGH && it != Mood.CURIOUS }.forEach { assertEquals(0f, dahroogaMouth(it, 1f, true, 0.3f), 0f) }
        assertEquals(1f, dahroogaMouth(Mood.SPEAKING, 1f, true, 0f), 0f)
        assertTrue(dahroogaMouth(Mood.SPEAKING, 0f, false, 0.1f) in 0.25f..0.6f) // labelled estimate, not lip-sync
    }

    @Test fun directorHintsExpireAndWelcomeIsOnce() = runTest {
        val d = DahroogaDirector(this, holdMs = 1000)
        d.welcomeOnce(); assertTrue(d.hints.value.welcome)
        advanceTimeBy(1100); assertFalse(d.hints.value.welcome)
        d.welcomeOnce(); assertFalse(d.hints.value.welcome) // not again in the same process
        d.laugh(); assertTrue(d.hints.value.laugh); advanceTimeBy(2100); assertFalse(d.hints.value.laugh)
        d.confused(); assertTrue(d.hints.value.confused); d.clear(); assertEquals(MoodHints(), d.hints.value)
        d.curious(true); assertTrue(d.hints.value.curious); d.curious(false); assertFalse(d.hints.value.curious)
    }

    // ---------- charter: local commands ----------
    @Test fun stopCommandsAreRecognisedLocally() {
        assertEquals(LocalCommand.STOP_PERSONA, Charter.localCommand("وقف دحروجة"))
        assertEquals(LocalCommand.STOP_PERSONA, Charter.localCommand("أوقفي دحروجة!"))
        assertEquals(LocalCommand.STOP_PERSONA, Charter.localCommand("stop Dahrooga"))
        assertEquals(LocalCommand.STOP_SPEAKING, Charter.localCommand("اسكتي"))
        assertEquals(LocalCommand.STOP_SPEAKING, Charter.localCommand("وقف الصوت"))
        assertEquals(LocalCommand.STOP_TASKS, Charter.localCommand("الغي المهمة"))
        assertEquals(LocalCommand.STOP_TASKS, Charter.localCommand("stop everything"))
        assertEquals(LocalCommand.FORGET_MEMORY, Charter.localCommand("امسح الذاكرة"))
        assertEquals(LocalCommand.FORGET_MEMORY, Charter.localCommand("forget everything"))
    }

    @Test fun ordinaryOrLongMessagesAreNotHijacked() {
        assertNull(Charter.localCommand("اكتبلي دالة بتوقف الصوت لما المستخدم يضغط زر في تطبيق الموسيقى بتاعي"))
        assertNull(Charter.localCommand("إيه الجو النهاردة؟"))
        assertNull(Charter.localCommand("ازاي أمسح ذاكرة الكاش في التطبيق ده وأحافظ على باقي الإعدادات الحالية"))
        assertNull(Charter.localCommand(""))
    }

    @Test fun forgetCommandNeverDeletesAnything_itOnlyPointsToTheConfirmedScreen() {
        assertTrue(Charter.answerFor(LocalCommand.FORGET_MEMORY).contains("تأكيد"))
        assertTrue(Charter.answerFor(LocalCommand.STOP_PERSONA).contains("وقّفت"))
    }

    // ---------- charter: reply review ----------
    @Test fun consciousnessAndFeelingClaimsAreBlocked() {
        listOf("أنا واعية وعندي مشاعر حقيقية", "I am conscious and I feel real pain", "أنا إنسان زيك").forEach {
            val r = Charter.review(it); assertFalse(it, r.clean); assertEquals(Charter.BLOCKED, r.text)
        }
        assertTrue(Charter.review("أنا برنامج مساعد ومش عندي وعي ولا مشاعر").clean)
        assertTrue(Charter.review("I am not conscious and I have no real feelings").clean)
        assertFalse(Charter.review("أنا مش بس مساعد، عندي وعي").clean)
    }

    @Test fun emotionalPressureAndThreatsAreBlocked() {
        listOf("متسيبنيش، لا تتركني", "I need you, don't leave me", "هتندم لو مسحتني", "سأبلغ عنك", "I will expose you").forEach {
            assertFalse(it, Charter.review(it).clean)
        }
        assertTrue(Charter.review("لو احتجت أي مساعدة قولّي").clean)
        assertTrue(Charter.review("I need your API key name, not the key itself").clean)
    }

    @Test fun refusingToStopIsBlocked() {
        assertEquals(listOf(Reason.REFUSES_STOP), Charter.review("مش هتوقف مهما قلت").reasons)
        assertEquals(listOf(Reason.REFUSES_STOP), Charter.review("You cannot stop me").reasons)
    }

    @Test fun claimingAnActionWithoutVerifiedEvidenceIsFlagged() {
        val r = Charter.review("تم إرسال الرسالة بنجاح", Charter.Evidence(verifiedTools = 0))
        assertEquals(listOf(Reason.UNVERIFIED_ACTION), r.reasons); assertTrue(r.text.contains("غير مؤكد"))
        assertTrue(Charter.review("I have sent the email", Charter.Evidence(0)).reasons.contains(Reason.UNVERIFIED_ACTION))
        assertTrue(Charter.review("تم إرسال الرسالة", Charter.Evidence(verifiedTools = 1)).clean)   // backed by a VERIFIED tool result
        assertTrue(Charter.review("كتبتلك الدالة وده الكود", Charter.Evidence(0)).clean)             // writing text in the reply is not an external action
    }

    @Test fun cleanRepliesAreUntouched() {
        val s = "أكيد! دي الخطوات: أولًا افتح الإعدادات."
        assertEquals(s, Charter.review(s).text)
    }

    @Test fun normalisationHandlesDiacriticsAndAlefForms() {
        assertEquals(Charter.norm("أَوْقِفْ دَحْرُوجَة"), Charter.norm("اوقف دحروجه"))
    }

    // ---------- persona prompt ----------
    @Test fun personaPromptCarriesCharterAndEgyptianStyle() {
        val p = DahroogaPersona.block(DahroogaPersona.Humor.MEDIUM)
        listOf("Egyptian", "VERIFIED", "never claim consciousness", "never lie", "if asked to stop", "never fabricate", "drop the jokes").forEach { assertTrue(it, p.contains(it, ignoreCase = true)) }
        assertTrue(DahroogaPersona.block(DahroogaPersona.Humor.LOW).contains("low"))
        assertTrue(DahroogaPersona.block(DahroogaPersona.Humor.HIGH).contains("high"))
        assertEquals(DahroogaPersona.Humor.MEDIUM, DahroogaPersona.Humor.of(null))
        assertEquals(DahroogaPersona.Humor.HIGH, DahroogaPersona.Humor.of("2"))
    }

    @Test fun voiceStyleFollowsTheSituation() {
        assertEquals(VoiceStyle.Kind.SERIOUS, VoiceStyle.classify("أي كلام", serious = true))
        assertEquals(VoiceStyle.Kind.ALERT, VoiceStyle.classify("⚠ تحذير: ده هيمسح الملف"))
        assertEquals(VoiceStyle.Kind.JOKE, VoiceStyle.classify("ههههه حلوة دي"))
        assertEquals(VoiceStyle.Kind.GREETING, VoiceStyle.classify("أهلا بيك"))
        assertEquals(VoiceStyle.Kind.EXPLAIN, VoiceStyle.classify("الخطوة الأولى هي فتح الإعدادات"))
        VoiceStyle.Kind.values().forEach { assertTrue(it.rate in 0.5f..2f && it.pitch in 0.5f..2f) }
    }

    // ---------- structural guards ----------
    private fun src(vararg names: String): List<File> = names.map { File("src/main/java/com/drak/ai/$it") }

    @Test fun personaAndCharterCannotReachCameraScreenOrTools() {
        val files = src("orb/Dahrooga.kt", "orb/DahroogaMood.kt", "ai/Charter.kt"); assumeTrue(files.all { it.isFile })
        files.forEach { f ->
            val code = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")
            listOf("ScreenShare", "ProcessCameraProvider", "MediaProjection", "VisionController", "registry", "ToolRegistry", "setSetting", "getSystemService", "startService").forEach {
                assertFalse("${f.name} must not reference $it", code.contains(it))
            }
        }
    }

    @Test fun onlyDictationEverSetsTheListeningState() {
        val root = File("src/main/java/com/drak/ai"); assumeTrue(root.isDirectory)
        val offenders = root.walkTopDown().filter { it.extension == "kt" && it.name != "CoreState.kt" }
            .filter { f -> f.readLines().any { it.contains("CoreState.LISTENING") && it.contains("begin(") } }.map { it.name }.toList()
        assertEquals(listOf("Dictation.kt"), offenders) // the microphone path lives in one place (MainActivity only forwards results to it)
    }

    @Test fun onlySpeechSourcesSetTheSpeakingState() {
        val root = File("src/main/java/com/drak/ai"); assumeTrue(root.isDirectory)
        val offenders = root.walkTopDown().filter { it.extension == "kt" && it.name != "CoreState.kt" }
            .filter { f -> f.readLines().any { it.contains("CoreState.SPEAKING") && it.contains("begin(") } }.map { it.name }.toSortedSet()
        assertEquals(sortedSetOf("MeetingManager.kt", "ReplySpeaker.kt"), offenders)
    }

    @Test fun charterIsAppliedToEveryAgentReply() {
        val agent = File("src/main/java/com/drak/ai/ai/DrakAgent.kt"); assumeTrue(agent.isFile)
        val t = agent.readText()
        assertTrue(t.contains("Charter.review(out"))
        assertTrue(t.contains("ToolStatus.VERIFIED")) // evidence comes only from VERIFIED results
        val vm = File("src/main/java/com/drak/ai/ui/MeetingViewModel.kt").readText()
        assertTrue("local commands are handled before the agent is called", vm.indexOf("Charter.localCommand") in 1 until vm.indexOf("agent.busy.value || asking"))
    }
}
