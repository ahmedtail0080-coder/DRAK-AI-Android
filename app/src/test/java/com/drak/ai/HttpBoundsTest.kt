package com.drak.ai

import com.drak.ai.ai.AiException
import com.drak.ai.net.Http
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class HttpBoundsTest {
    @Test fun smallBodyIsRead() { assertEquals(5, Http.readBounded(Buffer().writeUtf8("hello"), 100).size) }
    @Test fun exactLimitIsAccepted() { assertEquals(100, Http.readBounded(Buffer().write(ByteArray(100)), 100).size) }
    @Test fun oversizedBodyIsRejectedNotBuffered() {
        val e = try { Http.readBounded(Buffer().write(ByteArray(10_000)), 100); null } catch (e: AiException) { e }
        assertNotNull(e)
    }
}
