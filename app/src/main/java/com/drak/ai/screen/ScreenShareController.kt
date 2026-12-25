package com.drak.ai.screen

import com.drak.ai.model.ImagePart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure (no Android classes) state machine for a user-approved screen-sharing session, so every rule can be unit-tested on the JVM.
 *
 * IDLE -> AWAITING_CONSENT -> STARTING -> ACTIVE -> STOPPING -> IDLE
 *
 * Rules enforced here (not in the UI):
 *  - A session only becomes ACTIVE after the user accepted Android's own consent dialog AND the service confirmed it started.
 *  - A frame can be taken only while ACTIVE. In any other state [captureFrame] fails, so nothing can pretend to have seen the screen.
 *  - Every stop (user, system, denial, error) ends in IDLE and releases the frame source, so no stale frame can be read afterwards.
 */
enum class ShareState { IDLE, AWAITING_CONSENT, STARTING, ACTIVE, STOPPING }

enum class StopReason(val label: String) {
    USER("أوقفتَ مشاركة الشاشة."),
    SYSTEM("أوقف النظام مشاركة الشاشة (مثل سحب الإذن أو إنهاء الجلسة)."),
    CONSENT_DENIED("رفضتَ طلب مشاركة الشاشة؛ لم تبدأ المشاركة."),
    START_FAILED("تعذّر بدء مشاركة الشاشة."),
    SERVICE_ENDED("انتهت خدمة المشاركة بشكل غير متوقع."),
}

data class ShareStatus(
    val state: ShareState = ShareState.IDLE,
    val lastStop: StopReason? = null,
    val detail: String? = null,
    val startedAt: Long? = null,
    val framesTaken: Int = 0,
) {
    val active: Boolean get() = state == ShareState.ACTIVE
    /** Anything other than IDLE must be visibly shown to the user. */
    val mustShowIndicator: Boolean get() = state != ShareState.IDLE
}

/** Supplies the newest still frame while a session is active. Implemented by the foreground service. */
interface FrameSource {
    fun latestFrame(): Result<ImagePart>
}

class ScreenShareController(
    private val clock: () -> Long = System::currentTimeMillis,
    /** (stage, detail). Wired to the audit chain by the app container. Never carries image data. */
    private val audit: (String, String) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private val _status = MutableStateFlow(ShareStatus())
    val status: StateFlow<ShareStatus> = _status.asStateFlow()

    @Volatile private var source: FrameSource? = null

    private fun put(s: ShareStatus) { _status.value = s }
    private fun a(stage: String, detail: String = "") { runCatching { audit(stage, detail) } }

    /** The user pressed "start". Refused unless idle (a second start must never stack a second session). */
    fun requestConsent(): Boolean = synchronized(lock) {
        if (_status.value.state != ShareState.IDLE) return@synchronized false
        put(ShareStatus(ShareState.AWAITING_CONSENT, lastStop = null))
        a("CONSENT_REQUESTED")
        true
    }

    /** Result of Android's consent dialog. Returns true when the caller may start the service. */
    fun onConsentResult(granted: Boolean): Boolean = synchronized(lock) {
        if (_status.value.state != ShareState.AWAITING_CONSENT) return@synchronized false
        if (!granted) {
            put(ShareStatus(ShareState.IDLE, lastStop = StopReason.CONSENT_DENIED))
            a("CONSENT_DENIED")
            return@synchronized false
        }
        put(ShareStatus(ShareState.STARTING))
        a("CONSENT_GRANTED")
        true
    }

    /** The service is running and the virtual display exists. */
    fun onStarted(frameSource: FrameSource): Boolean = synchronized(lock) {
        if (_status.value.state != ShareState.STARTING) return@synchronized false
        source = frameSource
        put(ShareStatus(ShareState.ACTIVE, startedAt = clock()))
        a("STARTED")
        true
    }

    fun onStartFailed(detail: String) = synchronized(lock) {
        if (_status.value.state == ShareState.IDLE) return@synchronized
        source = null
        put(ShareStatus(ShareState.IDLE, lastStop = StopReason.START_FAILED, detail = detail.take(160)))
        a("START_FAILED", detail.take(160))
    }

    /** UI watchdog: if the service never confirmed within the allowed time, give up instead of showing "starting" forever. */
    fun failIfStillStarting(detail: String = "لم تؤكد الخدمة البدء في الوقت المحدد"): Boolean = synchronized(lock) {
        if (_status.value.state != ShareState.STARTING) return@synchronized false
        source = null
        put(ShareStatus(ShareState.IDLE, lastStop = StopReason.START_FAILED, detail = detail))
        a("START_FAILED", detail)
        true
    }

    /** The user pressed stop (banner, notification or screen). The service performs the release and then calls [onStopped]. */
    fun requestStop(): Boolean = synchronized(lock) {
        val s = _status.value
        if (s.state != ShareState.ACTIVE && s.state != ShareState.STARTING) return@synchronized false
        put(s.copy(state = ShareState.STOPPING))
        a("STOP_REQUESTED")
        true
    }

    /** Final transition. Idempotent: a second call (e.g. callback after user stop) changes nothing. */
    fun onStopped(reason: StopReason, detail: String? = null) = synchronized(lock) {
        val s = _status.value
        if (s.state == ShareState.IDLE) return@synchronized
        source = null
        put(ShareStatus(ShareState.IDLE, lastStop = reason, detail = detail?.take(160), framesTaken = s.framesTaken))
        a("STOPPED", reason.name + (detail?.let { ": ${it.take(120)}" } ?: ""))
    }

    /** One still frame, only while ACTIVE. The UI shows it to the user; nothing is sent anywhere by this call. */
    fun captureFrame(): Result<ImagePart> {
        val src: FrameSource = synchronized(lock) {
            if (_status.value.state != ShareState.ACTIVE) return Result.failure(IllegalStateException("مشاركة الشاشة غير نشطة؛ لا يمكن التقاط لقطة."))
            source ?: return Result.failure(IllegalStateException("لا يوجد مصدر إطارات."))
        }
        val r = src.latestFrame()
        synchronized(lock) {
            // The session may have ended while the frame was being read: never hand out a frame from a dead session.
            if (_status.value.state != ShareState.ACTIVE) return Result.failure(IllegalStateException("انتهت المشاركة أثناء الالتقاط."))
            if (r.isSuccess) {
                put(_status.value.copy(framesTaken = _status.value.framesTaken + 1))
                a("FRAME_CAPTURED", "count=${_status.value.framesTaken}")
            }
        }
        return r
    }

    /** What the assistant may truthfully say about the screen. It never claims to see the screen. */
    fun honestStatusText(): String = honestStatusText(_status.value)

    companion object {
        fun honestStatusText(s: ShareStatus): String = when (s.state) {
            ShareState.IDLE -> "مشاركة الشاشة غير نشطة. لا أرى شاشتك." + (s.lastStop?.let { " آخر ما حدث: ${it.label}" } ?: "")
            ShareState.AWAITING_CONSENT -> "بانتظار موافقتك في نافذة Android. لا أرى شاشتك."
            ShareState.STARTING -> "المشاركة تبدأ الآن ولم تتأكد بعد. لا أرى شاشتك."
            ShareState.ACTIVE -> "المشاركة نشطة، لكنني لا أرى الشاشة باستمرار: لا أطّلع إلا على لقطة تختارها أنت وتؤكد إرسالها. لقطات أُخذت في هذه الجلسة: ${s.framesTaken}."
            ShareState.STOPPING -> "المشاركة تُوقَف الآن. لا أرى شاشتك."
        }
    }
}
