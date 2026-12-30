package com.drak.ai.files

import org.junit.Assert.*
import org.junit.Test

class AudioFileRulesTest {
    @Test fun acceptsOnlyKnownExtensionsAndMatchingMimeTypes() {
        assertEquals("audio/mpeg", AudioFileRules.canonicalMime("meeting.mp3", "audio/mpeg"))
        assertEquals("audio/mp4", AudioFileRules.canonicalMime("meeting.m4a", "audio/x-m4a"))
        assertEquals("audio/wav", AudioFileRules.canonicalMime("meeting.wav", "audio/x-wav"))
        assertEquals("audio/flac", AudioFileRules.canonicalMime("meeting.flac", "application/octet-stream"))
        assertEquals("audio/ogg", AudioFileRules.canonicalMime("meeting.oga", "audio/ogg"))
        assertNull(AudioFileRules.canonicalMime("meeting.exe", "audio/mpeg"))
        assertNull(AudioFileRules.canonicalMime("meeting.mp3", "image/png"))
        assertNull(AudioFileRules.canonicalMime("meeting.mp3", "audio/wav"))
    }

    @Test fun enforcesOpenAiTwentyFiveMiBLimitExactly() {
        assertFalse(AudioFileRules.validSize(0))
        assertTrue(AudioFileRules.validSize(1))
        assertTrue(AudioFileRules.validSize(25_000_000L))
        assertFalse(AudioFileRules.validSize(25_000_001L))
        assertFalse(AudioFileRules.validSize(-1))
    }

    @Test fun roundsDurationUpToAvoidUnderestimatingCost() {
        assertNull(AudioFileRules.billableSeconds(null))
        assertNull(AudioFileRules.billableSeconds(0))
        assertNull(AudioFileRules.billableSeconds(-1))
        assertEquals(1L, AudioFileRules.billableSeconds(1))
        assertEquals(1L, AudioFileRules.billableSeconds(1000))
        assertEquals(2L, AudioFileRules.billableSeconds(1001))
        assertEquals(61L, AudioFileRules.billableSeconds(60_001))
        assertEquals(9_223_372_036_854_776L, AudioFileRules.billableSeconds(Long.MAX_VALUE))
    }

    @Test fun publishedReferenceEstimateIsSeparateAndOverflowSafe() {
        assertEquals(0L, AudioFileRules.referenceEstimateMicroUsd(0))
        assertEquals(4_500L, AudioFileRules.referenceEstimateMicroUsd(60))
        assertEquals(9_000L, AudioFileRules.referenceEstimateMicroUsd(120))
        assertNull(AudioFileRules.referenceEstimateMicroUsd(-1))
        assertNull(AudioFileRules.referenceEstimateMicroUsd(Long.MAX_VALUE))
    }

    @Test fun formatsDurationsForConsentUi() {
        assertEquals("0:00", AudioFileRules.formatDuration(0))
        assertEquals("1:05", AudioFileRules.formatDuration(65))
        assertEquals("1:02:03", AudioFileRules.formatDuration(3723))
    }
}
