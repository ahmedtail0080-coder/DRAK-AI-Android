package com.drak.ai.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatMessageActionsUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun linkTapCallsOpenHandlerAndCopyButtonCopiesWholeMessage() {
        val fullText = "راجع الرابط https://example.com/help ثم ارجع للمحادثة."
        var openedUrl: String? = null
        rule.setContent {
            Column {
                ChatMessageBody(
                    text = "[مركز المساعدة](https://example.com/help)",
                    color = Color.White,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    linkColor = Color.Cyan,
                    modifier = Modifier.testTag("chat-link-body"),
                    onOpenUrl = { openedUrl = it }
                )
                ChatCopyButton(fullText, "chat-copy-button")
            }
        }
        rule.onNodeWithTag("chat-link-body").performClick()
        assertEquals("https://example.com/help", openedUrl)

        rule.onNodeWithTag("chat-copy-button").performClick()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var copiedText: String? = null
        // ClipboardManager creates a Handler on API 27; read it on the main Looper,
        // after the queued copy action has completed.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            copiedText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        }
        assertEquals(fullText, copiedText)
    }
}
