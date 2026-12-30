package com.drak.ai.voice.egyptian

import ai.onnxruntime.OrtEnvironment
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Confirms the ONNX Runtime Android AAR's native library loads on the minimum
 * supported API. This does not load the Egyptian model or test speech output.
 */
@RunWith(AndroidJUnit4::class)
class EgyptianOnnxRuntimeAndroidTest {
    @Test
    fun androidCpuRuntimeInitializes() {
        val environment = OrtEnvironment.getEnvironment()
        assertNotNull(environment)
    }
}
