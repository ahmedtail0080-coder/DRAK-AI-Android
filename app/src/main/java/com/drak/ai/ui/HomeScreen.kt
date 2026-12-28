package com.drak.ai.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.orb.CoreState

private val Navy0 = Color(0xFF070E12)
private val Navy1 = Color(0xFF0E1B22)
private val Violet = Color(0xFF174545)
private val Cyan = Color(0xFF72DCC0)
private val Blue = Color(0xFF2C7280)
private val Purple = Color(0xFF8C9CFF)

/**
 * Calm home: Dahrooga centred over a holographic portal, one status line, one greeting card,
 * one primary action (chat) and one secondary meeting action and a bottom bar with three small controls. Everything else lives in the other
 * sections. Animation is skipped in lite mode; the mic never starts by itself (it asks through the normal flow).
 */
@Composable
fun HomeScreen(
    vm: MeetingViewModel, lite: Boolean,
    onMeeting: () -> Unit, onChat: () -> Unit, onFiles: () -> Unit, onSettings: () -> Unit, onMic: () -> Unit,
) {
    val state by vm.core.state.collectAsState()
    val level by vm.core.level.collectAsState()
    val levelReal by vm.core.levelReal.collectAsState()
    val hs = HomeStatus.of(state)
    val t = rememberInfiniteTransition(label = "home")
    val pulse by (if (lite) remember { mutableStateOf(0f) } else t.animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "p"))
    val phase by (if (lite) remember { mutableStateOf(0f) } else t.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "w"))
    val talking = state == CoreState.LISTENING || state == CoreState.SPEAKING

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Navy0, Navy1, Violet.copy(alpha = 0.55f), Navy0)))) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            // header
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DRAK AI", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                    Text("مساعدك الذكي الشخصي", color = Color(0xFFA6BDC3), fontSize = 13.sp)
                }
                RoundIcon("الإعدادات", onSettings, 44.dp) { GearIcon(it) }
            }
            Spacer(Modifier.weight(0.35f))
            // character + portal
            BoxWithConstraints(Modifier.fillMaxWidth().weight(3f), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) { drawPortal(pulse, lite) }
                // Size is constrained by both the available width and height, so the orb cannot spill off small phones.
                val orbSize = minOf(maxWidth * 0.60f, maxHeight * 0.72f, 180.dp)
                CharacterFace(vm.container, state, level, levelReal, animated = !lite, size = orbSize)
            }
            // status chip
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0x33203A8C)).border(1.dp, Cyan.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 6.dp).semantics { contentDescription = "حالة دحروجة: ${hs.label}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (hs == HomeState.OFFLINE || hs == HomeState.ERROR) Color(0xFFFF7A7A) else Cyan))
                Spacer(Modifier.width(8.dp))
                Text(hs.label, color = Color.White, fontSize = 14.sp)
            }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(Color(0x22183A9C))
                    .border(1.dp, Blue.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("مرحبًا، أنا دحروجة 👋", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("تحدث معي كتابةً أو بالصوت، أو افتح غرفة الاجتماعات.", color = Color(0xFFE1F3F0), fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onChat,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(24.dp)
            ) {
                Text("ابدأ محادثة مع دحروجة", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onMeeting,
                modifier = Modifier.fillMaxWidth().height(48.dp)
                    .semantics { role = Role.Button; contentDescription = "اجتمع" },
                shape = RoundedCornerShape(22.dp)
            ) {
                Text("غرفة الاجتماعات", fontSize = 15.sp)
            }
            Spacer(Modifier.height(8.dp))
            // bottom bar: files · waveform · mic
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon("الملفات", onFiles, 52.dp) { FolderIcon(it) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val bars = HomeStatus.bars(21, if (levelReal) level else if (talking) 0.6f else 0f, talking && !lite, phase)
                    Canvas(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 14.dp)) {
                        val w = size.width / (bars.size * 2f)
                        bars.forEachIndexed { i, h ->
                            val x = (i * 2 + 1) * w
                            val hh = size.height * h
                            drawLine(Brush.verticalGradient(listOf(Cyan, Purple)), Offset(x, (size.height - hh) / 2), Offset(x, (size.height + hh) / 2), strokeWidth = w, cap = StrokeCap.Round)
                        }
                    }
                    Text(if (state == CoreState.LISTENING) "في وضع الاستماع…" else "اضغط الميكروفون وتحدث", color = Color(0xFFA6BDC3), fontSize = 12.sp)
                }
                RoundIcon("الميكروفون", onMic, 62.dp, Purple) { MicIcon(it) }
            }
        }
    }
}

