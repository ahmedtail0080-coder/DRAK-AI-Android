package com.drak.ai.usage

import org.json.JSONObject

/** One adapter per vendor: responses are NOT interchangeable. Missing data stays null; nothing is invented. */
object UsageParsers {
    private fun JSONObject.long(k: String): Long? = if (has(k) && !isNull(k)) optLong(k, -1).takeIf { it >= 0 } else null

    fun openAi(root: JSONObject): UsageSample {
        val u = root.optJSONObject("usage") ?: return missing("openai: response has no usage block")
        val cached = u.optJSONObject("prompt_tokens_details")?.long("cached_tokens")
        val sample = UsageSample(u.long("prompt_tokens"), u.long("completion_tokens"), cached, null, "openai.usage")
        return if (sample.available) sample else missing("openai: usage block had no token counts")
    }

    fun anthropic(root: JSONObject): UsageSample {
        val u = root.optJSONObject("usage") ?: return missing("anthropic: response has no usage block")
        val read = u.long("cache_read_input_tokens"); val create = u.long("cache_creation_input_tokens")
        // input_tokens excludes cache reads/creation for Anthropic; they are reported separately.
        val sample = UsageSample(u.long("input_tokens"), u.long("output_tokens"), read, null, "anthropic.usage" + if (create != null && create > 0) "(+cache_creation $create not priced)" else "")
        return if (sample.available) sample else missing("anthropic: usage block had no token counts")
    }

    fun gemini(root: JSONObject): UsageSample {
        val u = root.optJSONObject("usageMetadata") ?: return missing("gemini: response has no usageMetadata")
        val out = u.long("candidatesTokenCount"); val think = u.long("thoughtsTokenCount")
        // thinking tokens are billed as output
        val total = if (out == null && think == null) null else (out ?: 0) + (think ?: 0)
        val sample = UsageSample(u.long("promptTokenCount"), total, u.long("cachedContentTokenCount"), null, "gemini.usageMetadata")
        return if (sample.available) sample else missing("gemini: usageMetadata had no token counts")
    }

    private fun missing(why: String) = UsageSample(source = "none", unavailableReason = "$USAGE_UNAVAILABLE: $why")
}
