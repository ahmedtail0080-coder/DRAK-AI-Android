package com.drak.ai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.orb.CoreFace
import com.drak.ai.tools.ExecutionMode
import com.drak.ai.tools.Risk
import com.drak.ai.voice.SpeakerStatus

@Composable
fun ChatScreen(vm: MeetingViewModel, lite: Boolean, dictated: String?, onDictatedConsumed: () -> Unit, onDictate: () -> Unit, onConversations: () -> Unit = {}, onVoiceChat: () -> Unit = {}, voiceChatOn: Boolean = false) {
    val convId by vm.agent.conversationId.collectAsState()
    val lines by vm.agent.lines.collectAsState()
    val busy by vm.agent.busy.collectAsState()
    val pending by vm.agent.pending.collectAsState()
    val state by vm.core.state.collectAsState()
    val level by vm.core.level.collectAsState()
    val speakerStatus by vm.speaker.status.collectAsState()
    val speaking by vm.speaker.speaking.collectAsState()
    val tick by vm.tick.collectAsState()
    val listening = state == com.drak.ai.orb.CoreState.LISTENING
    var input by remember { mutableStateOf("") }
    var choice by remember { mutableStateOf("auto") }
    var mode by remember { mutableStateOf(vm.registry.executionMode) }
    var speak by remember(speakerStatus) { mutableStateOf(vm.voiceReplyOn()) }
    var rate by remember { mutableStateOf(vm.speaker.rate) }
    val usable = remember(tick, busy) { vm.providers.list().filter { it.config.enabled && it.hasKey } }
    val list = rememberLazyListState()
    LaunchedEffect(dictated) { if (dictated != null) { input = dictated; onDictatedConsumed() } }
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.lastIndex) }

    val failed by vm.failedText.collectAsState()
    LaunchedEffect(failed) { if (failed != null && input.isBlank()) { input = failed!!; vm.failedText.value = null } }
    var advanced by remember { mutableStateOf(false) }
    val voiceNote by vm.speaker.voiceNote.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val persona = vm.container.persona.collectAsState().value

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CharacterFace(vm.container, state, level, vm.core.levelReal.collectAsState().value, animated = !lite, size = 80.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (persona) "دحروجة · DRAK" else "DRAK", style = MaterialTheme.typography.titleLarge)
                Text(state.label, fontSize = 13.sp, color = Color(0xFF82B1FF))
            }
            // simple spoken-reply control: on/off + immediate stop
            if (speaking) OutlinedButton(onClick = { vm.speaker.stop() }) { Text("⏹ إيقاف") }
            FilterChip(speak, { speak = !speak; vm.db.setSetting("voice.speak", if (speak) "1" else "0"); if (!speak) vm.speaker.stop() }, label = { Text(if (speak) "🔊" else "🔇") })
            TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "إخفاء ▲" else "خيارات ▼") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val conv = remember(convId, busy, tick) { vm.db.conversations.get(convId) }
            val proj = remember(conv?.projectId, tick) { conv?.projectId?.let { vm.db.projects.get(it)?.name } }
            Column(Modifier.weight(1f)) {
                Text(conv?.title ?: "محادثة", fontSize = 14.sp, maxLines = 1)
                if (proj != null) Text("المشروع: $proj", fontSize = 11.sp, color = Color(0xFF82B1FF))
            }
            TextButton(enabled = !busy, onClick = { vm.agent.newConversation(conv?.projectId); vm.bump() }) { Text("＋ جديدة") }
        }
        if (persona && lines.isEmpty()) {
            AssistChip(
                onClick = {
                    input = "يا دحروجة، احكيلي بصراحة إزاي اتعملتي؟ إيه الجزء المسؤول عن شخصيتك وصوتك، وإيه الموديل اللي بيولّد ردودك دلوقتي؟ إيه اللي اتنفّذ فعلًا في DRAK LLM، وإيه الخطة اللي هتكملي بيها مشروعنا من محادثاتنا السابقة؟ اشرحي إزاي بتستخدمي الذاكرة للاستمرار، وإيه اللي لسه محتاج تدريب أو موارد، من غير ما تدّعي إنك درّبتي نفسك."
                },
                label = { Text("اسأل دحروجة عن طريقة بنائها وخطتها") },
            )
        }
        if (advanced) Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("النموذج", fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(choice == "auto", { choice = "auto" }, label = { Text("تلقائي") })
                usable.forEach { p -> FilterChip(choice == p.config.id, { choice = p.config.id }, label = { Text(p.config.displayName.substringBefore(" (")) }) }
            }
            Text("وضع التنفيذ", fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExecutionMode.values().forEach { m -> FilterChip(mode == m, { mode = m; vm.registry.executionMode = m }, label = { Text(m.label) }) }
            }
            Text("سرعة الصوت", fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(0.8f, 1.0f, 1.3f).forEach { r -> FilterChip(rate == r, { rate = r; vm.speaker.rate = r }, label = { Text("${r}x") }) }
            }
            Text("حالة الصوت: $voiceNote", fontSize = 11.sp)
            if (speakerStatus is SpeakerStatus.Unavailable) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                DisposableEffect(owner) {   // coming back from the system TTS screen re-probes the engine
                    var replay = true  // the observer is told the current state when added; only a LATER resume (back from settings) re-probes
                    val ob = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) { if (replay) replay = false else vm.speaker.refresh() } }
                    owner.lifecycle.addObserver(ob); onDispose { owner.lifecycle.removeObserver(ob) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { com.drak.ai.voice.VoiceSetup.open(ctx) }) { Text("⚙ إعداد صوت العربية") }
                    OutlinedButton(onClick = { vm.speaker.refresh() }) { Text("↻ إعادة فحص الصوت") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = speakerStatus is SpeakerStatus.Ready, onClick = { vm.speaker.speak("أهلًا، أنا دحروجة. ده اختبار الصوت.") }) { Text("🔈 جرّب الصوت") }
                OutlinedButton(onClick = onVoiceChat) { Text(if (voiceChatOn) "⏹ إنهاء المحادثة الصوتية" else "🎙 محادثة صوتية مستمرة") }
                OutlinedButton(onClick = { com.drak.ai.voice.VoiceSetup.open(ctx) }) { Text("تثبيت/اختيار صوت") }
            }
            if (speakerStatus !is SpeakerStatus.Ready) Text(com.drak.ai.voice.VoiceSetup.GUIDE, fontSize = 11.sp)
        }
        if (usable.isEmpty()) Text("لا يوجد مزود جاهز: أضف مفتاحًا في الإعدادات وفعّل المزود من تبويب النماذج.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        (speakerStatus as? SpeakerStatus.Unavailable)?.let { if (speak) Text("الصوت غير متاح: ${it.reason} — الردود تظهر نصًا.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(lines) { l ->
                Box(Modifier.fillMaxWidth(), contentAlignment = if (l.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                    Text(
                        l.text, fontSize = 14.sp,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (l.fromUser) Color(0xFF1B5E20) else Color(0xFF1A237E)).padding(10.dp).widthIn(max = 320.dp),
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, placeholder = { Text("اطلب من DRAK…") }, modifier = Modifier.weight(1f), maxLines = 3)
            TextButton(onClick = onDictate) { Text(if (listening) "⏹" else "🎤") }
            if (busy) Button(onClick = { vm.cancelAgent() }) { Text("إلغاء") }
            else Button(enabled = input.isNotBlank(), onClick = { if (vm.ask(choice, input)) input = "" }) { Text("إرسال") }
        }
    }

    pending?.let { p ->
        AlertDialog(
            onDismissRequest = { vm.agent.decide(false) },
            title = { Text("طلب موافقة: ${p.spec.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("الخطورة: " + when (p.spec.risk) { Risk.LOW -> "منخفضة"; Risk.MEDIUM -> "متوسطة"; Risk.HIGH -> "عالية" })
                    Text(p.spec.description, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("المدخلات:", fontSize = 12.sp)
                    Text(p.args.toString(2), fontSize = 12.sp)
                    if (p.spec.permissions.isNotEmpty()) Text("الصلاحيات: " + p.spec.permissions.joinToString(), fontSize = 11.sp)
                }
            },
            confirmButton = { Button(onClick = { vm.agent.decide(true) }) { Text("موافقة") } },
            dismissButton = { TextButton(onClick = { vm.agent.decide(false) }) { Text("رفض") } },
        )
    }
}
