package com.drak.ai.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import java.io.ByteArrayOutputStream

/** Applies the sensor rotation CameraX reports (an in-memory JPEG has no EXIF) and downsizes before anything else touches the image. */
object CameraImage {
    const val MAX_SIDE = 1280

    fun upright(jpeg: ByteArray, rotationDegrees: Int, mirror: Boolean = false): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "ليست صورة صالحة" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2
        val src = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("تعذّر فك الصورة")
        val m = Matrix().apply {
            val scale = MAX_SIDE.toFloat() / maxOf(src.width, src.height)
            if (scale < 1f) postScale(scale, scale)
            if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        out.recycle()
        return bytes
    }
}
