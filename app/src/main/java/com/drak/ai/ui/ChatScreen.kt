package com.drak.ai.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.orb.CoreFace
import com.drak.ai.tools.ExecutionMode
import com.drak.ai.tools.Risk
import com.drak.ai.voice.SpeakerStatus

private val ChatBackground = Color(0xFF0B1015)
private val ChatSurface = Color(0xFF151D25)
private val ChatSurfaceRaised = Color(0xFF1B2630)
private val ChatText = Color(0xFFF2F6F8)
private val ChatMuted = Color(0xFF9BAAB4)
private val ChatAccent = Color(0xFF72DCC0)
private val ChatUserBubble = Color(0xFF203B3A)

@Composable
fun ChatScreen(
    vm: MeetingViewModel,
    lite: Boolean,
    dictated: String?,
    onDictatedConsumed: () -> Unit,
    onDictate: () -> Unit,
    onConversations: () -> Unit = {},
    onVoiceChat: () -> Unit = {},
    voiceChatOn: Boolean = false
) {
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
    LaunchedEffect(failed) {
        if (failed != null && input.isBlank()) {
            input = failed!!
            vm.failedText.value = null
        }
    }
    var advanced by remember { mutableStateOf(false) }
    val voiceNote by vm.speaker.voiceNote.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val persona = vm.container.persona.collectAsState().value
    val conv = remember(convId, busy, tick) { vm.db.conversations.get(convId) }
    val project = remember(conv?.projectId, tick) { conv?.projectId?.let { vm.db.projects.get(it)?.name } }

    Column(
        Modifier.fillMaxSize()
            .background(ChatBackground)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Compact identity header: the character remains visible without taking over the conversation.
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CharacterFace(
                vm.container, state, level, vm.core.levelReal.collectAsState().value,
                animated = !lite, size = 48.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (persona) "دحروجة" else "DRAK AI",
                    color = ChatText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(
                        if (state == com.drak.ai.orb.CoreState.ERROR) Color(0xFFFF7777) else ChatAccent
                    ))
                    Spacer(Modifier.width(6.dp))
                    Text(state.label, color = ChatMuted, fontSize = 11.sp)
                }
            }
            IconButton(onClick = onConversations) {
                Text("☷", color = ChatText, fontSize = 23.sp)
            }
            if (speaking) {
                IconButton(onClick = { vm.speaker.stop() }) {
                    Text("⏹", color = ChatAccent, fontSize = 18.sp)
                }
            }
            IconButton(onClick = {
                speak = !speak
                vm.db.setSetting("voice.speak", if (speak) "1" else "0")
                if (!speak) vm.speaker.stop()
            }) {
                Text(if (speak) "🔊" else "🔇", fontSize = 18.sp)
            }
            TextButton(onClick = { advanced = !advanced }) {
                Text(if (advanced) "إخفاء ▲" else "خيارات ▼", color = ChatAccent, fontSize = 12.sp)
            }
        }

        // Current conversation context and quick actions.
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(ChatSurface)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(conv?.title ?: "محادثة جديدة", color = ChatText, fontSize = 13.sp, maxLines = 1)
                if (project != null) Text("المشروع: $project", color = ChatMuted, fontSize = 10.sp, maxLines = 1)
            }
            TextButton(
                enabled = !busy,
                onClick = { vm.agent.newConversation(conv?.projectId); vm.bump() }
            ) { Text("＋ جديدة", color = ChatAccent, fontSize = 12.sp) }
        }

        if (advanced) {
            Card(
                modifier = Modifier.fillMaxWidth().heightIn(max = 230.dp),
                colors = CardDefaults.cardColors(containerColor = ChatSurfaceRaised),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("النموذج", color = ChatMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(choice == "auto", { choice = "auto" }, label = { Text("تلقائي") })
                        usable.forEach { p ->
                            FilterChip(choice == p.config.id, { choice = p.config.id }, label = {
                                Text(p.config.displayName.substringBefore(" ("))
                            })
                        }
                    }
                    Text("وضع التنفيذ", color = ChatMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ExecutionMode.values().forEach { m ->
                            FilterChip(mode == m, { mode = m; vm.registry.executionMode = m }, label = { Text(m.label) })
                        }
                    }
                    Text("سرعة الصوت", color = ChatMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(0.8f, 1.0f, 1.3f).forEach { r ->
                            FilterChip(rate == r, { rate = r; vm.speaker.rate = r }, label = { Text("\${r}x") })
                        }
                    }
                    Text("حالة الصوت: $voiceNote", color = ChatMuted, fontSize = 11.sp)
                    if (speakerStatus is SpeakerStatus.Unavailable) {
                        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                        DisposableEffect(owner) {
                            var replay = true
                            val ob = androidx.lifecycle.LifecycleEventObserver { _, e ->
                                if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                    if (replay) replay = false else vm.speaker.refresh()
                                }
                            }
                            owner.lifecycle.addObserver(ob)
                            onDispose { owner.lifecycle.removeObserver(ob) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { com.drak.ai.voice.VoiceSetup.open(ctx) }) {
                                Text("⚙ إعداد صوت العربية")
                            }
                            OutlinedButton(onClick = { vm.speaker.refresh() }) {
                                Text("↻ إعادة فحص الصوت")
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            enabled = speakerStatus is SpeakerStatus.Ready,
                            onClick = { vm.speaker.speak("أهلًا، أنا دحروجة. ده اختبار الصوت.") }
                        ) { Text("🔈 جرّب الصوت") }
                        OutlinedButton(onClick = onVoiceChat) {
                            Text(if (voiceChatOn) "⏹ إنهاء المحادثة الصوتية" else "🎙 محادثة صوتية مستمرة")
                        }
                        OutlinedButton(onClick = { com.drak.ai.voice.VoiceSetup.open(ctx) }) {
                            Text("تثبيت/اختيار صوت")
                        }
                    }
                    if (speakerStatus !is SpeakerStatus.Ready) {
                        Text(com.drak.ai.voice.VoiceSetup.GUIDE, color = ChatMuted, fontSize = 11.sp)
                    }
                }
            }
        }

        if (usable.isEmpty()) {
            Text(
                "لا يوجد مزود جاهز: أضف مفتاحًا في الإعدادات وفعّل المزود من تبويب النماذج.",
                color = Color(0xFFFFA0A0), fontSize = 11.sp
            )
        }
        (speakerStatus as? SpeakerStatus.Unavailable)?.let {
            if (speak) Text("الصوت غير متاح: \${it.reason} — الردود تظهر نصًا.", color = Color(0xFFFFA0A0), fontSize = 11.sp)
        }

        if (lines.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CharacterFace(
                        vm.container, state, level, vm.core.levelReal.collectAsState().value,
                        animated = !lite, size = 104.dp
                    )
                    Text(
                        if (persona) "أهلاً، أنا دحروجة" else "ابدأ محادثة جديدة",
                        color = ChatText, fontSize = 22.sp, fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "اكتب ما تحتاجه أو تحدث معي، وسأساعدك خطوة بخطوة.",
                        color = ChatMuted, fontSize = 13.sp
                    )
                    if (persona) {
                        AssistChip(
                            onClick = {
                                input = "يا دحروجة، احكيلي بصراحة إزاي اتعملتي؟ إيه الجزء المسؤول عن شخصيتك وصوتك، وإيه الموديل اللي بيولّد ردودك دلوقتي؟ إيه اللي اتنفّذ فعلًا في DRAK LLM، وإيه الخطة اللي هتكملي بيها مشروعنا من محادثاتنا السابقة؟ اشرحي إزاي بتستخدمي الذاكرة للاستمرار، وإيه اللي لسه محتاج تدريب أو موارد، من غير ما تدّعي إنك درّبتي نفسك."
                            },
                            label = { Text("اسأل دحروجة عن طريقة بنائها وخطتها") },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = ChatSurfaceRaised,
                                labelColor = ChatAccent
                            )
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = list,
                contentPadding = PaddingValues(top = 8.dp, bottom = 10.dp, start = 2.dp, end = 2.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(lines) { line ->
                    if (line.fromUser) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Column(
                                Modifier.widthIn(max = 316.dp)
                                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                                    .background(ChatUserBubble)
                                    .padding(horizontal = 15.dp, vertical = 12.dp)
                            ) {
                                Text("أنت", color = ChatAccent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                Text(line.text, color = ChatText, fontSize = 14.sp, lineHeight = 21.sp)
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(
                                Modifier.size(28.dp).clip(CircleShape).background(ChatSurfaceRaised),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("د", color = ChatAccent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f).padding(top = 3.dp)) {
                                Text("دحروجة", color = ChatAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                Text(line.text, color = ChatText, fontSize = 14.sp, lineHeight = 22.sp)
                            }
                        }
                    }
                }
                if (busy) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = ChatAccent,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(9.dp))
                            Text("دحروجة بتفكر…", color = ChatMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Composer: single clear input surface with the existing voice and send actions.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = ChatSurface,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, Color(0xFF2B3943)),
            shadowElevation = 2.dp
        ) {
            Row(
                Modifier.fillMaxWidth().padding(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDictate) {
                    Text(if (listening) "⏹" else "🎤", color = if (listening) ChatAccent else ChatMuted, fontSize = 19.sp)
                }
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("اكتب رسالة لدحروجة…", color = ChatMuted, fontSize = 14.sp) },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    colors = TextFieldDefaults.colors(
                        focusedTextColor = ChatText,
                        unfocusedTextColor = ChatText,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        cursorColor = ChatAccent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    )
                )
                if (busy) {
                    Button(
                        onClick = { vm.cancelAgent() },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C343B)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) { Text("إيقاف", fontSize = 11.sp) }
                } else {
                    Button(
                        enabled = input.isNotBlank(),
                        onClick = { if (vm.ask(choice, input)) input = "" },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChatAccent,
                            contentColor = Color(0xFF08231D),
                            disabledContainerColor = Color(0xFF35413F),
                            disabledContentColor = Color(0xFF87938F)
                        ),
                        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp)
                    ) { Text("إرسال", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }

    pending?.let { p ->
        AlertDialog(
            onDismissRequest = { vm.agent.decide(false) },
            title = { Text("طلب موافقة: \${p.spec.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("الخطورة: " + when (p.spec.risk) {
                        Risk.LOW -> "منخفضة"
                        Risk.MEDIUM -> "متوسطة"
                        Risk.HIGH -> "عالية"
                    })
                    Text(p.spec.description, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("المدخلات:", fontSize = 12.sp)
                    Text(p.args.toString(2), fontSize = 12.sp)
                    if (p.spec.permissions.isNotEmpty()) {
                        Text("الصلاحيات: " + p.spec.permissions.joinToString(), fontSize = 11.sp)
                    }
                }
            },
            confirmButton = { Button(onClick = { vm.agent.decide(true) }) { Text("موافقة") } },
            dismissButton = { TextButton(onClick = { vm.agent.decide(false) }) { Text("رفض") } }
        )
    }
}
