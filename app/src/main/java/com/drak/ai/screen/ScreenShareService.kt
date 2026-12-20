package com.drak.ai.screen

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import com.drak.ai.MainActivity
import com.drak.ai.core.container
import com.drak.ai.model.ImagePart
import java.io.ByteArrayOutputStream

/**
 * Foreground service that owns one user-approved MediaProjection session.
 *
 * Design choices (see PERMISSIONS.md):
 *  - Started only from the app UI after Android's own consent dialog returned RESULT_OK; never from a tool, a model or a boot receiver.
 *  - A persistent notification with a Stop action is shown for the whole session; the app also shows an in-app banner.
 *  - Frames are NOT streamed anywhere. The service only keeps the newest frame in memory (one held [Image]); a still frame is
 *    encoded as JPEG only when the user asks for it, and sending it to a cloud model is a separate, confirmed step in the UI.
 *  - Every end path (user, system callback, error, service destroyed) goes through [end], which releases the display, reader and projection.
 *  - Secure windows (FLAG_SECURE, password fields, DRM) appear blank/black in the capture; this is respected, never bypassed.
 */
class ScreenShareService : Service(), FrameSource {
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var projection: MediaProjection? = null
    private var callback: MediaProjection.Callback? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var held: Image? = null
    private var ended = true
    private var currentPlan: FramePlan? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent)
            ACTION_STOP -> {
                applicationContext.container.screenShare.requestStop()
                end(StopReason.USER)
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    /** Rotation / fold: recreate the reader and resize the virtual display, otherwise the capture would be stretched or cropped. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post { resizeForNewOrientation() }
    }

    private fun resizeForNewOrientation() {
        val d = display ?: return
        val cur = currentPlan ?: return
        if (synchronized(lock) { ended }) return
        try {
            val size = realScreenSize()
            val plan = FrameBudget.plan(size.first, size.second, applicationContext.container.liteMode())
            if (!FrameBudget.needsResize(cur, plan)) return
            val r = ImageReader.newInstance(plan.width, plan.height, PixelFormat.RGBA_8888, plan.maxImages)
            r.setOnImageAvailableListener({ rd -> onImage(rd) }, handler)
            d.resize(plan.width, plan.height, resources.displayMetrics.densityDpi)
            d.surface = r.surface
            val old = reader
            reader = r
            synchronized(lock) { runCatching { held?.close() }; held = null } // a frame of the old orientation must not be served
            runCatching { old?.setOnImageAvailableListener(null, null) }
            runCatching { old?.close() }
            currentPlan = plan
        } catch (e: Exception) {
            end(StopReason.SERVICE_ENDED, "rotation: ${e.javaClass.simpleName}")
        }
    }

    override fun onDestroy() {
        end(StopReason.SERVICE_ENDED)
        super.onDestroy()
    }

    private fun begin(intent: Intent) {
        val ctl = applicationContext.container.screenShare
        // A second START must never stack another projection on a live session.
        if (!synchronized(lock) { if (!ended) false else { ended = false; true } }) return
        try {
            startAsForeground()
        } catch (e: Exception) {
            // e.g. SecurityException (missing FGS permission) or ForegroundServiceStartNotAllowedException
            fail(ctl, "startForeground: ${e.javaClass.simpleName}")
            return
        }
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = readData(intent)
        if (code != Activity.RESULT_OK || data == null) { fail(ctl, "بيانات الموافقة ناقصة"); return }
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = mpm.getMediaProjection(code, data)
            if (p == null) { fail(ctl, "لم يمنح النظام جلسة التقاط"); return }
            projection = p
            // Android 14+: the callback must be registered BEFORE the virtual display is created.
            val cb = object : MediaProjection.Callback() {
                override fun onStop() { handler.post { end(StopReason.SYSTEM) } }
            }
            callback = cb
            p.registerCallback(cb, handler)
            val size = realScreenSize()
            val plan = FrameBudget.plan(size.first, size.second, applicationContext.container.liteMode())
            currentPlan = plan
            val r = ImageReader.newInstance(plan.width, plan.height, PixelFormat.RGBA_8888, plan.maxImages)
            reader = r
            r.setOnImageAvailableListener({ rd -> onImage(rd) }, handler)
            val dpi = resources.displayMetrics.densityDpi
            display = p.createVirtualDisplay("drak-screen-share", plan.width, plan.height, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler)
            if (display == null) { fail(ctl, "تعذّر إنشاء شاشة الالتقاط"); return }
            if (!ctl.onStarted(this)) end(StopReason.START_FAILED)
        } catch (e: Exception) {
            fail(ctl, "${e.javaClass.simpleName}: ${e.message?.take(80)}")
        }
    }

    private fun fail(ctl: ScreenShareController, detail: String) {
        ctl.onStartFailed(detail)
        end(StopReason.START_FAILED, detail)
    }

    @Suppress("DEPRECATION")
    private fun readData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java) else intent.getParcelableExtra(EXTRA_RESULT_DATA)

    @Suppress("DEPRECATION")
    private fun realScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= 30) { val b = wm.maximumWindowMetrics.bounds; return b.width() to b.height() }
        val m = DisplayMetrics(); wm.defaultDisplay.getRealMetrics(m); return m.widthPixels to m.heightPixels
    }

    /** Keeps only the newest image; no copy, no encoding, no network. */
    private fun onImage(rd: ImageReader) {
        val img = try { rd.acquireLatestImage() } catch (e: Exception) { null } ?: return
        synchronized(lock) {
            if (ended) { img.close(); return }
            runCatching { held?.close() }
            held = img
        }
    }

    /** Called only when the user asked for a still frame. Encodes the held image as a small JPEG. */
    override fun latestFrame(): Result<ImagePart> = synchronized(lock) {
        val img = held ?: return@synchronized Result.failure(IllegalStateException("لم يصل إطار بعد؛ حاول بعد لحظة."))
        try {
            val plane = img.planes[0]
            val padded = plane.rowStride / plane.pixelStride
            val w = img.width; val h = img.height
            val buf = plane.buffer; buf.rewind()
            val full = Bitmap.createBitmap(padded, h, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(buf)
            val cropped = if (padded != w) Bitmap.createBitmap(full, 0, 0, w, h) else full
            val out = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, 80, out)
            if (cropped !== full) cropped.recycle()
            full.recycle()
            Result.success(ImagePart("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("تعذّر تجهيز اللقطة: ${e.javaClass.simpleName}"))
        }
    }

    /** The single exit path. Idempotent. */
    private fun end(reason: StopReason, detail: String? = null) {
        val first = synchronized(lock) { if (ended) false else { ended = true; true } }
        if (!first) {
            // No live session in this service (already ended, or never started): still settle the controller so the banner can never stay stuck on "stopping".
            applicationContext.container.screenShare.onStopped(reason, detail)
            stopSelf(); return
        }
        handler.removeCallbacksAndMessages(null)
        runCatching { display?.release() }; display = null
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        synchronized(lock) { runCatching { held?.close() }; held = null }
        runCatching { reader?.close() }; reader = null
        runCatching { callback?.let { projection?.unregisterCallback(it) } }; callback = null
        runCatching { projection?.stop() }; projection = null
        applicationContext.container.screenShare.onStopped(reason, detail)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    // Lint false positive: the manifest declares foregroundServiceType="mediaProjection" (checked by ScreenShareManifestTest on API 27/29/34).

    @android.annotation.SuppressLint("ForegroundServiceType")

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "مشاركة الشاشة", NotificationManager.IMPORTANCE_LOW).apply {
            description = "يظهر طوال مدة مشاركة الشاشة مع زر إيقاف"
            setShowBadge(false)
        })
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stopPi = PendingIntent.getService(this, 1, stopIntent(this), flags)
        val openPi = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        val n = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("DRAK AI يشارك شاشتك")
            .setContentText("المشاركة نشطة. اضغط «إيقاف» لإنهائها.")
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "إيقاف", stopPi).build())
            .build()
        androidx.core.app.ServiceCompat.startForeground(this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) // ServiceCompat ignores the type below API 29
    }

    companion object {
        const val ACTION_START = "com.drak.ai.screen.START"
        const val ACTION_STOP = "com.drak.ai.screen.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "screen_share"
        private const val NOTIFICATION_ID = 7301

        fun startIntent(ctx: Context, resultCode: Int, data: Intent): Intent =
            Intent(ctx, ScreenShareService::class.java).setAction(ACTION_START).putExtra(EXTRA_RESULT_CODE, resultCode).putExtra(EXTRA_RESULT_DATA, data)

        fun stopIntent(ctx: Context): Intent = Intent(ctx, ScreenShareService::class.java).setAction(ACTION_STOP)

        /** Stop from the in-app banner/screen. */
        fun stop(ctx: Context) {
            val ctl = ctx.applicationContext.container.screenShare
            if (ctl.requestStop()) runCatching { ctx.startService(stopIntent(ctx)) }.onFailure { ctl.onStopped(StopReason.USER) }
        }
    }
}
