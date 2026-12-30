package com.drak.ai.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.meeting.RoomEvent
import com.drak.ai.model.Ids
import com.drak.ai.model.Message

/** Latest real reply of each participant since the owner's last message. */
fun latestReplies(messages: List<Message>): List<Message> {
    val from = messages.indexOfLast { !it.isSystem && it.speakerId == Ids.MANAGER }
    return messages.drop(from + 1).filter { !it.isSystem && it.speakerId != Ids.MANAGER }
        .associateBy { it.speakerId }.values.toList()
}

const val REVIEW_REQUEST = "راجع إجابتك السابقة، وصحّح أي خطأ، ووضّح ما لست متأكدًا منه."

private fun clock(ms: Long) = android.text.format.DateFormat.format("HH:mm:ss", ms).toString()

@Composable
fun RoomLogDialog(events: List<RoomEvent>, nameOf: (String) -> String, onOpenMessage: (Long) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } },
        title = { Text("سجل الغرفة (${events.size})") },
        text = {
            if (events.isEmpty()) Text("لم يحدث شيء بعد.")
            else LazyColumn(Modifier.heightIn(max = 420.dp).testTag("drak-room-log"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(events, key = { it.seq }) { e ->
                    val open = e.messageId
                    Column(Modifier.fillMaxWidth().then(if (open != null) Modifier.clickable { onOpenMessage(open) } else Modifier)) {
                        Text("${clock(e.timestamp)} • ${e.participantId?.let(nameOf) ?: e.kind.label} • ${e.kind.label}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        Text(e.text.take(200), fontSize = 12.sp)
                    }
                }
            }
        },
    )
}

@Composable
fun CompareRepliesDialog(replies: List<Message>, onReview: (String) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } },
        title = { Text("مقارنة الإجابات") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp).testTag("drak-compare-replies"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(replies, key = { it.id }) { r ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Text(r.speakerName, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(r.text, fontSize = 13.sp)
                            TextButton(onClick = { onReview(r.speakerId) }) { Text("اطلب مراجعة") }
                        }
                    }
                }
            }
        },
    )
}
