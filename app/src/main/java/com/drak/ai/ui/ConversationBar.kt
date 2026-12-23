package com.drak.ai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.voice.ConvPhase
import com.drak.ai.voice.ConversationLoop

/** Always visible on every screen while a continuous voice conversation runs (and the reason it ended, until dismissed). One tap stops it and the microphone. */
@Composable
fun ConversationBar(loop: ConversationLoop, onStop: () -> Unit) {
    val ui by loop.ui.collectAsState()
    var seenReason by remember { mutableStateOf<String?>(null) }
    if (ui.active) {
        seenReason = null
        Row(Modifier.fillMaxWidth().background(Color(0xFF4A148C)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (ui.phase) { ConvPhase.LISTENING -> "🎙 محادثة صوتية: تستمع إليك…"; ConvPhase.THINKING -> "💭 محادثة صوتية: تفكّر…"; else -> "🔊 محادثة صوتية: تتحدث…" } + "  (${ui.turns})",
                fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            Button(onClick = { loop.stop("أوقفتَ المحادثة الصوتية"); onStop() }) { Text("إيقاف") }
        }
    } else if (ui.stoppedReason != null && seenReason != ui.stoppedReason) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF37474F)).padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(ui.stoppedReason!!, fontSize = 12.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { seenReason = ui.stoppedReason }) { Text("حسنًا") }
        }
    }
}
