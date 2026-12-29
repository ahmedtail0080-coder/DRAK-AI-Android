package com.drak.ai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.core.AppContainer
import com.drak.ai.data.CallRow
import com.drak.ai.data.CallStatus
import com.drak.ai.data.MeetingMemberRow
import com.drak.ai.data.MeetingRecord
import com.drak.ai.data.MeetingStatus
import com.drak.ai.meeting.RunState
import com.drak.ai.model.Message
import com.drak.ai.orb.CoreState
import com.drak.ai.voice.SpeakerStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A timeline item is derived only from a persisted message or a provider-call ledger row. */
data class MeetingVisualEvent(
    val id: String,
    val timestamp: Long,
    val participant: String,
    val label: String,
    val detail: String,
    val isFailure: Boolean = false,
    val speechText: String? = null,
)

object MeetingTimelineBuilder {
    fun build(
        messages: List<Message>,
        calls: List<CallRow>,
        nameOf: (String) -> String,
        limit: Int = 30,
    ): List<MeetingVisualEvent> {
        if (limit <= 0) return emptyList()
        val events = ArrayList<MeetingVisualEvent>(messages.size + calls.size)
        messages.forEach { message ->
            events += MeetingVisualEvent(
                id = "message-${message.id}",
                timestamp = message.timestamp,
                participant = message.speakerName,
                label = when {
                    message.isSystem -> "حدث نظام مسجل"
                    message.speakerId == "manager" -> "رسالة المالك"
                    else -> "رد مشارك فعلي"
                },
                detail = message.text.take(500),
                speechText = if (message.isSystem || message.speakerId == "manager") null else message.text,
            )
        }
        calls.forEach { call ->
            val (label, failure) = when (call.status) {
                CallStatus.PENDING -> "طلب مزود قيد التنفيذ" to false
                CallStatus.COMPLETED -> "طلب مزود اكتمل" to false
                CallStatus.FAILED -> "طلب مزود فشل" to true
                CallStatus.OUTCOME_UNKNOWN -> "نتيجة طلب المزود غير معروفة" to true
            }
            events += MeetingVisualEvent(
                id = "call-${call.key}",
                timestamp = call.endedAt ?: call.startedAt,
                participant = nameOf(call.participantId),
                label = label,
                detail = "${call.kind} • الجولة ${call.round}",
                isFailure = failure,
            )
        }
        return events.sortedWith(compareBy<MeetingVisualEvent> { it.timestamp }.thenBy { it.id }).takeLast(limit)
    }
}

private fun eventTime(ms: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))

private fun memberStatusLabel(raw: String, live: Boolean): String = when (raw) {
    "WAITING" -> "منتظر"
    "THINKING" -> if (live) "يفكر الآن" else "انقطع قبل الإكمال"
    "DONE" -> "أنهى الرد"
    "FAILED" -> "فشل"
    "UNKNOWN" -> "النتيجة غير معروفة"
    "SKIPPED" -> "تم تجاوزه"
    else -> "الحالة: $raw"
}

private fun memberStatusColor(raw: String, live: Boolean): Color = when (raw) {
    "THINKING" -> if (live) Color(0xFF62D6FF) else Color(0xFFFFB74D)
    "DONE" -> Color(0xFF69DFA5)
    "FAILED", "UNKNOWN" -> Color(0xFFFF7B83)
    "SKIPPED" -> Color(0xFFB0BEC5)
    else -> Color(0xFF9DB6D3)
}

/**
 * Low-cost holographic meeting stage. All states and timeline entries are backed by MeetingRunner,
 * SQLite messages, or the provider-call ledger; no inferred "typing", tool, image, or model-audio states.
 */
