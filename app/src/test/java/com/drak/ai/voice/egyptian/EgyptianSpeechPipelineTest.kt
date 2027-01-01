package com.drak.ai.voice.egyptian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EgyptianSpeechPipelineTest {
    @Test
    fun rejectsPunctuationOnlyInputWithoutThrowing() {
        val result = EgyptianSpeechPipeline.prepare("!!!", EgyptianArabicG2p { "s aː l aː m" })
        assertTrue(result is EgyptianPipelineResult.Unsupported)
        assertEquals(
            "النص لا يحتوي كلمات قابلة للنطق",
            (result as EgyptianPipelineResult.Unsupported).reason,
        )
    }

    @Test
    fun rejectsEmptyArabicG2pOutputWithoutThrowing() {
        val result = EgyptianSpeechPipeline.prepare("سلام", EgyptianArabicG2p { "" })
        assertTrue(result is EgyptianPipelineResult.Unsupported)
        assertEquals(
            "G2P العربي لم ينتج نطقًا للكلمة",
            (result as EgyptianPipelineResult.Unsupported).reason,
        )
    }

    @Test
    fun rejectsUnknownOnlyArabicG2pOutputWithoutThrowing() {
        val result = EgyptianSpeechPipeline.prepare("سلام", EgyptianArabicG2p { "ɕ" })
        assertTrue(result is EgyptianPipelineResult.Unsupported)
        assertEquals(
            "G2P العربي لم ينتج فونيمًا موجودًا في قاموس النموذج",
            (result as EgyptianPipelineResult.Unsupported).reason,
        )
    }

    @Test
    fun acceptsKnownArabicPhonesAndBuildsModelInput() {
        val result = EgyptianSpeechPipeline.prepare("سلام", EgyptianArabicG2p { "s aː l aː m" })
        assertTrue(result is EgyptianPipelineResult.Ready)
        val output = (result as EgyptianPipelineResult.Ready).output
        assertEquals("<bos>", output.symbols.first())
        assertEquals("<eos>", output.symbols.last())
        assertTrue(output.unknownPhones.isEmpty())
    }

    @Test
    fun keepsEnglishRunsExplicitlyUnsupportedUntilDizioneIsIntegrated() {
        val result = EgyptianSpeechPipeline.prepare("افتح ChatGPT", EgyptianArabicG2p { "s aː l aː m" })
        assertTrue(result is EgyptianPipelineResult.Unsupported)
        assertEquals(
            "النطق الإنجليزي (Dizione) غير مربوط بعد بمسار Android",
            (result as EgyptianPipelineResult.Unsupported).reason,
        )
    }
}
