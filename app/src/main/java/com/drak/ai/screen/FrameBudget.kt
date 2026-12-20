package com.drak.ai.screen

/**
 * Chooses the size of the capture surface from the real screen size. Pure math, unit-tested.
 * Small surfaces keep memory low on a 2 GB phone: RGBA_8888 costs 4 bytes per pixel and ImageReader holds [maxImages] of them.
 */
data class FramePlan(val width: Int, val height: Int, val maxImages: Int) {
    val bytesPerImage: Long get() = width.toLong() * height * 4
    val worstCaseBytes: Long get() = bytesPerImage * (maxImages + 1) // reader buffers + one bitmap while encoding a requested frame
}

object FrameBudget {
    const val MAX_SIDE_LOW_RAM = 640
    const val MAX_SIDE_NORMAL = 960

    fun plan(screenWidth: Int, screenHeight: Int, lowRam: Boolean): FramePlan {
        val w = screenWidth.coerceAtLeast(1); val h = screenHeight.coerceAtLeast(1)
        val maxSide = if (lowRam) MAX_SIDE_LOW_RAM else MAX_SIDE_NORMAL
        val longSide = maxOf(w, h)
        val scale = if (longSide > maxSide) maxSide.toDouble() / longSide else 1.0
        val pw = even((w * scale).toInt()); val ph = even((h * scale).toInt())
        return FramePlan(pw, ph, maxImages = 3)
    }

    /** After a rotation/fold the capture surface must be recreated only if its size really changed. */
    fun needsResize(current: FramePlan, next: FramePlan): Boolean = current.width != next.width || current.height != next.height

    /** At least 2 and even, because some encoders/readers reject odd or zero sizes. */
    private fun even(v: Int): Int = maxOf(2, v - (v % 2))
}
