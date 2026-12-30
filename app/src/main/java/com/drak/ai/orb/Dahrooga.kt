package com.drak.ai.orb

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val Pearl = Color(0xFFF6F8FF); private val PearlShade = Color(0xFFC9D4F2); private val Ring = Color(0xFF2F8CFF)
private val EyeA = Color(0xFF3DDC84); private val EyeB = Color(0xFF0A7A3F); private val Blonde = Color(0xFFF2D06B); private val BlondeDark = Color(0xFFD9AE3E)
private val Mouth = Color(0xFF4A2A6B); private val Blush = Color(0xFFFF8FB1)

/** Stable facial targets; Compose animates between them instead of snapping expressions. */
fun dahroogaEyeScale(mood: Mood): Float = when (mood) {
    Mood.LISTENING -> 1.12f
    Mood.CURIOUS -> 1.18f
    Mood.SERIOUS -> 0.8f
    Mood.OFFLINE -> 0.45f
    Mood.ERROR -> 0.85f
    else -> 1f
}

/** Pupil target in face-radius units (not pixels), so the same expression scales on every screen. */
fun dahroogaEyeLook(mood: Mood): Offset = when (mood) {
    Mood.CURIOUS -> Offset(0.04f, -0.02f)
    Mood.THINKING -> Offset(0.07f, -0.08f)
    Mood.OFFLINE -> Offset(0f, 0.04f)
    else -> Offset.Zero
}

/** Head-tilt target in degrees. Idle sway is kept separate and stops in Lite mode. */
fun dahroogaTilt(mood: Mood): Float = when (mood) {
    Mood.CURIOUS -> 7f
    Mood.CONFUSED -> -9f
    Mood.THINKING -> 3f
    else -> 0f
}

/** Mouth openness 0..1. Real word-boundary pulses when [real]; otherwise a gentle estimate (NOT lip-sync). */
fun dahroogaMouth(mood: Mood, level: Float, real: Boolean, t: Float): Float = when (mood) {
    Mood.SPEAKING -> if (real) level.coerceIn(0.2f, 1f) else 0.25f + 0.35f * abs(sin(t * 2f * PI.toFloat() * 3f))
    Mood.LAUGH -> 0.55f // an expression, not speech: the mouth never moves like talking without real sound
    Mood.CURIOUS -> 0.18f
    else -> 0f
}

/**
 * Dahrooga: a floating pearl-white sphere with a round face, large green eyes, two tiny blond tufts, small blue tech rings on both sides
 * and a blue light ring underneath. No arms, legs or body. 2D canvas only (no 3D engine, no bitmaps: zero asset memory).
 * [animated]=false (Lite mode) or app not RESUMED draws one still frame: no infinite animation in the background.
 */
