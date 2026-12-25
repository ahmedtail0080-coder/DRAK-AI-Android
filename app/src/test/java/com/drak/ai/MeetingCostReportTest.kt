package com.drak.ai

import com.drak.ai.usage.*
import org.junit.Assert.*
import org.junit.Test

class MeetingCostReportTest {
    private fun rec(i: Int, provider: String, key: String, status: String = "OK", inTok: Long? = 1, outTok: Long? = 1, micro: Long? = null, basis: CostBasis = CostBasis.UNAVAILABLE, meeting: String? = "7") =
        UsageRecord(i.toLong(), "m7|$key|u$i", 0, 1, provider, provider, "OPENAI", "m", null, meeting, null, status, inTok, outTok, null, null,
            if (micro != null) "USD" else null, micro, basis, "t", null)

    @Test fun unknownCostAndMissingUsageAreNeverShownAsZero() {
        val rows = listOf(rec(1, "a", "plan"), rec(2, "b", "r1:b", inTok = null, outTok = null), rec(3, "a", "r1:a", micro = 2_000_000, basis = CostBasis.COMPUTED))
        val c = MeetingCostReport.build(rows, "7")
        assertEquals(3, c.total.requests); assertEquals(1, c.total.usageNotProvided); assertEquals(2, c.total.unknownCost)
        assertEquals(mapOf("USD" to 2_000_000L), c.total.costByCurrency)
    }

    @Test fun filtersByMeetingAndSplitsByParticipantAndRound() {
        val rows = listOf(rec(1, "a", "plan"), rec(2, "b", "r1:b"), rec(3, "a", "sum:a", status = "FAILED"), rec(4, "a", "plan", meeting = "8"))
        val c = MeetingCostReport.build(rows, "7")
        assertEquals(3, c.total.requests); assertEquals(1, c.total.failed)
        assertEquals(listOf("a", "b"), c.perParticipant.map { it.label })
        assertEquals(setOf("التخطيط", "جولة 1", "الخلاصة"), c.perRound.map { it.label }.toSet())
    }

    @Test fun localRequestsAreFreeNotUnknown() {
        val c = MeetingCostReport.build(listOf(rec(1, "a", "plan", basis = CostBasis.LOCAL_FREE)), "7")
        assertEquals(0, c.total.unknownCost); assertEquals(1, c.total.localRequests)
    }
}
