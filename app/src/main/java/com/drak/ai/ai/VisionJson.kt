package com.drak.ai.ai

import com.drak.ai.model.ChatTurn
import org.json.JSONArray
import org.json.JSONObject

/** Provider-specific encodings of a turn that may carry images. A turn without images encodes exactly as before. */
object VisionJson {
    fun openAi(t: ChatTurn): Any = if (t.images.isEmpty()) t.content else JSONArray().apply {
        put(JSONObject().put("type", "text").put("text", t.content))
        t.images.forEach { put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:${it.mime};base64,${it.base64}"))) }
    }

    fun anthropic(t: ChatTurn): Any = if (t.images.isEmpty()) t.content else JSONArray().apply {
        t.images.forEach { put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", it.mime).put("data", it.base64))) }
        put(JSONObject().put("type", "text").put("text", t.content))
    }

    fun gemini(t: ChatTurn): JSONArray = JSONArray().apply {
        put(JSONObject().put("text", t.content))
        t.images.forEach { put(JSONObject().put("inline_data", JSONObject().put("mime_type", it.mime).put("data", it.base64))) }
    }
}
