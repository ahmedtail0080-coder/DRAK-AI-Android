package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import com.drak.ai.ui.MessageBody
import com.drak.ai.ui.openMessageLink
import java.util.concurrent.atomic.AtomicReference
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.core.DrakApp
import com.drak.ai.ui.MeetingViewModel
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real MainActivity on the emulator, no provider/key configured: proves send rules and screen wiring, NOT real model answers. */
@RunWith(AndroidJUnit4::class)
class ChatFlowUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DrakApp
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun cleanup() { app.container.setPersona(true); scenario?.close() }

    private fun launch(): MeetingViewModel {
        app.container.setPersona(true)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        var vm: MeetingViewModel? = null
        scenario!!.onActivity { vm = ViewModelProvider(it)[MeetingViewModel::class.java] }
        return vm!!
    }
    private fun input() = rule.onNode(hasSetTextAction())
    private fun send() = rule.onNode(hasText("إرسال") and hasClickAction())

    @Test fun blankAndDuplicateSendsAreRejectedAndFailedTextIsKept() {
        val vm = launch() // no provider => starts on the settings page, the chat is not composed, so nothing consumes failedText
        assertFalse(vm.ask("auto", "   "))
        assertTrue("first send is accepted", vm.ask("auto", "مرحبا"))
        assertFalse("second immediate send is a duplicate", vm.ask("auto", "مرحبا"))
        rule.waitUntil(20_000) { vm.failedText.value == "مرحبا" } // no provider: the text is kept for the user, not lost
    }

    @Test fun chatShowsMicSendAndAdvancedOptionsAreHiddenByDefault() {
        launch(); rule.openPage("DRAK")
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("🎤")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("صورة").assertExists().assertHasClickAction()
        rule.onNodeWithText("كاميرا").assertExists().assertHasClickAction()
        rule.onNodeWithText("إملاء صوتي").assertExists().assertHasClickAction()
        rule.onNodeWithText("محادثة صوتية").assertExists().assertHasClickAction()
        send().assertIsNotEnabled() // empty message cannot be sent
        rule.onAllNodes(hasText("جرّب الصوت")).assertCountEquals(0) // advanced controls are collapsed
        rule.onNodeWithText("خيارات ▼").performClick()
        rule.onNodeWithText("🔈 جرّب الصوت").assertExists()
    }

    @Test fun typingEnablesSendAndItStaysVisibleWithTheKeyboard() {
        launch(); rule.openPage("DRAK")
        // Prove navigation really opened Dahrooga chat before interacting with the editor.
        rule.onNodeWithTag("drak-root-page-${MainActivity.TAB_CHAT}").assertExists()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("drak-chat-composer").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("اكتب رسالة لدحروجة…").assertExists()
        val editorNode = rule.onNodeWithTag("drak-chat-composer")
        val editorBounds = editorNode.fetchSemanticsNode().boundsInRoot
        val rootBounds = rule.onRoot().fetchSemanticsNode().boundsInRoot
        android.util.Log.i("DRAK_TEST", "before IME: editorBounds=$editorBounds rootBounds=$rootBounds")
        editorNode.assertExists().performClick()
        rule.waitForIdle()
        val pageAfterTap = (0..19).firstOrNull { page ->
            rule.onAllNodesWithTag("drak-root-page-$page").fetchSemanticsNodes().isNotEmpty()
        }
        android.util.Log.i("DRAK_TEST", "after composer tap: activePage=$pageAfterTap expected=${MainActivity.TAB_CHAT}")
        org.junit.Assert.assertEquals("Tapping the Dahrooga composer must not navigate away from chat", MainActivity.TAB_CHAT, pageAfterTap)
        // Opening the Android IME resizes the activity asynchronously; verify this exact editor remains editable.
        val imeDeadline = android.os.SystemClock.elapsedRealtime() + 5_000
        var editorCount = 0
        while (editorCount != 1 && android.os.SystemClock.elapsedRealtime() < imeDeadline) {
            rule.waitForIdle()
            editorCount = rule.onAllNodesWithTag("drak-chat-composer").fetchSemanticsNodes().size
            if (editorCount != 1) Thread.sleep(40)
        }
        if (editorCount != 1) {
            val activePage = (0..19).firstOrNull { page -> rule.onAllNodesWithTag("drak-root-page-$page").fetchSemanticsNodes().isNotEmpty() }
            android.util.Log.e("DRAK_TEST", "activePage=$activePage expected=${MainActivity.TAB_CHAT}")
            val tree = runCatching { rule.onRoot().printToString(maxDepth = 18) }.getOrDefault("unavailable")
            android.util.Log.e("DRAK_TEST", "Dahrooga composer missing after IME resize; tagNodes=$editorCount\\n$tree")
        }
        org.junit.Assert.assertEquals("Dahrooga chat composer must remain in the Compose tree after opening the keyboard", 1, editorCount)
        rule.onNodeWithTag("drak-chat-composer").performTextInput("إزيك")
        send().assertIsEnabled().assertIsDisplayed()
    }

    @Test fun failedTextComesBackIntoTheInputBox() {
        val vm = launch(); rule.openPage("DRAK")
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.runOnUiThread { vm.failedText.value = "رسالة فشلت" }
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("رسالة فشلت")).fetchSemanticsNodes().isNotEmpty() }
        assertNull(vm.failedText.value)
    }

    @Test fun dahroogaStaysInTheMeetingRoomAndRefreshExplainsItIsLocal() {
        val vm = launch(); rule.openRoom()
        rule.waitUntil(10_000) { rule.onAllNodes(hasContentDescription("دحروجة:", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("تحديث المشاركين").assertExists().performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("تم تحديث قائمة المشاركين", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("بدء الاجتماع").assertExists().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("drak-meeting-composer").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("drak-meeting-attach-image").assertExists().assertHasClickAction()
        rule.onNodeWithTag("drak-meeting-attach-document").assertExists().assertHasClickAction()
        rule.onAllNodes(hasText("صوت الاجتماع يحتاج", substring = true)).assertCountEquals(if (vm.meetingVoiceAvailable) 0 else 1)
    }

    @Test fun diagnosticsButtonsGiveVisibleResults() {
        launch(); rule.openPage("التشخيص")
        rule.onNodeWithText("تحديث التقرير").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("تم إنشاء التقرير من جديد", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("التحقق من تحديث التطبيق").performScrollTo().performClick()
        // result is either a real answer or an honest "could not check" (the CI runner may have no route to GitHub); never silence
        rule.waitUntil(30_000) {
            listOf("تعذّر التحقق", "أنت على أحدث إصدار", "يوجد إصدار أحدث").any { rule.onAllNodes(hasText(it, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun userMessageCopyButtonCopiesTheFullQuestionToAndroidClipboard() {
        val vm = launch()
        rule.openPage("DRAK")
        val question = "سؤال المستخدم الأصلي كاملًا للنسخ"
        val answer = "رد دحروجة المقابل"
        scenario!!.onActivity {
            vm.agent.localExchange(question, answer)
            vm.bump()
        }
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasText(question, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithTag("drak-copy-message").assertCountEquals(2)
        rule.onAllNodesWithTag("drak-copy-message")[0].performClick()
        var copied: String? = null
        scenario!!.onActivity { activity ->
            val clipboard = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            copied = clipboard.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()
        }
        assertEquals(question, copied)
    }

    @Test fun assistantMessageCopyButtonCopiesTheFullMessageToAndroidClipboard() {
        val vm = launch()
        rule.openPage("DRAK")
        val expected = "رد دحروجة كامل للاختبار مع الرابط https://example.com/page"
        scenario!!.onActivity {
            vm.agent.localExchange("اكتب ردًا للاختبار", expected)
            vm.bump()
        }
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasText(expected, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithTag("drak-copy-message").assertCountEquals(2)
        rule.onAllNodesWithTag("drak-copy-message")[1].performClick()
        var copied: String? = null
        scenario!!.onActivity { activity ->
            val clipboard = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            copied = clipboard.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()
        }
        assertEquals(expected, copied)
    }


    private fun launchMessageForLinkTest(
        text: String,
        onOpen: (String) -> Unit,
        onLayout: ((TextLayoutResult) -> Unit)? = null
    ) {
        app.container.setPersona(true)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario!!.onActivity { activity ->
            activity.setContent {
                MessageBody(
                    text = text,
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    onOpenLink = onOpen,
                    onTextLayout = onLayout
                )
            }
        }
        rule.waitForIdle()
    }

    @Test fun markdownHttpsLinkExposesAnAccessibleActionAndOpensTheExactSafeUrl() {
        val opened = AtomicReference<String?>(null)
        launchMessageForLinkTest("[موقع دراك](https://example.com/help)", opened::set)

        rule.onNodeWithText("موقع دراك", substring = true)
            .assertExists()
            .assertHasClickAction()
            .performClick()

        assertEquals("https://example.com/help", opened.get())
    }

    @Test fun tappingTheVisibleLinkRangeOpensTheLink() {
        val opened = AtomicReference<String?>(null)
        val textLayout = AtomicReference<TextLayoutResult?>(null)
        launchMessageForLinkTest(
            "ابدأ [هنا](https://example.com/help) ثم اقرأ",
            opened::set,
            textLayout::set
        )

        val message = rule.onNodeWithText("ابدأ هنا ثم اقرأ", substring = true)
        message.assertExists()
        val layout = requireNotNull(textLayout.get()) { "Text layout was not reported" }
        // Visible text offsets: "ابدأ " is five UTF-16 characters; offset 6 lies inside "هنا".
        val linkCharacter = layout.getBoundingBox(6).center
        message.performTouchInput { click(Offset(linkCharacter.x, linkCharacter.y)) }

        assertEquals("https://example.com/help", opened.get())
    }

    @Test fun nonHttpTextDoesNotInvokeTheLinkHandler() {
        val opened = AtomicReference<String?>(null)
        launchMessageForLinkTest("javascript:alert(1)", opened::set)

        rule.onNodeWithText("javascript:alert(1)")
            .assertExists()
            .performClick()

        assertNull(opened.get())
    }

    private class RecordingLinkContext(base: Context) : ContextWrapper(base) {
        var started: Intent? = null
        override fun startActivity(intent: Intent) { started = intent }
    }

    @Test fun validLinkUsesAndroidViewChooser() {
        val context = RecordingLinkContext(InstrumentationRegistry.getInstrumentation().targetContext)
        openMessageLink(context, "https://example.com/help")

        val chooser = context.started
        assertEquals(Intent.ACTION_CHOOSER, chooser?.action)
        @Suppress("DEPRECATION")
        val viewIntent = chooser?.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertEquals(Intent.ACTION_VIEW, viewIntent?.action)
        assertEquals(Uri.parse("https://example.com/help"), viewIntent?.data)
    }

    @Test fun unsafeSchemeDoesNotLaunchAnAndroidIntent() {
        val context = RecordingLinkContext(InstrumentationRegistry.getInstrumentation().targetContext)
        openMessageLink(context, "javascript:alert(1)")
        assertNull(context.started)
    }

}
