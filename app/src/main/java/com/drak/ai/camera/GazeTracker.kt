package com.drak.ai.camera

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where Dahrooga should look, each axis in -1..1 relative to the screen centre (+x = right, +y = down). Never an identity, never an image. */
data class Gaze(val x: Float, val y: Float)

/**
 * Pure logic of the optional face-position tracking: smoothing, clamping, mirroring and "no face" timeout. It receives only the
 * normalized position (0..1) of a detected face centre; it never sees pixels and stores nothing about the person.
 */
class GazeTracker(private val smoothing: Float = 0.35f, private val lostAfterMs: Long = 2000) {
    private val _gaze = MutableStateFlow<Gaze?>(null)
    val gaze: StateFlow<Gaze?> = _gaze.asStateFlow()
    private var lastSeen = 0L

    /** [nx]/[ny]: face centre in the upright, NOT mirrored camera frame (front camera). Mirrored here so she looks toward where the user is. */
    fun onFace(nx: Float, ny: Float, nowMs: Long) {
        val tx = ((1f - nx.coerceIn(0f, 1f)) - 0.5f) * 2f
        val ty = (ny.coerceIn(0f, 1f) - 0.5f) * 2f
        val p = _gaze.value
        _gaze.value = if (p == null) Gaze(tx, ty) else Gaze(p.x + (tx - p.x) * smoothing, p.y + (ty - p.y) * smoothing)
        lastSeen = nowMs
    }

    /** Call for frames with no face. After [lostAfterMs] without a face she goes back to her own idle gaze (no stale direction). */
    fun onNoFace(nowMs: Long) { if (_gaze.value != null && nowMs - lastSeen >= lostAfterMs) _gaze.value = null }

    fun reset() { _gaze.value = null; lastSeen = 0 }
}

/** Tracking may run only when every privacy/lifecycle condition holds; Lite mode changes cadence and resolution, not permission. */
object GazePolicy {
    fun shouldRun(enabledByUser: Boolean, cameraPermission: Boolean, frontCamera: Boolean, visible: Boolean, visionCameraBusy: Boolean) =
        enabledByUser && cameraPermission && frontCamera && visible && !visionCameraBusy

    /** Keep optional tracking responsive on normal devices but reduce camera work on 2GB/Lite devices. */
    fun analysisIntervalMs(lite: Boolean): Long = if (lite) 1000L else 250L
    fun analysisWidth(lite: Boolean): Int = if (lite) 160 else 320
    fun analysisHeight(lite: Boolean): Int = if (lite) 120 else 240

    /** Source pixel for output pixel (x,y) of an ow×oh upright image, from a W×H sensor frame rotated by [rot] degrees clockwise (nearest sample). */
    fun source(x: Int, y: Int, ow: Int, oh: Int, w: Int, h: Int, rot: Int): Pair<Int, Int> = when (((rot % 360) + 360) % 360) {
        90 -> (y * w / oh).coerceIn(0, w - 1) to (h - 1 - x * h / ow).coerceIn(0, h - 1)
        180 -> (w - 1 - x * w / ow).coerceIn(0, w - 1) to (h - 1 - y * h / oh).coerceIn(0, h - 1)
        270 -> (w - 1 - y * w / oh).coerceIn(0, w - 1) to (x * h / ow).coerceIn(0, h - 1)
        else -> (x * w / ow).coerceIn(0, w - 1) to (y * h / oh).coerceIn(0, h - 1)
    }
}
