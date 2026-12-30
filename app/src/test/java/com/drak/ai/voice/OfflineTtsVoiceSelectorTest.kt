package com.drak.ai.voice

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class OfflineTtsVoiceSelectorTest {
    private fun voice(
        name: String,
        locale: String,
        quality: Int = 300,
        network: Boolean = false,
        needsData: Boolean = false,
    ) = OfflineTtsVoiceCandidate(name, locale, quality, network, needsData)

    @Test fun egyptianRequestPrefersExactInstalledOfflineVoice() {
        val generic = voice("ar-general", "ar", quality = 500)
        val egyptian = voice("ar-eg", "ar-EG", quality = 300)
        val chosen = OfflineTtsVoiceSelector.choose(
            listOf(generic, egyptian),
            Locale("ar", "EG"),
        )
        assertSame(egyptian, chosen)
    }

    @Test fun networkEgyptianVoiceIsRejectedForOfflineUse() {
        val onlineEgyptian = voice("ar-eg-online", "ar-EG", quality = 500, network = true)
        val genericOffline = voice("ar-offline", "ar", quality = 300)
        val chosen = OfflineTtsVoiceSelector.choose(
            listOf(onlineEgyptian, genericOffline),
            Locale("ar", "EG"),
        )
        assertNull(chosen)
    }

    @Test fun voiceRequiringAdditionalDownloadIsRejected() {
        val pendingDownload = voice("ar-eg-pending", "ar-EG", needsData = true)
        assertNull(
            OfflineTtsVoiceSelector.choose(listOf(pendingDownload), Locale("ar", "EG")),
        )
    }

    @Test fun genericArabicPrefersGenericLocaleThenHigherQuality() {
        val regionalBest = voice("ar-eg", "ar-EG", quality = 500)
        val genericLow = voice("ar-generic-low", "ar", quality = 200)
        val genericHigh = voice("ar-generic-high", "ar", quality = 400)
        val chosen = OfflineTtsVoiceSelector.choose(
            listOf(regionalBest, genericLow, genericHigh),
            Locale("ar"),
        )
        assertEquals("ar-generic-high", chosen?.name)
    }

    @Test fun genericArabicUsesBestRegionalOfflineVoiceWhenNoGenericVoiceExists() {
        val egyptian = voice("ar-eg", "ar-EG", quality = 300)
        val saudi = voice("ar-sa", "ar-SA", quality = 500)
        val chosen = OfflineTtsVoiceSelector.choose(listOf(egyptian, saudi), Locale("ar"))
        assertSame(saudi, chosen)
    }

    @Test fun egyptianRequestNeverSilentlySelectsAnotherArabicCountry() {
        val saudi = voice("ar-sa", "ar-SA", quality = 500)
        assertNull(OfflineTtsVoiceSelector.choose(listOf(saudi), Locale("ar", "EG")))
    }

    @Test fun unrelatedLanguageIsNeverSelected() {
        val english = voice("en-us", "en-US", quality = 500)
        assertNull(OfflineTtsVoiceSelector.choose(listOf(english), Locale("ar")))
    }

    @Test fun emptyOrInvalidRequestedLanguageIsRejected() {
        val arabic = voice("ar", "ar")
        assertNull(OfflineTtsVoiceSelector.choose(listOf(arabic), Locale("", "")))
    }
}
