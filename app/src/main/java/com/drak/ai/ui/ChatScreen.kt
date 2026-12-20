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
fun ChatScreen(vm: MeetingViewModel, lite: Boolean, dictated: String?, onDictatedConsumed: () -> Unit, onDictate: () -> Unit, onConversations: () -> Unit = {}) {
    val convId by vm.agent.conversationId.collectAsState()
    val lines by vm.agent.lines.collectAsState()
    val busy by vm.agent.busy.collectAsState()
    val pending by vm.agent.pending.collectAsState()
    val state by vm.core.state.collectAsState()
    val level by vm.core.level.collectAsState()
    val speakerStatus by vm.speaker.status.collectAsState()
    val speaking by vm.speaker.speaking.collectAsState()
    val tick by vm.tick.collectAsState()
    var input by remember { mutableStateOf("") }
    var choice by remember { mutableStateOf("auto") }
    var mode by remember { mutableStateOf(vm.registry.executionMode) }
    var speak by remember { mutableStateOf(vm.db.getSetting("voice.speak") == "1") }
    var rate by remember { mutableStateOf(vm.speaker.rate) }
    val usable = remember(tick, busy) { vm.providers.list().filter { it.config.enabled && it.hasKey } }
    val list = rememberLazyListState()
    LaunchedEffect(dictated) { if (dictated != null) { input = dictated; onDictatedConsumed() } }
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.lastIndex) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CharacterFace(vm.container, state, level, vm.core.levelReal.collectAsState().value, animated = !lite, size = 96.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(if (vm.container.persona.collectAsState().value) "دحروجة · DRAK" else "DRAK", style = MaterialTheme.typography.titleLarge)
                Text(state.label, fontSize = 13.sp, color = Color(0xFF82B1FF))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val conv = remember(convId, busy, tick) { vm.db.conversations.get(convId) }
            val proj = remember(conv?.projectId, tick) { conv?.projectId?.let { vm.db.projects.get(it)?.name } }
            Column(Modifier.weight(1f)) {
                Text(conv?.title ?: "محادثة", fontSize = 14.sp, maxLines = 1)
                if (proj != null) Text("المشروع: $proj", fontSize = 11.sp, color = Color(0xFF82B1FF))
            }
            TextButton(enabled = !busy, onClick = { vm.agent.newConversation(conv?.projectId); vm.bump() }) { Text("＋ جديدة") }
            TextButton(onClick = onConversations) { Text("المحادثات") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(choice == "auto", { choice = "auto" }, label = { Text("تلقائي") })
            usable.forEach { p -> FilterChip(choice == p.config.id, { choice = p.config.id }, label = { Text(p.config.displayName.substringBefore(" (")) }) }
        }
        if (usable.isEmpty()) Text("لا يوجد مزود جاهز: أضف مفتاحًا في الإعدادات وفعّل المزود من تبويب النماذج.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            ExecutionMode.values().forEach { m ->
                FilterChip(mode == m, { mode = m; vm.registry.executionMode = m }, label = { Text(m.label) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(speak, { speak = !speak; vm.db.setSetting("voice.speak", if (speak) "1" else "0") }, label = { Text(if (speak) "🔊 رد صوتي" else "🔇 بدون صوت") })
            listOf(0.8f, 1.0f, 1.3f).forEach { r -> FilterChip(rate == r, { rate = r; vm.speaker.rate = r }, label = { Text("${r}x") }) }
            if (speaking) AssistChip({ vm.speaker.stop() }, { Text("⏹ إيقاف الصوت") })
        }
        (speakerStatus as? SpeakerStatus.Unavailable)?.let { if (speak) Text("الصوت غير متاح: ${it.reason}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }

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
            TextButton(onClick = { vm.speaker.stop(); onDictate() }) { Text("🎤") }
            if (busy) Button(onClick = { vm.cancelAgent() }) { Text("إلغاء") }
            else Button(onClick = { vm.ask(choice, input); input = "" }) { Text("إرسال") }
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
