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
    private val lock = Any()
    private var generation = 0L
    private var provider: ProcessCameraProvider? = null
    private var analyzer: ImageAnalysis? = null
    private var executor: ThreadPoolExecutor? = null
    private var lastAnalysis = 0L
    @Volatile private var analysisIntervalMs = 250L

    fun hasFrontCamera(): Boolean = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_FRONT)

    fun start(owner: LifecycleOwner, onError: (String) -> Unit, lowPower: Boolean = false) {
        // A permission/screen transition may stop tracking before CameraX finishes initializing.
        // The generation token prevents that late callback from turning the camera back on.
        analysisIntervalMs = GazePolicy.analysisIntervalMs(lowPower)
        val resolution = Size(GazePolicy.analysisWidth(lowPower), GazePolicy.analysisHeight(lowPower))
        val ticket = synchronized(lock) { ++generation }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            var exec: ThreadPoolExecutor? = null
            try {
                val p = future.get()
                // CameraX KEEP_ONLY_LATEST already bounds pending frames to the newest one.
                // Do not discard executor tasks: every ImageProxy must reach its finally { close() } block.
                val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, LinkedBlockingQueue())
                exec = worker
                val useCase = ImageAnalysis.Builder().setTargetResolution(resolution)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                useCase.setAnalyzer(worker) { img -> try { analyse(img) } finally { img.close() } }
                val bound = synchronized(lock) {
                    if (ticket != generation) false
                    else {
                        analyzer?.let { old -> provider?.unbind(old) }
                        executor?.shutdown()
                        provider = p
                        analyzer = useCase
                        executor = worker
                        lastAnalysis = 0L
                        // Release only our use case; unbindAll() could interrupt the user's Vision camera.
                        p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, useCase)
                        true
                    }
                }
                if (!bound) worker.shutdownNow()
            } catch (e: Exception) {
                val active = synchronized(lock) {
                    if (ticket == generation) {
                        analyzer?.let { old -> runCatching { provider?.unbind(old) } }
                        analyzer = null
                        provider = null
                        executor?.shutdownNow()
                        executor = null
                        true
                    } else false
                }
                // Let any already-delivered ImageProxy reach finally { close() }.
                exec?.shutdown()
                if (active) onError("تعذّر تشغيل الكاميرا الأمامية لتتبع الوجه")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        synchronized(lock) {
            generation++
            analyzer?.let { useCase -> runCatching { provider?.unbind(useCase) } }
            analyzer = null
            provider = null
            // unbind prevents new frames; graceful shutdown drains any queued ImageProxy close().
            executor?.shutdown()
            executor = null
        }
        tracker.reset()
    }

    private fun analyse(img: ImageProxy) {
        val now = System.currentTimeMillis()
        if (now - lastAnalysis < analysisIntervalMs) return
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
        try {
            bmp.copyPixelsFromBuffer(java.nio.ShortBuffer.wrap(pixels))
            val faces = arrayOfNulls<FaceDetector.Face>(1)
            val count = FaceDetector(ow, oh, 1).findFaces(bmp, faces)
            if (count > 0 && faces[0] != null) {
                val midpoint = PointF()
                faces[0]!!.getMidPoint(midpoint)
                tracker.onFace(midpoint.x / ow, midpoint.y / oh, now)
            } else {
                tracker.onNoFace(now)
            }
        } finally {
            bmp.recycle()
        }
    }
}