@Composable
fun DahroogaFace(mood: Mood, level: Float, levelReal: Boolean, animated: Boolean, size: Dp = 160.dp, modifier: Modifier = Modifier, gaze: com.drak.ai.camera.Gaze? = null) {
    val owner = LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val ob = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumed = true else if (e == Lifecycle.Event.ON_PAUSE) resumed = false }
        owner.lifecycle.addObserver(ob); onDispose { owner.lifecycle.removeObserver(ob) }
    }
    val live = animated && resumed
    // Short finite transitions remain enabled in Lite mode; infinite motion still obeys Lite/lifecycle.
    val faceTransition: FiniteAnimationSpec<Float> = if (resumed) tween(210, easing = FastOutSlowInEasing) else snap()
    val eyeScaleTarget = dahroogaEyeScale(mood)
    val eyeScale by animateFloatAsState(eyeScaleTarget, animationSpec = faceTransition, label = "eyeScale")
    val lookTarget = dahroogaEyeLook(mood)
    val lookX by animateFloatAsState(lookTarget.x, animationSpec = faceTransition, label = "lookX")
    val lookY by animateFloatAsState(lookTarget.y, animationSpec = faceTransition, label = "lookY")
    val tiltTarget = dahroogaTilt(mood)
    val smoothTilt by animateFloatAsState(tiltTarget, animationSpec = faceTransition, label = "headTilt")
    val trackedX by animateFloatAsState(gaze?.x ?: 0f, animationSpec = if (resumed) tween(180) else snap(), label = "trackedX")
    val trackedY by animateFloatAsState(gaze?.y ?: 0f, animationSpec = if (resumed) tween(180) else snap(), label = "trackedY")
    val t: Float
    if (live) { val v by rememberInfiniteTransition(label = "dahrooga").animateFloat(0f, 1f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "t"); t = v } else t = 0f

    val blinkNow = live && ((t % 1f) in 0.94f..0.985f || (t % 1f) in 0.46f..0.49f) && mood != Mood.OFFLINE
    val blinkScale by animateFloatAsState(
        if (blinkNow) 0.08f else 1f,
        animationSpec = if (resumed) tween(90, easing = FastOutSlowInEasing) else snap(),
        label = "blink",
    )
    val mouthOpen by animateFloatAsState(
        dahroogaMouth(mood, level, levelReal, t),
        animationSpec = if (resumed) tween(if (levelReal) 75 else 150, easing = LinearOutSlowInEasing) else snap(),
        label = "mouth",
    )

    Canvas(modifier.size(size).semantics { contentDescription = "دحروجة: ${mood.label}" }) {
        val w = this.size.minDimension
        val bobAmp = when (mood) { Mood.LAUGH, Mood.JOY -> 0.03f; Mood.SPEAKING -> 0.022f; else -> 0.015f }
        val bobSpeed = if (mood == Mood.LAUGH) 3f else 1f
        val bob = if (live) sin(t * 2f * PI.toFloat() * bobSpeed) * w * bobAmp else 0f
        // light expressive head tilt (only while animating)
        val tilt = if (!live) 0f else smoothTilt + if (mood == Mood.CURIOUS || mood == Mood.CONFUSED || mood == Mood.THINKING) 0f else sin(t * 2f * PI.toFloat() * 0.5f) * 1.5f
        rotate(tilt, Offset(this.size.width / 2, this.size.height / 2)) {
        val c = Offset(this.size.width / 2, this.size.height / 2 - w * 0.04f + bob)
        val r = w * 0.36f
        val tint = when (mood) { Mood.ERROR -> Color(0xFFFF5252); Mood.OFFLINE -> Color(0xFF90A4AE); Mood.SERIOUS -> Color(0xFFFFC107); Mood.JOY, Mood.LAUGH, Mood.WELCOME -> Color(0xFF69F0AE); else -> Ring }
        val dim = if (mood == Mood.OFFLINE) 0.6f else 1f

        // light ring underneath (shadow of a floating object; does not bob)
        val gy = this.size.height / 2 - w * 0.04f + r * 1.28f
        drawOval(Brush.radialGradient(listOf(tint.copy(alpha = 0.55f * dim), Color.Transparent), Offset(c.x, gy), r * 0.9f), Offset(c.x - r * 0.9f, gy - r * 0.16f), Size(r * 1.8f, r * 0.32f))
        drawOval(tint.copy(alpha = 0.85f * dim), Offset(c.x - r * 0.62f, gy - r * 0.07f), Size(r * 1.24f, r * 0.14f), style = Stroke(w * 0.012f))

        // side tech rings
        listOf(-1f, 1f).forEach { s ->
            val sc = Offset(c.x + s * r * 1.12f, c.y + r * 0.02f)
            drawCircle(Ring.copy(alpha = 0.9f * dim), r * 0.17f, sc, style = Stroke(w * 0.014f))
            drawCircle(Ring.copy(alpha = 0.5f * dim), r * 0.26f, sc, style = Stroke(w * 0.006f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
            drawCircle(Color.White.copy(alpha = 0.9f * dim), r * 0.05f, sc)
        }

        // tufts (two small blond locks); they wiggle only when happy and animated
        val wig = if (live && (mood == Mood.JOY || mood == Mood.LAUGH || mood == Mood.WELCOME)) sin(t * 2f * PI.toFloat() * 4f) * r * 0.05f else 0f
        fun tuft(x: Float, lean: Float, h: Float, col: Color) {
            val base = Offset(c.x + x, c.y - r * 0.97f)
            val p = Path().apply {
                moveTo(base.x - r * 0.07f, base.y)
                quadraticBezierTo(base.x + lean * 0.4f + wig, base.y - h * 0.6f, base.x + lean + wig, base.y - h)
                quadraticBezierTo(base.x + r * 0.09f + lean * 0.3f, base.y - h * 0.5f, base.x + r * 0.07f, base.y)
                close()
            }
            drawPath(p, col)
        }
        tuft(-r * 0.02f, r * 0.20f, r * 0.34f, Blonde)
        tuft(-r * 0.10f, -r * 0.12f, r * 0.24f, BlondeDark)

        // pearl sphere
        drawCircle(Brush.radialGradient(listOf(Color.White, Pearl, PearlShade.copy(alpha = dim)), Offset(c.x - r * 0.3f, c.y - r * 0.4f), r * 1.5f), r, c)
        drawCircle(Color.White.copy(alpha = 0.8f), r, c, style = Stroke(w * 0.008f))
        drawOval(Color.White.copy(alpha = 0.75f), Offset(c.x - r * 0.68f, c.y - r * 0.8f), Size(r * 0.42f, r * 0.2f))
        if (mood == Mood.OFFLINE) drawCircle(Color(0xFF90A4AE).copy(alpha = 0.25f), r, c)

        // state ring around the head (real activity only)
        val ringR = r * 1.2f
        when (mood) {
            Mood.THINKING -> drawArc(tint, t * 360f, 90f, false, Offset(c.x - ringR, c.y - ringR), Size(ringR * 2, ringR * 2), style = Stroke(w * 0.016f, cap = StrokeCap.Round))
            Mood.LISTENING -> for (i in 0 until 2) { val p = (t * 1.5f + i * 0.5f) % 1f; drawCircle(tint.copy(alpha = (1f - p) * 0.5f), r + (ringR - r) * (0.4f + p), c, style = Stroke(w * 0.008f)) }
            Mood.SERIOUS -> drawCircle(tint.copy(alpha = 0.7f), ringR, c, style = Stroke(w * 0.012f))
            Mood.ERROR -> drawCircle(tint.copy(alpha = 0.7f), ringR, c, style = Stroke(w * 0.012f))
            Mood.OFFLINE -> drawCircle(tint, ringR, c, style = Stroke(w * 0.008f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))))
            else -> {}
        }

        // eyes
        val blink = blinkNow
        val ex = r * 0.37f; val ey = c.y - r * 0.08f
        val drift = if (live && (mood == Mood.IDLE || mood == Mood.WELCOME || mood == Mood.JOY || mood == Mood.SPEAKING)) Offset(sin(t * 2f * PI.toFloat()) * r * 0.05f, cos(t * 2f * PI.toFloat() * 0.5f) * r * 0.03f) else Offset.Zero
        // a real face position (opt-in tracking) overrides the idle drift; otherwise she looks around on her own
        val look = if (gaze != null && mood != Mood.OFFLINE) Offset(trackedX * r * 0.09f, trackedY * r * 0.07f) else Offset(lookX * r, lookY * r) + drift
        val happyEyes = mood == Mood.JOY || mood == Mood.LAUGH || mood == Mood.WELCOME
        listOf(-1f, 1f).forEach { s ->
            val e = Offset(c.x + s * ex, ey)
            val ew = r * 0.30f; val eh = r * 0.38f * eyeScale * blinkScale
            if (happyEyes) {
                drawArc(EyeB, 200f, 140f, false, Offset(e.x - ew * 0.55f, e.y - eh * 0.25f), Size(ew * 1.1f, eh * 0.9f), style = Stroke(w * 0.028f, cap = StrokeCap.Round))
            } else {
                drawOval(Brush.verticalGradient(listOf(EyeA, EyeB), e.y - eh / 2, e.y + eh / 2), Offset(e.x - ew / 2, e.y - eh / 2), Size(ew, eh))
                if (!blink) {
                    drawCircle(Color(0xFF05260F), ew * (if (mood == Mood.CURIOUS) 0.3f else 0.22f), e + look)
                    drawCircle(Color.White, ew * 0.09f, Offset(e.x - ew * 0.14f + look.x, e.y - eh * 0.2f + look.y))
                }
                if (mood == Mood.OFFLINE) drawRect(Pearl.copy(alpha = 0.9f), Offset(e.x - ew / 2, e.y - eh / 2 - 1f), Size(ew, eh * 0.55f))
            }
            // brows
            val bx = e.x - ew * 0.6f; val by = e.y - r * 0.30f
            when (mood) {
                Mood.SERIOUS, Mood.ERROR -> drawLine(Color(0xFF455A64), Offset(bx, by + s * r * 0.03f), Offset(bx + ew * 1.2f, by - s * r * 0.03f), w * 0.014f, StrokeCap.Round)
                Mood.CURIOUS -> drawLine(Color(0xFF455A64), Offset(bx, by - r * 0.06f), Offset(bx + ew * 1.2f, by - r * 0.08f), w * 0.012f, StrokeCap.Round)
                Mood.CONFUSED -> drawLine(Color(0xFF455A64), Offset(bx, by - (if (s < 0) r * 0.1f else -r * 0.01f)), Offset(bx + ew * 1.2f, by - (if (s < 0) r * 0.13f else 0f)), w * 0.012f, StrokeCap.Round)
                Mood.THINKING -> if (s > 0) drawLine(Color(0xFF455A64), Offset(bx, by - r * 0.05f), Offset(bx + ew * 1.2f, by - r * 0.1f), w * 0.012f, StrokeCap.Round)
                else -> {}
            }
        }
        if (mood == Mood.JOY || mood == Mood.WELCOME || mood == Mood.LAUGH) listOf(-1f, 1f).forEach { s -> drawCircle(Blush.copy(alpha = 0.45f), r * 0.1f, Offset(c.x + s * r * 0.58f, c.y + r * 0.26f)) }

        // mouth
        val my = c.y + r * 0.40f; val open = mouthOpen
        when {
            open > 0.05f -> drawOval(Mouth, Offset(c.x - r * (0.12f + 0.1f * open), my - r * 0.03f), Size(r * (0.24f + 0.2f * open), r * (0.05f + 0.26f * open)))
            mood == Mood.ERROR || mood == Mood.OFFLINE -> drawArc(Mouth, 200f, 140f, false, Offset(c.x - r * 0.14f, my - r * 0.02f), Size(r * 0.28f, r * 0.2f), style = Stroke(w * 0.014f, cap = StrokeCap.Round))
            mood == Mood.SERIOUS -> drawLine(Mouth, Offset(c.x - r * 0.13f, my + r * 0.04f), Offset(c.x + r * 0.13f, my + r * 0.04f), w * 0.014f, StrokeCap.Round)
            mood == Mood.CONFUSED -> drawLine(Mouth, Offset(c.x - r * 0.12f, my + r * 0.06f), Offset(c.x + r * 0.12f, my + r * 0.01f), w * 0.014f, StrokeCap.Round)
            mood == Mood.JOY || mood == Mood.WELCOME -> drawArc(Mouth, 10f, 160f, false, Offset(c.x - r * 0.2f, my - r * 0.14f), Size(r * 0.4f, r * 0.3f), style = Stroke(w * 0.022f, cap = StrokeCap.Round))
            else -> drawArc(Mouth, 20f, 140f, false, Offset(c.x - r * 0.14f, my - r * 0.1f), Size(r * 0.28f, r * 0.18f), style = Stroke(w * 0.014f, cap = StrokeCap.Round))
        }
        }
    }
}
