package com.drak.ai

import com.drak.ai.camera.Gaze
import com.drak.ai.camera.GazePolicy
import com.drak.ai.camera.GazeTracker
import org.junit.Assert.*
import org.junit.Test

class GazeTrackerTest {
    @Test fun faceOnTheRightOfTheRawFrameMeansLookingLeftOnScreen() {
        val g = GazeTracker(smoothing = 1f); g.onFace(0.9f, 0.5f, 0)
        assertEquals(-0.8f, g.gaze.value!!.x, 0.001f); assertEquals(0f, g.gaze.value!!.y, 0.001f)
    }
    @Test fun centreMeansStraightAndValuesAreClamped() {
        val g = GazeTracker(smoothing = 1f); g.onFace(0.5f, 0.5f, 0)
        assertEquals(Gaze(0f, 0f), g.gaze.value)
        g.onFace(-3f, 9f, 1); assertEquals(Gaze(1f, 1f), g.gaze.value)
    }
    @Test fun movementIsSmoothedNotJumpy() {
        val g = GazeTracker(smoothing = 0.5f); g.onFace(0.5f, 0.5f, 0); g.onFace(0f, 0.5f, 10)
        assertEquals(0.5f, g.gaze.value!!.x, 0.001f) // halfway to the target of 1.0
    }
    @Test fun lostFaceReturnsToIdleOnlyAfterTheTimeout() {
        val g = GazeTracker(lostAfterMs = 2000); g.onFace(0.2f, 0.5f, 1000)
        g.onNoFace(2500); assertNotNull(g.gaze.value)
        g.onNoFace(3100); assertNull(g.gaze.value)
    }
    @Test fun resetClearsEverything() { val g = GazeTracker(); g.onFace(0.1f, 0.1f, 5); g.reset(); assertNull(g.gaze.value) }
    @Test fun trackingRunsOnlyWhenEveryPrivacyAndVisibilityConditionHolds() {
        assertTrue(GazePolicy.shouldRun(true, true, true, true, false))
        assertFalse("user switch off", GazePolicy.shouldRun(false, true, true, true, false))
        assertFalse("no permission", GazePolicy.shouldRun(true, false, true, true, false))
        assertFalse("no front camera", GazePolicy.shouldRun(true, true, false, true, false))
        assertFalse("screen not visible / background", GazePolicy.shouldRun(true, true, true, false, false))
        assertFalse("camera used by Vision", GazePolicy.shouldRun(true, true, true, true, true))
    }

    @Test fun liteModeKeepsOptInTrackingButReducesCameraWork() {
        assertTrue("Lite mode must not disable the explicitly requested face gaze", GazePolicy.shouldRun(true, true, true, true, false))
        assertEquals(250L, GazePolicy.analysisIntervalMs(false))
        assertEquals(1000L, GazePolicy.analysisIntervalMs(true))
        assertEquals(320, GazePolicy.analysisWidth(false))
        assertEquals(160, GazePolicy.analysisWidth(true))
        assertEquals(240, GazePolicy.analysisHeight(false))
        assertEquals(120, GazePolicy.analysisHeight(true))
    }
    @Test fun rotationMappingKeepsTheFrameUpright() {
        // 640x480 sensor frame, rotated 90 clockwise into a 60x80 upright image: the sensor's top-left corner ends up at the top-right
        assertEquals(0 to 479, GazePolicy.source(0, 0, 60, 80, 640, 480, 90))
        assertEquals(0 to 0, GazePolicy.source(59, 0, 60, 80, 640, 480, 90).let { (x, _) -> x to 0 })
        assertEquals(639 to 479, GazePolicy.source(0, 0, 80, 60, 640, 480, 180))
        assertEquals(0 to 0, GazePolicy.source(0, 0, 80, 60, 640, 480, 0))
        assertEquals(639 to 0, GazePolicy.source(0, 0, 60, 80, 640, 480, 270))
    }
    @Test fun cameraCodeNeverStoresOrSendsFrames() {
        val src = java.io.File("src/main/java/com/drak/ai/camera/FaceGaze.kt"); org.junit.Assume.assumeTrue(src.isFile)
        val t = src.readText()
        listOf("compress(", "FileOutputStream", "writeBytes", "Http.", "okhttp", "askImage", "analyzeLive", "MediaRecorder", "ImageCapture").forEach { assertFalse("forbidden: $it", t.contains(it)) }
    }
}
