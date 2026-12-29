package com.drak.ai

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.ui.MessageBody
import com.drak.ai.ui.openMessageLink
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageLinkUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun cleanup() { scenario?.close() }

    private fun launchMessage(text: String, onOpen: (String) -> Unit) {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario!!.onActivity { activity ->
            activity.setContent {
                MessageBody(
                    text = text,
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    onOpenLink = onOpen
                )
            }
        }
        rule.waitForIdle()
    }

    @Test fun markdownHttpsLinkIsClickableAndPassesTheExactSafeUrl() {
        val opened = AtomicReference<String?>(null)
        launchMessage("افتح [موقع دراك](https://example.com/help)", opened::set)

        rule.onNodeWithText("موقع دراك")
            .assertExists()
            .assertHasClickAction()
            .performClick()

        assertEquals("https://example.com/help", opened.get())
    }

    @Test fun nonHttpTextDoesNotInvokeTheLinkHandler() {
        val opened = AtomicReference<String?>(null)
        launchMessage("javascript:alert(1)", opened::set)

        rule.onNodeWithText("javascript:alert(1)")
            .assertExists()
            .performClick()

        assertNull(opened.get())
    }

    private class RecordingContext(base: Context) : ContextWrapper(base) {
        var started: Intent? = null
        override fun startActivity(intent: Intent) { started = intent }
    }

    @Test fun validLinkUsesAndroidViewChooser() {
        val context = RecordingContext(InstrumentationRegistry.getInstrumentation().targetContext)
        openMessageLink(context, "https://example.com/help")

        val chooser = context.started
        assertEquals(Intent.ACTION_CHOOSER, chooser?.action)
        val viewIntent = chooser?.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertEquals(Intent.ACTION_VIEW, viewIntent?.action)
        assertEquals(Uri.parse("https://example.com/help"), viewIntent?.data)
    }

    @Test fun unsafeSchemeDoesNotLaunchAnAndroidIntent() {
        val context = RecordingContext(InstrumentationRegistry.getInstrumentation().targetContext)
        openMessageLink(context, "javascript:alert(1)")
        assertNull(context.started)
    }
}
