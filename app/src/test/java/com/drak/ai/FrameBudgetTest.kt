package com.drak.ai

import com.drak.ai.screen.FrameBudget
import org.junit.Assert.*
import org.junit.Test

class FrameBudgetTest {
    @Test fun lowRamIsSmallerAndEven() {
        val low = FrameBudget.plan(720, 1520, true); val normal = FrameBudget.plan(720, 1520, false)
        assertTrue(maxOf(low.width, low.height) <= 640); assertTrue(maxOf(normal.width, normal.height) <= 960)
        assertTrue(low.worstCaseBytes < normal.worstCaseBytes)
        assertEquals(0, low.width % 2); assertEquals(0, low.height % 2)
        assertTrue(low.maxImages <= 3)
    }
    @Test fun tinyAndOddSizesStayValid() {
        val p = FrameBudget.plan(1, 3, true); assertTrue(p.width >= 2 && p.height >= 2)
    }
}
