package com.drak.ai.usage

import java.math.BigDecimal
import java.math.RoundingMode

/** Exact money arithmetic in micro-units. Rounds half-up once per request. */
object CostCalculator {
    private val MILLION = BigDecimal(1_000_000)

    fun costMicro(s: UsageSample, p: PriceEntry): Long? {
        if (p.unit == "AUDIO_SECOND") {
            val seconds = s.mediaUnits ?: return null
            if (seconds < 0 || s.mediaUnit != "AUDIO_SECOND") return null
            val rate = p.mediaMicroPerUnit ?: return null
            if (rate < 0) return null
            return runCatching { BigDecimal(seconds).multiply(BigDecimal(rate)).longValueExact() }.getOrNull()
        }
        val input = s.inputTokens ?: return null
        val output = s.outputTokens ?: return null
        val cached = s.cachedTokens ?: 0
        // OpenAI and Gemini count cached tokens inside the prompt count; Anthropic reports cache reads separately.
        val includedInInput = s.source.startsWith("openai") || s.source.startsWith("gemini")
        val plainInput = if (includedInInput) (input - cached).coerceAtLeast(0) else input
        val cachedRate = p.cachedMicroPerMTok ?: p.inputMicroPerMTok
        val total = BigDecimal(plainInput).multiply(BigDecimal(p.inputMicroPerMTok))
            .add(BigDecimal(cached).multiply(BigDecimal(cachedRate)))
            .add(BigDecimal(output).multiply(BigDecimal(p.outputMicroPerMTok)))
        return total.divide(MILLION, 0, RoundingMode.HALF_UP).longValueExact()
    }

    /** The price in force at [at]: the entry with the latest effectiveFrom not after it. */
    fun priceAt(prices: List<PriceEntry>, kind: String, model: String, at: Long): PriceEntry? =
        prices.filter { it.providerKind == kind && it.model == model && it.effectiveFrom <= at }.maxByOrNull { it.effectiveFrom }

    fun format(micro: Long, currency: String): String {
        val v = BigDecimal(micro).movePointLeft(6).setScale(4, RoundingMode.HALF_UP).toPlainString()
        return "$v $currency"
    }
}

/** "1.5" -> 1_500_000 micro-units. Exact (BigDecimal), rejects junk and negatives. */
fun parseMicro(text: String): Long? = runCatching {
    BigDecimal(text.trim().replace(',', '.')).takeIf { it.signum() >= 0 }?.movePointRight(6)?.setScale(0, java.math.RoundingMode.HALF_UP)?.longValueExact()
}.getOrNull()

