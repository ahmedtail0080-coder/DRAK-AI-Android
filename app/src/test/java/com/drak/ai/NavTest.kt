package com.drak.ai

import com.drak.ai.ui.Nav
import org.junit.Assert.*
import org.junit.Test

class NavTest {
    @Test fun everyPageIsReachableExactlyOnce() {
        val all = Nav.allPages()
        assertEquals((0..19).toList(), all.sorted())
        assertEquals(all.size, all.toSet().size)
    }
    @Test fun fiveSectionsAndLabelsForEveryPage() {
        assertEquals(5, Nav.sections.size)
        assertEquals(20, Nav.pageLabels.size)
        Nav.pageLabels.forEach { assertTrue(it.isNotBlank()) }
    }
    @Test fun sectionOfMatchesMembership() {
        Nav.sections.forEachIndexed { i, s -> s.pages.forEach { assertEquals(i, Nav.sectionOf(it)) } }
    }
    @Test fun chatIsInTheFirstSectionAndSettingsInTheLast() {
        assertEquals(0, Nav.sectionOf(MainActivity.TAB_CHAT)); assertEquals(4, Nav.sectionOf(MainActivity.TAB_SETTINGS))
    }
}

class HomeStatusTest {
    @org.junit.Test fun everyCoreStateHasAHomeState() {
        com.drak.ai.orb.CoreState.values().forEach { com.drak.ai.ui.HomeStatus.of(it) }
        org.junit.Assert.assertEquals(com.drak.ai.ui.HomeState.OFFLINE, com.drak.ai.ui.HomeStatus.of(com.drak.ai.orb.CoreState.OFFLINE))
        org.junit.Assert.assertEquals(com.drak.ai.ui.HomeState.MEETING, com.drak.ai.ui.HomeStatus.of(com.drak.ai.orb.CoreState.MEETING))
        org.junit.Assert.assertEquals(com.drak.ai.ui.HomeState.READY, com.drak.ai.ui.HomeStatus.of(com.drak.ai.orb.CoreState.IDLE))
    }
    @org.junit.Test fun barsStayInRangeAndAreFlatWhenIdle() {
        val idle = com.drak.ai.ui.HomeStatus.bars(21, 0.9f, false, 1f)
        org.junit.Assert.assertTrue(idle.all { it <= 0.21f })
        val live = com.drak.ai.ui.HomeStatus.bars(21, 1f, true, 2f)
        org.junit.Assert.assertTrue(live.all { it in 0.08f..1f }); org.junit.Assert.assertEquals(21, live.size)
    }
}
