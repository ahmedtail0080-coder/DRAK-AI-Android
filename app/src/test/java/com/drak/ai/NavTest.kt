package com.drak.ai

import com.drak.ai.ui.Nav
import org.junit.Assert.*
import org.junit.Test

class NavTest {
    @Test fun everyPageIsReachableExactlyOnce() {
        val all = Nav.allPages()
        assertEquals((0..18).toList(), all.sorted())
        assertEquals(all.size, all.toSet().size)
    }
    @Test fun fiveSectionsAndLabelsForEveryPage() {
        assertEquals(5, Nav.sections.size)
        assertEquals(19, Nav.pageLabels.size)
        Nav.pageLabels.forEach { assertTrue(it.isNotBlank()) }
    }
    @Test fun sectionOfMatchesMembership() {
        Nav.sections.forEachIndexed { i, s -> s.pages.forEach { assertEquals(i, Nav.sectionOf(it)) } }
    }
    @Test fun chatIsInTheFirstSectionAndSettingsInTheLast() {
        assertEquals(0, Nav.sectionOf(MainActivity.TAB_CHAT)); assertEquals(4, Nav.sectionOf(MainActivity.TAB_SETTINGS))
    }
}
