package com.drak.ai

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.drak.ai.ui.Nav

/** Opens a screen through the real 5-section navigation. The argument is the screen's old tab title (kept so earlier tests read the same). */
private val legacyPage = mapOf("DRAK" to MainActivity.TAB_CHAT, "الإعدادات" to MainActivity.TAB_SETTINGS, "الرؤية" to MainActivity.TAB_VISION, "المهام" to MainActivity.TAB_TASKS)

fun ComposeTestRule.openPage(legacyTitle: String) {
    val id = legacyPage.getValue(legacyTitle)
    val sec = Nav.sections[Nav.sectionOf(id)]
    onAllNodesWithText(sec.title)[0].performScrollTo().performClick(); waitForIdle()
    if (sec.pages.first() != id) { onAllNodesWithText(Nav.label(id))[0].performScrollTo().performClick(); waitForIdle() }
}
