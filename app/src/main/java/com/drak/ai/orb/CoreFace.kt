package com.drak.ai.orb

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val Sky = Color(0xFF4FC3F7); private val Violet = Color(0xFFB388FF); private val Pink = Color(0xFFFF80AB)
private val Amber = Color(0xFFFFC107); private val Red = Color(0xFFFF5252); private val Green = Color(0xFF69F0AE); private val Grey = Color(0xFF90A4AE)

/** Mouth openness 0..1. Uses real TTS word-boundary pulses when [real]; otherwise a gentle estimate (this is NOT lip-sync). */
fun mouthOpen(state: CoreState, level: Float, real: Boolean, t: Float): Float = when (state) {
    CoreState.SPEAKING -> if (real) level.coerceIn(0f, 1f) else 0.25f + 0.35f * abs(sin(t * 2f * PI.toFloat() * 3f))
    CoreState.ERROR -> 0f
    else -> 0f
}

/**
 * Round holographic face (2D canvas, no 3D engine). Every expression comes from [state], which the system sets from real activity.
 * [animated]=false (Lite mode) or app not RESUMED draws one still frame: no infinite animation while in the background.
 */
@Composable
fun CoreFace(state: CoreState, level: Float, levelReal: Boolean, animated: Boolean, size: Dp = 160.dp, modifier: Modifier = Modifier) {
    val owner = LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val ob = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumed = true else if (e == Lifecycle.Event.ON_PAUSE) resumed = false }
        owner.lifecycle.addObserver(ob); onDispose { owner.lifecycle.removeObserver(ob) }
    }
    val live = animated && resumed
    val t: Float
    if (live) { val v by rememberInfiniteTransition(label = "face").animateFloat(0f, 1f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "t"); t = v } else t = 0f

    Canvas(modifier.size(size)) {
        val w = this.size.minDimension; val c = Offset(this.size.width / 2, this.size.height / 2); val r = w / 2 * 0.74f
        val tint = when (state) { CoreState.ERROR -> Red; CoreState.OFFLINE -> Grey; CoreState.WAITING_APPROVAL -> Amber; CoreState.SUCCESS -> Green; else -> Sky }
        val dim = if (state == CoreState.OFFLINE) 0.55f else 1f
        // glow + head
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.35f * dim), Color.Transparent), c, w / 2), w / 2, c)
        drawCircle(Brush.linearGradient(listOf(Sky.copy(alpha = 0.85f * dim), Violet.copy(alpha = 0.8f * dim), Pink.copy(alpha = 0.75f * dim)), Offset(c.x - r, c.y - r), Offset(c.x + r, c.y + r)), r, c)
        drawCircle(Color.White.copy(alpha = 0.55f * dim), r, c, style = Stroke(w * 0.012f))
        // holographic scan line (animated only)
        if (live) { val y = c.y - r + 2 * r * t; val half = kotlin.math.sqrt(maxOf(0f, r * r - (y - c.y) * (y - c.y))); drawLine(Color.White.copy(alpha = 0.18f), Offset(c.x - half, y), Offset(c.x + half, y), strokeWidth = w * 0.012f) }
        // orbiting light + state ring
        val ringR = r * 1.14f
        when (state) {
            CoreState.THINKING -> drawArc(tint, t * 360f, 100f, false, Offset(c.x - ringR, c.y - ringR), Size(ringR * 2, ringR * 2), style = Stroke(w * 0.03f, cap = StrokeCap.Round))
            CoreState.EXECUTING -> for (i in 0 until 8) drawArc(tint.copy(alpha = if (((t * 8).toInt() + i) % 8 < 3) 1f else 0.25f), i * 45f, 28f, false, Offset(c.x - ringR, c.y - ringR), Size(ringR * 2, ringR * 2), style = Stroke(w * 0.03f))
            CoreState.LISTENING -> for (i in 0 until 2) { val p = (t * 1.5f + i * 0.5f) % 1f; drawCircle(tint.copy(alpha = (1f - p) * 0.5f), r + (w / 2 - r) * (1f - p), c, style = Stroke(w * 0.01f)) }
            CoreState.WAITING_APPROVAL -> drawCircle(Amber.copy(alpha = 0.5f + 0.4f * sin(t * 2f * PI.toFloat() * 2f)), ringR, c, style = Stroke(w * 0.025f))
            CoreState.OFFLINE -> drawCircle(Grey, ringR, c, style = Stroke(w * 0.015f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 12f))))
            CoreState.ERROR -> drawCircle(Red.copy(alpha = 0.6f), ringR, c, style = Stroke(w * 0.02f))
            CoreState.SUCCESS -> drawCircle(Green.copy(alpha = 0.7f), ringR, c, style = Stroke(w * 0.02f))
            CoreState.MEETING -> for (i in 0 until 3) { val a = (t + i / 3f) * 2f * PI.toFloat(); drawCircle(tint, w * 0.02f, Offset(c.x + ringR * cos(a), c.y + ringR * sin(a))) }
            else -> { val a = t * 2f * PI.toFloat(); drawCircle(Color.White.copy(alpha = 0.8f), w * 0.018f, Offset(c.x + ringR * cos(a), c.y + ringR * sin(a))) }
        }
        // eyes: blink every ~4 s (animated only)
        val blink = live && (t % 1f) in 0.94f..0.99f
        val happy = state == CoreState.SUCCESS
        val ey = c.y - r * 0.18f; val ex = r * 0.38f
        val eyeH = when { blink -> r * 0.03f; state == CoreState.LISTENING -> r * 0.3f; state == CoreState.OFFLINE -> r * 0.1f; else -> r * 0.22f }
        val look = if (state == CoreState.THINKING) Offset(r * 0.06f, -r * 0.06f) else Offset.Zero
        listOf(-1f, 1f).forEach { s ->
            val e = Offset(c.x + s * ex, ey)
            if (happy) drawArc(Color.White, 200f, 140f, false, Offset(e.x - r * 0.12f, e.y - r * 0.08f), Size(r * 0.24f, r * 0.24f), style = Stroke(w * 0.022f, cap = StrokeCap.Round))
            else { drawOval(Color.White, Offset(e.x - r * 0.13f, e.y - eyeH / 2), Size(r * 0.26f, eyeH)); if (!blink) drawCircle(Color(0xFF1A237E), r * 0.06f, e + look) }
            if (state == CoreState.WAITING_APPROVAL) drawLine(Color.White.copy(alpha = 0.8f), Offset(e.x - r * 0.13f, e.y - r * 0.24f), Offset(e.x + r * 0.13f, e.y - r * 0.28f - s * 0.02f * r), strokeWidth = w * 0.014f, cap = StrokeCap.Round)
        }
        // mouth
        val my = c.y + r * 0.38f; val open = mouthOpen(state, level, levelReal, t)
        when {
            open > 0.05f -> drawOval(Color(0xFF311B92).copy(alpha = 0.9f), Offset(c.x - r * 0.2f, my - r * 0.04f), Size(r * 0.4f, r * (0.06f + 0.22f * open)))
            state == CoreState.ERROR || state == CoreState.OFFLINE -> drawLine(Color.White, Offset(c.x - r * 0.15f, my + r * 0.04f), Offset(c.x + r * 0.15f, my + r * 0.04f), strokeWidth = w * 0.018f, cap = StrokeCap.Round)
            else -> drawArc(Color.White, 20f, 140f, false, Offset(c.x - r * 0.2f, my - r * 0.14f), Size(r * 0.4f, r * 0.26f), style = Stroke(w * (if (happy) 0.026f else 0.018f), cap = StrokeCap.Round))
        }
    }
}
