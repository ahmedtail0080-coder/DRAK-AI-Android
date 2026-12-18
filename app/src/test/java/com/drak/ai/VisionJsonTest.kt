package com.drak.ai

import com.drak.ai.ai.VisionJson
import com.drak.ai.model.ChatTurn
import com.drak.ai.model.ImagePart
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class VisionJsonTest {
    private val img = ImagePart("image/jpeg", "QUJD")

    @Test fun textOnlyTurnsEncodeAsBefore() {
        val t = ChatTurn("user", "hi")
        assertEquals("hi", VisionJson.openAi(t)); assertEquals("hi", VisionJson.anthropic(t)); assertEquals(1, VisionJson.gemini(t).length())
    }

    @Test fun openAiShape() {
        val a = VisionJson.openAi(ChatTurn("user", "q", listOf(img))) as JSONArray
        assertEquals("text", a.getJSONObject(0).getString("type")); assertEquals("data:image/jpeg;base64,QUJD", a.getJSONObject(1).getJSONObject("image_url").getString("url"))
    }

    @Test fun anthropicShape() {
        val a = VisionJson.anthropic(ChatTurn("user", "q", listOf(img))) as JSONArray
        val s = a.getJSONObject(0).getJSONObject("source"); assertEquals("image", a.getJSONObject(0).getString("type")); assertEquals("base64", s.getString("type")); assertEquals("image/jpeg", s.getString("media_type")); assertEquals("QUJD", s.getString("data"))
        assertEquals("text", a.getJSONObject(1).getString("type"))
    }

    @Test fun geminiShape() {
        val a = VisionJson.gemini(ChatTurn("user", "q", listOf(img)))
        assertEquals("q", a.getJSONObject(0).getString("text")); assertEquals("QUJD", a.getJSONObject(1).getJSONObject("inline_data").getString("data"))
    }
}
