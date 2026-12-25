package com.drak.ai

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.drak.ai.ui.Nav

/** Opens a screen through the real 5-section navigation. The argument is the screen's old tab title (kept so earlier tests read the same). */
private val legacyTitles = listOf("الغرفة", "DRAK", "النماذج", "المهام", "الأدوات", "الذاكرة", "الأمان", "الإعدادات", "المشاريع", "GitHub", "الاستهلاك", "الاجتماعات", "المحادثات", "المشروعات", "الخطط", "الملفات", "التشخيص", "MCP", "الرؤية")

fun ComposeTestRule.openPage(legacyTitle: String) {
    val id = legacyTitles.indexOf(legacyTitle).also { require(it >= 0) { "unknown page $legacyTitle" } }
    val sec = Nav.sections[Nav.sectionOf(id)]
    onAllNodesWithText(sec.title)[0].performScrollTo().performClick(); waitForIdle()
    if (sec.pages.first() != id) { onAllNodesWithText(Nav.label(id))[0].performScrollTo().performClick(); waitForIdle() }
}

/** The meeting room is the second page of the "الاجتماعات" section. */
fun ComposeTestRule.openRoom() {
    val sec = Nav.sections[Nav.sectionOf(MainActivity.TAB_ROOM)]
    onAllNodesWithText(sec.title)[0].performScrollTo().performClick(); waitForIdle()
    onAllNodesWithText(Nav.label(MainActivity.TAB_ROOM))[0].performScrollTo().performClick(); waitForIdle()
}