@Composable
private fun RoundIcon(desc: String, onClick: () -> Unit, size: androidx.compose.ui.unit.Dp, ring: Color = Blue, icon: @Composable (Color) -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color(0x33182A6E)).border(1.5.dp, ring.copy(alpha = 0.8f), CircleShape)
            .semantics { role = Role.Button; contentDescription = desc }.clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { icon(Color.White) }
}

@Composable private fun GearIcon(c: Color) = Canvas(Modifier.size(24.dp)) {
    val r = size.minDimension / 2; val ctr = center
    drawCircle(c, r * 0.42f, ctr, style = Stroke(r * 0.2f))
    for (i in 0 until 8) { val a = Math.toRadians(i * 45.0); drawLine(c, ctr + Offset((Math.cos(a) * r * 0.62).toFloat(), (Math.sin(a) * r * 0.62).toFloat()), ctr + Offset((Math.cos(a) * r * 0.95).toFloat(), (Math.sin(a) * r * 0.95).toFloat()), r * 0.22f, StrokeCap.Round) }
}
@Composable private fun FolderIcon(c: Color) = Canvas(Modifier.size(26.dp)) {
    drawRoundRect(c, Offset(0f, size.height * 0.2f), Size(size.width, size.height * 0.65f), CornerRadius(5f, 5f), style = Stroke(3f))
    drawLine(c, Offset(0f, size.height * 0.2f), Offset(size.width * 0.4f, size.height * 0.2f), 3f, StrokeCap.Round)
    drawLine(c, Offset(size.width * 0.15f, size.height * 0.5f), Offset(size.width * 0.85f, size.height * 0.5f), 3f, StrokeCap.Round)
}
@Composable private fun MicIcon(c: Color) = Canvas(Modifier.size(30.dp)) {
    val w = size.width; val h = size.height
    drawRoundRect(c, Offset(w * 0.35f, 0f), Size(w * 0.3f, h * 0.55f), CornerRadius(w * 0.15f, w * 0.15f), style = Stroke(3f))
    drawArc(c, 0f, 180f, false, Offset(w * 0.2f, h * 0.25f), Size(w * 0.6f, h * 0.5f), style = Stroke(3f, cap = StrokeCap.Round))
    drawLine(c, Offset(w / 2, h * 0.75f), Offset(w / 2, h * 0.95f), 3f, StrokeCap.Round)
    drawLine(c, Offset(w * 0.3f, h * 0.95f), Offset(w * 0.7f, h * 0.95f), 3f, StrokeCap.Round)
}

/** Concentric elliptical rings under the character plus a soft halo behind it. Cheap: 5 strokes + 1 gradient. */
private fun DrawScope.drawPortal(pulse: Float, lite: Boolean) {
    val cx = size.width / 2; val cy = size.height * 0.5f
    drawCircle(Brush.radialGradient(listOf(Blue.copy(alpha = 0.35f), Color.Transparent), Offset(cx, cy), size.width * 0.5f), size.width * 0.5f, Offset(cx, cy))
    val baseY = size.height * 0.92f
    for (i in 0 until 5) {
        val f = if (lite) i / 5f else ((i / 5f + pulse) % 1f)
        val rw = size.width * (0.18f + 0.42f * f); val rh = rw * 0.18f
        drawOval(Cyan.copy(alpha = (1f - f) * 0.7f), Offset(cx - rw, baseY - rh), Size(rw * 2, rh * 2), style = Stroke(2.5f))
    }
    drawCircle(Cyan.copy(alpha = 0.25f), size.width * 0.42f, Offset(cx, cy), style = Stroke(2f))
}
