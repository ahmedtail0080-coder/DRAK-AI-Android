package com.drak.ai.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Optional, user-enabled face POSITION tracking with the front camera and Android's built-in android.media.FaceDetector
 * (local, no extra library, no identity, no biometrics). Frames are analysed at ~4 per second as a tiny 60×80 grayscale bitmap that lives
 * only for that call: nothing is saved, nothing is sent anywhere. It is bound to the screen's lifecycle, so it stops when the screen
 * is left or the app goes to the background. Quality on real devices is NOT verified.
 */
class FaceGaze(private val context: Context, private val tracker: GazeTracker) {
    private var provider: ProcessCameraProvider? = null
    private var executor: ThreadPoolExecutor? = null
    private var lastAnalysis = 0L

    fun hasFrontCamera(): Boolean = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_FRONT)

    fun start(owner: LifecycleOwner, onError: (String) -> Unit) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get(); provider = p
                val exec = ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, LinkedBlockingQueue()); executor = exec
                val analysis = ImageAnalysis.Builder().setTargetResolution(Size(320, 240))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(exec) { img -> try { analyse(img) } finally { img.close() } }
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (e: Exception) { onError("تعذّر تشغيل الكاميرا الأمامية لتتبع الوجه") }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        runCatching { provider?.unbindAll() }; provider = null
        executor?.shutdown(); executor = null
        tracker.reset()
    }

    private fun analyse(img: ImageProxy) {
        val now = System.currentTimeMillis()
        if (now - lastAnalysis < 250) return
        lastAnalysis = now
        val plane = img.planes[0]; val buf = plane.buffer; val rowStride = plane.rowStride
        val w = img.width; val h = img.height; val rot = img.imageInfo.rotationDegrees
        val ow = if (rot % 180 == 0) 80 else 60; val oh = if (rot % 180 == 0) 60 else 80
        val pixels = ShortArray(ow * oh)
        for (y in 0 until oh) for (x in 0 until ow) {
            val (sx, sy) = GazePolicy.source(x, y, ow, oh, w, h, rot)
            val v = buf.get(sy * rowStride + sx).toInt() and 0xFF
            pixels[y * ow + x] = (((v shr 3) shl 11) or ((v shr 2) shl 5) or (v shr 3)).toShort() // gray in RGB565
        }
        val bmp = Bitmap.createBitmap(ow, oh, Bitmap.Config.RGB_565)
        bmp.copyPixelsFromBuffer(java.nio.ShortBuffer.wrap(pixels))
        val faces = arrayOfNulls<FaceDetector.Face>(1)
        val n = FaceDetector(ow, oh, 1).findFaces(bmp, faces)
        bmp.recycle()
        if (n > 0 && faces[0] != null) { val m = PointF(); faces[0]!!.getMidPoint(m); tracker.onFace(m.x / ow, m.y / oh, now) } else tracker.onNoFace(now)
    }
}
