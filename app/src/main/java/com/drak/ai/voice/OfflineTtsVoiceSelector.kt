package com.drak.ai.voice

import java.util.Locale

/**
 * A platform-independent selector for voices that can synthesize without a network
 * request or a further voice-data download. Android Voice metadata is mapped into
 * this value so the selection policy can be tested on the JVM.
 */
data class OfflineTtsVoiceCandidate(
    val name: String,
    val localeTag: String,
    val quality: Int,
    val requiresNetwork: Boolean,
    val needsAdditionalData: Boolean,
)

object OfflineTtsVoiceSelector {
    /**
     * For a region-specific request (for example ar-EG), only that exact region is
     * accepted. For a language-only request (ar), a language-only voice is preferred;
     * otherwise the best available offline Arabic locale is used.
     */
    fun choose(
        candidates: Iterable<OfflineTtsVoiceCandidate>,
        requestedLocale: Locale,
    ): OfflineTtsVoiceCandidate? {
        val requestedLanguage = requestedLocale.language
        if (requestedLanguage.isBlank()) return null

        return candidates.asSequence()
            .filter { it.name.isNotBlank() && it.localeTag.isNotBlank() }
            .filter { !it.requiresNetwork && !it.needsAdditionalData }
            .map { candidate -> candidate to Locale.forLanguageTag(candidate.localeTag) }
            .filter { (_, locale) ->
                locale.language.equals(requestedLanguage, ignoreCase = true) &&
                    (requestedLocale.country.isBlank() ||
                        locale.country.equals(requestedLocale.country, ignoreCase = true))
            }
            .sortedWith(
                compareBy<Pair<OfflineTtsVoiceCandidate, Locale>> {
                    if (requestedLocale.country.isBlank() && it.second.country.isNotBlank()) 1 else 0
                }.thenByDescending { it.first.quality }
                    .thenBy { it.first.name },
            )
            .firstOrNull()
            ?.first
    }
}
