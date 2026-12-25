package com.drak.ai.camera

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure (no Android classes) state machine for the camera "vision" screen, so every rule is unit-testable on the JVM.
 *
 * STOPPED -> REQUESTING_PERMISSION -> RUNNING <-> SWITCHING ; RUNNING -> CAPTURING -> RUNNING ; any -> STOPPED / ERROR
 *
 * Rules:
 *  - The camera runs only after an explicit user start; leaving the screen or the app always ends in STOPPED (no background camera).
 *  - One session at a time and one lens at a time: switching = release the old lens, then bind the new one. Dual capture is never assumed.
 *  - A lens the device does not have can never be selected; with no camera at all the state is UNAVAILABLE.
 *  - A capture only produces a local image; sending anything to a provider is a separate, confirmed step outside this class.
 */
enum class Lens { BACK, FRONT }
enum class VisionState { STOPPED, REQUESTING_PERMISSION, RUNNING, SWITCHING, CAPTURING, ERROR, UNAVAILABLE }

data class VisionStatus(
    val state: VisionState = VisionState.STOPPED,
    val lens: Lens = Lens.BACK,
    val available: Set<Lens> = setOf(Lens.BACK, Lens.FRONT),
    val message: String? = null,
    val captures: Int = 0,
) {
    val cameraOn: Boolean get() = state == VisionState.RUNNING || state == VisionState.SWITCHING || state == VisionState.CAPTURING
    /** Anything that may hold the camera must be visibly indicated. */
    val mustShowIndicator: Boolean get() = cameraOn || state == VisionState.REQUESTING_PERMISSION
}

class VisionController(private val audit: (String, String) -> Unit = { _, _ -> }) {
    private val lock = Any()
    private val _status = MutableStateFlow(VisionStatus())
    val status: StateFlow<VisionStatus> = _status.asStateFlow()
    private fun put(s: VisionStatus) { _status.value = s }
    private fun a(stage: String, detail: String = "") { runCatching { audit(stage, detail) } }

    /** What the hardware reports. Called each time the screen opens (a camera can disappear). */
    fun setAvailable(lenses: Set<Lens>) = synchronized(lock) {
        val s = _status.value
        if (lenses.isEmpty()) {
            put(s.copy(state = VisionState.UNAVAILABLE, available = lenses, message = "لا توجد كاميرا متاحة على هذا الجهاز"))
        } else {
            val lens = if (s.lens in lenses) s.lens else lenses.first()
            val st = if (s.state == VisionState.UNAVAILABLE) VisionState.STOPPED else s.state
            put(s.copy(state = st, available = lenses, lens = lens, message = if (st == VisionState.STOPPED) null else s.message))
        }
    }

    fun requestStart(lens: Lens? = null): Boolean = synchronized(lock) {
        val s = _status.value
        if (s.state != VisionState.STOPPED && s.state != VisionState.ERROR) return@synchronized false
        val l = lens ?: s.lens
        if (l !in s.available) { put(s.copy(state = VisionState.ERROR, message = "هذه الكاميرا غير متوفرة على الجهاز")); return@synchronized false }
        put(s.copy(state = VisionState.REQUESTING_PERMISSION, lens = l, message = null))
        a("CAMERA_START_REQUESTED", l.name)
        true
    }

    /** Result of the system permission check/dialog. True = the caller may bind the camera. */
    fun onPermissionResult(granted: Boolean): Boolean = synchronized(lock) {
        val s = _status.value
        if (s.state != VisionState.REQUESTING_PERMISSION) return@synchronized false
        if (!granted) {
            put(s.copy(state = VisionState.STOPPED, message = "إذن الكاميرا مرفوض؛ لم تُشغَّل الكاميرا"))
            a("CAMERA_PERMISSION_DENIED"); return@synchronized false
        }
        true
    }

    fun onBound(): Boolean = synchronized(lock) {
        val s = _status.value
        if (s.state != VisionState.REQUESTING_PERMISSION && s.state != VisionState.SWITCHING) return@synchronized false
        put(s.copy(state = VisionState.RUNNING, message = null))
        a("CAMERA_STARTED", s.lens.name); true
    }

