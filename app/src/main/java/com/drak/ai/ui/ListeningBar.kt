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
import com.drak.ai.voice.Dictation
import com.drak.ai.voice.ListenPhase

/** In-app listening indicator, shown above every screen while the microphone is really capturing, and the reason when it could not. */
@Composable
fun ListeningBar(d: Dictation, onRetry: () -> Unit = {}) {
    val ui by d.ui.collectAsState()
    when {
        ui.phase != ListenPhase.IDLE -> Column(Modifier.fillMaxWidth().background(Color(0xFF0D47A1)).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (ui.phase == ListenPhase.LISTENING) "🎤 دحروجة تستمع… (${ui.language})" else "⏳ جارٍ تحويل الكلام إلى نص…", fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (ui.phase == ListenPhase.LISTENING) Button(onClick = { d.stop() }) { Text("تم") }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { d.cancel() }) { Text("إلغاء") }
            }
            if (ui.partial.isNotBlank()) Text(ui.partial, fontSize = 13.sp)
        }
        ui.message != null -> Row(Modifier.fillMaxWidth().background(Color(0xFF4E342E)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(ui.message!!, fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (ui.message != Dictation.DENIED && ui.message != Dictation.NO_RECOGNIZER) TextButton(onClick = { d.dismissMessage(); onRetry() }) { Text("أعد المحاولة") }
            TextButton(onClick = { d.dismissMessage() }) { Text("حسنًا") }
        }
    }
}
