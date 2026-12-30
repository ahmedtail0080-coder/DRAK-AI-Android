package com.drak.ai.voice.egyptian

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * Test APK only: CI downloads the pinned model into androidTest/assets for this
 * isolated job. Normal app builds never include the 27 MB model.
 */
@RunWith(AndroidJUnit4::class)
class EgyptianOnnxModelSmokeTest {
    @Test
    fun pinnedModelLoadsAndGeneratesWaveformsForBothVoices() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val testAssets = instrumentation.context.assets
        val targetContext = instrumentation.targetContext

        val hasModelAsset = runCatching {
            testAssets.open(MODEL_ASSET).use { }
            true
        }.getOrDefault(false)
        assumeTrue("Model asset is added only in the dedicated ONNX inference job", hasModelAsset)

        val modelFile = File(targetContext.cacheDir, MODEL_ASSET)
        testAssets.open(MODEL_ASSET).use { input ->
            modelFile.outputStream().use { output -> input.copyTo(output) }
        }

        assertEquals(EgyptianOnnxContract.MODEL_SHA256, sha256(modelFile))
        val engine = EgyptianOnnxEngine()
        try {
            engine.load(modelFile)

            // Same synthetic smoke sequence used by the pinned Python CPU test:
            // BOS, /b/, /a/, EOS. This tests the graph boundary, not Arabic G2P.
            val tokens = longArrayOf(1L, 12L, 44L, 2L)
            val stress = longArrayOf(0L, 0L, 0L, 0L)
            for (voice in EgyptianOnnxContract.Voice.values()) {
                val output = engine.synthesize(tokens, stress, voice, 1.0f)
                assertTrue("${voice.name}: waveform must contain samples", output.samples.isNotEmpty())
                assertTrue("${voice.name}: waveform must have non-zero energy", output.samples.any { it != 0f })
                assertTrue("${voice.name}: waveform contains invalid values", output.samples.all { it.isFinite() })
                assertEquals(tokens.size, output.durations.size)
                assertEquals(EgyptianOnnxContract.SAMPLE_RATE_HZ, output.sampleRateHz)
            }
        } finally {
            engine.close()
            modelFile.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MODEL_ASSET = "tiny-voca-neural-egyptian-fp32.onnx"
    }
}