    /** Returns the lens to bind next (the caller must first release the current one), or null when switching is not possible. */
    fun beginSwitch(): Lens? = synchronized(lock) {
        val s = _status.value
        if (s.state != VisionState.RUNNING) return@synchronized null
        val next = if (s.lens == Lens.BACK) Lens.FRONT else Lens.BACK
        if (next !in s.available) { put(s.copy(message = "الكاميرا الأخرى غير متوفرة")); return@synchronized null }
        put(s.copy(state = VisionState.SWITCHING, lens = next, message = null))
        a("CAMERA_SWITCHED", next.name); next
    }

    fun beginCapture(): Boolean = synchronized(lock) {
        val s = _status.value
        if (s.state != VisionState.RUNNING) return@synchronized false
        put(s.copy(state = VisionState.CAPTURING)); true
    }

    fun endCapture(ok: Boolean, error: String? = null) = synchronized(lock) {
        val s = _status.value
        if (s.state != VisionState.CAPTURING) return@synchronized
        put(s.copy(state = VisionState.RUNNING, captures = s.captures + if (ok) 1 else 0, message = if (ok) null else (error ?: "تعذّر الالتقاط")))
        if (ok) a("CAMERA_CAPTURED", "count=${s.captures + 1}")
    }

    /** User left the screen, pressed stop, or the app went to the background. Idempotent. */
    fun stop(reason: String = "user") = synchronized(lock) {
        val s = _status.value
        if (s.state == VisionState.STOPPED || s.state == VisionState.UNAVAILABLE) return@synchronized
        put(s.copy(state = VisionState.STOPPED, message = null))
        a("CAMERA_STOPPED", reason)
    }

    fun onPermissionRevoked() = synchronized(lock) {
        val s = _status.value
        if (s.state == VisionState.STOPPED || s.state == VisionState.UNAVAILABLE) return@synchronized
        put(s.copy(state = VisionState.STOPPED, message = "سُحب إذن الكاميرا؛ أُوقفت الكاميرا"))
        a("CAMERA_PERMISSION_REVOKED")
    }

    /** Camera disconnected / in use by another app / hardware error. */
    fun onCameraError(detail: String) = synchronized(lock) {
        val s = _status.value
        if (s.state == VisionState.STOPPED || s.state == VisionState.UNAVAILABLE) return@synchronized
        put(s.copy(state = VisionState.ERROR, message = detail.take(120)))
        a("CAMERA_ERROR", detail.take(120))
    }
}

/**
 * "Interactive vision" mode: after an explicit, time-limited consent for ONE provider, a still is analysed every [intervalMs]
 * (never every video frame). Ends by itself after [maxDurationMs]. Pure logic; the screen performs the capture/analysis.
 */
class LiveVisionPolicy(
    val intervalMs: Long,
    val maxDurationMs: Long = DEFAULT_MAX_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var providerId: String? = null
    private var startedAt = 0L
    private var lastSent = Long.MIN_VALUE
    private var busy = false
    var sent = 0; private set

    val active: Boolean get() = providerId != null
    val consentedProvider: String? get() = providerId

    fun start(provider: String): Boolean {
        if (active || provider.isBlank()) return false
        providerId = provider; startedAt = clock(); lastSent = Long.MIN_VALUE; busy = false; sent = 0
        return true
    }

    fun expired(): Boolean = active && clock() - startedAt >= maxDurationMs

    /** True at most once per interval, never while the previous analysis is still running, never after expiry/stop. */
    fun tryBeginSend(): Boolean {
        if (!active) return false
        if (expired()) { stop(); return false }
        if (busy) return false
        val now = clock()
        if (lastSent != Long.MIN_VALUE && now - lastSent < intervalMs) return false
        busy = true; lastSent = now; return true
    }

    fun endSend(ok: Boolean) { busy = false; if (ok) sent++ }
    fun stop() { providerId = null; busy = false }

    companion object {
        const val DEFAULT_MAX_MS = 5 * 60 * 1000L
        fun intervalFor(lowRam: Boolean) = if (lowRam) 8_000L else 5_000L
    }
}
