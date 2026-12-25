package com.drak.ai.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Base64
import android.media.ExifInterface
import com.drak.ai.model.ImagePart
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Decodes with sub-sampling (safe on a 2 GB phone), applies EXIF rotation, re-encodes JPEG: the output carries no EXIF/GPS. */
object ImagePrep {
    const val MAX_SIDE = 1024; const val MAX_INPUT = 12 * 1024 * 1024

    fun prepare(bytes: ByteArray): Result<ImagePart> = try {
        require(bytes.size <= MAX_INPUT) { "الصورة كبيرة جدًا" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "ليست صورة صالحة" }
        var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })!!
        val rot = try { when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f } } catch (e: Exception) { 0f }
        val scale = MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        if (scale < 1f || rot != 0f) { val m = Matrix().apply { if (scale < 1f) postScale(scale, scale); if (rot != 0f) postRotate(rot) }; bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true) }
        val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        Result.success(ImagePart("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)))
    } catch (e: Exception) { Result.failure(e) }
}