@Composable
fun HolographicMeetingStage(
    c: AppContainer,
    meeting: MeetingRecord,
    members: List<MeetingMemberRow>,
    calls: List<CallRow>,
    messages: List<Message>,
    run: RunState,
    nameOf: (String) -> String,
) {
    val active = run.running && run.meetingId == meeting.id
    val coreState by c.core.state.collectAsState()
    val level by c.core.level.collectAsState()
    val levelReal by c.core.levelReal.collectAsState()
    val voiceStatus by c.speaker.status.collectAsState()
    val speaking by c.speaker.speaking.collectAsState()
    val localVoiceReady = voiceStatus is SpeakerStatus.Ready
    val events = remember(messages, calls) { MeetingTimelineBuilder.build(messages, calls, nameOf, 18) }
    val latestReply = messages.lastOrNull { !it.isSystem && it.speakerId != "manager" }
    val faceState = when {
        speaking -> CoreState.SPEAKING
        active && coreState == CoreState.IDLE -> CoreState.MEETING
        active -> coreState
        meeting.status == MeetingStatus.COMPLETED -> CoreState.SUCCESS
        meeting.status == MeetingStatus.FAILED -> CoreState.ERROR
        else -> coreState
    }
    val roleName = { raw: String? ->
        raw?.let { role -> com.drak.ai.meeting.MeetingRole.values().firstOrNull { it.name == role }?.label } ?: "مشارك"
    }

    Card(
        modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x6658BFE8), RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF07182A)),
    ) {
        Column(
            Modifier.fillMaxWidth().background(Color(0x220B9FC6)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("غرفة الاجتماع الهولوجرامية", color = Color(0xFF9FEAFF), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (active) "اتصال حيّ • المرحلة: ${run.phase.label} • الجولة ${run.round}"
                        else "سجل محفوظ • ${meeting.status.label}",
                        color = Color(0xFFB6C9DC), fontSize = 11.sp,
                    )
                }
                Text(if (active) "LIVE" else "LOG", color = if (active) Color(0xFF69DFA5) else Color(0xFF9DB6D3), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x332D8EB8)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CharacterFace(
                    c = c,
                    state = faceState,
                    level = level,
                    levelReal = levelReal,
                    animated = !c.liteMode(),
                    size = 92.dp,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("دحروجة", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        when {
                            speaking -> "تقرأ الرد بصوت الجهاز"
                            active -> "حاضرة وتتابع الاجتماع"
                            meeting.status == MeetingStatus.COMPLETED -> "الاجتماع انتهى"
                            else -> "موجودة في مساحة الاجتماع"
                        },
                        color = Color(0xFFB6D9EA), fontSize = 11.sp,
                    )
                    if (active) {
                        Text("الوقت: ${run.elapsedMs / 1000} ثانية من ${meeting.maxMinutes * 60}", color = Color(0xFFB6C9DC), fontSize = 10.sp)
                    }
                }
            }

            Text("المشاركون", color = Color(0xFF9FEAFF), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            if (members.isEmpty()) {
                Text("لا يوجد مشاركون محفوظون لهذا الاجتماع.", color = Color(0xFFB6C9DC), fontSize = 11.sp)
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    members.forEach { member ->
                        val rawStatus = if (active) run.members[member.participantId]?.status?.name ?: member.status else member.status
                        val statusColor = memberStatusColor(rawStatus, active)
                        Column(
                            Modifier.width(148.dp).clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF102840))
                                .border(1.dp, statusColor.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                .padding(9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(nameOf(member.providerId), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                            Text("${member.model} • ${roleName(member.role)}", color = Color(0xFF9FB7CB), fontSize = 9.sp, maxLines = 2)
                            Text(memberStatusLabel(rawStatus, active), color = statusColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            member.startedAt?.let { Text("بدأ: ${eventTime(it)}", color = Color(0xFF9FB7CB), fontSize = 9.sp) }
                            member.endedAt?.let { Text("انتهى: ${eventTime(it)}", color = Color(0xFF9FB7CB), fontSize = 9.sp) }
                            member.error?.takeIf { rawStatus == "FAILED" || rawStatus == "UNKNOWN" }?.let {
                                Text(it.take(120), color = Color(0xFFFFB4B8), fontSize = 9.sp, maxLines = 3)
                            }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("الخط الزمني الموحّد", color = Color(0xFF9FEAFF), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("${events.size} حدث", color = Color(0xFF9FB7CB), fontSize = 10.sp)
            }
            if (events.isEmpty()) {
                Text("لم تصل رسائل أو سجّلت طلبات بعد.", color = Color(0xFFB6C9DC), fontSize = 11.sp)
            } else {
                events.forEach { event ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0x221A5678)).padding(8.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(eventTime(event.timestamp), color = Color(0xFF8FCBE8), fontSize = 9.sp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${event.participant} • ${event.label}",
                                color = if (event.isFailure) Color(0xFFFFA6AB) else Color(0xFFE3F4FF),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(event.detail, color = Color(0xFFBED0DD), fontSize = 11.sp)
                        }
                        if (event.speechText != null && localVoiceReady) {
                            TextButton(
                                onClick = { c.speaker.speakLocalOnly(event.speechText) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            ) { Text("اسمع", fontSize = 10.sp) }
                        }
                    }
                }
            }

            if (speaking) {
                OutlinedButton(onClick = { c.speaker.stop() }, modifier = Modifier.fillMaxWidth()) { Text("إيقاف القراءة الصوتية") }
            }
            Text(
                if (localVoiceReady) "الصوت: قراءة محلية للنص بصوت الجهاز، وليس تسجيلًا أصليًا لصوت المشارك."
                else "الصوت الأصلي للمشاركين غير متاح من موصل الاجتماعات الحالي. ${(voiceStatus as? SpeakerStatus.Unavailable)?.reason ?: "محرك الصوت المحلي لم يجهز بعد."}",
                color = Color(0xFF9FB7CB), fontSize = 10.sp,
            )
            Text(
                "الصور والملفات: واجهة المزود الحالية تعيد نصًا فقط؛ لا توجد مرفقات صور أو ملفات صادرة عن المشاركين لعرضها.",
                color = Color(0xFF9FB7CB), fontSize = 10.sp,
            )
            Text(
                "الأدوات: هذا السجل يعرض طلبات النماذج فقط. محرك الاجتماعات الحالي لا يسلّم استدعاءات أدوات مستقلة لهذه الغرفة.",
                color = Color(0xFF9FB7CB), fontSize = 10.sp,
            )
        }
    }
}
