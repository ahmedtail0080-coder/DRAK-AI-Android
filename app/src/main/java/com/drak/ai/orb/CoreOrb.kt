package com.drak.ai.orb

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val Blue = Color(0xFF2979FF)
private val Ice = Color(0xFFE3F2FF)
private val Red = Color(0xFFFF5252)

/**
 * DRAK Core: white/blue circular core.
 *  IDLE: slow breathing | LISTENING: inward-pulsing rings | THINKING: rotating arc
 *  SPEAKING: outward sound waves (amplitude = real [level] if available, otherwise a fixed gentle wave)
 *  EXECUTING: segmented spinner | ERROR: red core.
 * [animated]=false (Lite mode) draws a static frame per state: no infinite animation, no battery drain.
 */
@Composable
fun CoreOrb(state: CoreState, level: Float, animated: Boolean, size: Dp = 180.dp, modifier: Modifier = Modifier) {
    val t: Float
    if (animated) {
        val inf = rememberInfiniteTransition(label = "core")
        val v by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "t")
        t = v
    } else t = 0f

    Box(modifier.size(size)) {
        Canvas(Modifier.size(size)) {
            val c = Offset(this.size.width / 2, this.size.height / 2)
            val base = this.size.minDimension / 2
            val coreColor = when (state) { CoreState.ERROR -> Red; CoreState.OFFLINE -> Color(0xFF90A4AE); else -> Blue }
            val breathe = if (state == CoreState.IDLE) 1f + 0.04f * kotlin.math.sin(t * 6.2832f) else 1f
            val coreR = base * 0.42f * breathe

            // waves
            val amp = if (level > 0f) level else 0.5f
            when (state) {
                CoreState.SPEAKING -> for (i in 0 until 3) {
                    val p = (t + i / 3f) % 1f
                    drawCircle(coreColor.copy(alpha = (1f - p) * 0.55f), coreR + (base - coreR) * p * (0.5f + amp / 2f), c, style = Stroke(3f))
                }
                CoreState.LISTENING -> for (i in 0 until 3) {
                    val p = 1f - ((t + i / 3f) % 1f)
                    drawCircle(coreColor.copy(alpha = (1f - p) * 0.5f), coreR + (base - coreR) * p, c, style = Stroke(3f))
                }
                CoreState.THINKING -> drawArc(
                    coreColor, startAngle = t * 360f, sweepAngle = 100f, useCenter = false,
                    topLeft = Offset(c.x - base * 0.8f, c.y - base * 0.8f), size = Size(base * 1.6f, base * 1.6f),
                    style = Stroke(8f, cap = StrokeCap.Round),
                )
                CoreState.EXECUTING -> for (i in 0 until 8) drawArc(
                    coreColor.copy(alpha = if (((t * 8).toInt() + i) % 8 < 3) 1f else 0.25f),
                    startAngle = i * 45f, sweepAngle = 28f, useCenter = false,
                    topLeft = Offset(c.x - base * 0.8f, c.y - base * 0.8f), size = Size(base * 1.6f, base * 1.6f),
                    style = Stroke(9f, cap = StrokeCap.Butt),
                )
                CoreState.ERROR -> drawCircle(Red.copy(alpha = 0.35f), base * 0.85f, c, style = Stroke(4f))
                CoreState.IDLE -> drawCircle(Ice.copy(alpha = 0.25f), base * 0.8f, c, style = Stroke(2f))
                CoreState.OFFLINE -> drawCircle(
                    coreColor.copy(alpha = 0.6f), base * 0.8f, c,
                    style = Stroke(3f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 12f))),
                )
                CoreState.MEETING -> for (i in 0 until 3) {
                    val a = (t + i / 3f) * 6.2832f
                    drawCircle(coreColor, 9f, Offset(c.x + base * 0.8f * kotlin.math.cos(a), c.y + base * 0.8f * kotlin.math.sin(a)))
                }
                else -> {}   // SUCCESS / WAITING_APPROVAL are drawn by CoreFace (this older orb is kept for reference)
            }
            drawCircle(Brush.radialGradient(listOf(Color.White, coreColor), center = c, radius = coreR), coreR, c)
        }
    }
}
