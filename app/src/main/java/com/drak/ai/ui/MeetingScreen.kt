package com.drak.ai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.model.Ids
import com.drak.ai.model.Message

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingScreen(
    vm: MeetingViewModel,
    dictated: String?,
    onDictatedConsumed: () -> Unit,
    onDictate: () -> Unit,
    onSettings: () -> Unit,
    onVoiceChat: () -> Unit = {},
    voiceChatOn: Boolean = false,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val m = vm.manager
    val messages by m.messages.collectAsState()
    val speaking by m.speaking.collectAsState()
    val running by m.running.collectAsState()
    val enabled by m.enabledMap.collectAsState()
    val participants by vm.meetingParticipants.collectAsState()
    val export by vm.exportText.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    var topic by rememberSaveable { mutableStateOf("") }
    val voiceAvailable = vm.meetingVoiceAvailable
    var voiceOn by remember(voiceAvailable) { mutableStateOf(voiceAvailable) }
    var debate by remember { mutableStateOf(false) }
    var directoryNotice by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<String?>(null) } // null = all
    val list = rememberLazyListState()
    // A field that leaves the composition (meeting ended / started) may never report focus loss; only count focus while its field exists.
    var composerFocusRaw by remember { mutableStateOf(false) }
    var topicFocusRaw by remember { mutableStateOf(false) }
    val composerFocused = composerFocusRaw && running
    val topicFocused = topicFocusRaw && !running

    LaunchedEffect(Unit) { vm.refreshMeetingParticipants() }
    LaunchedEffect(voiceAvailable) { voiceOn = voiceAvailable; m.voiceOn = voiceAvailable }
    LaunchedEffect(dictated) { if (dictated != null) { input = dictated; onDictatedConsumed() } }
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex) }

    val coreState by vm.core.state.collectAsState()
    val speakerStatus by vm.speaker.status.collectAsState()
    val cloudVoice = vm.db.getSetting("voice.cloud") == "1" && vm.keys.openAiKey.isNotBlank()
    val speechAvailable = speakerStatus is com.drak.ai.voice.SpeakerStatus.Ready || cloudVoice
    var readAloud by remember(speakerStatus, cloudVoice) {
        mutableStateOf(vm.db.getSetting("meeting.readAloud")?.let { it == "1" } ?: speechAvailable)
    }
    var lastSpokenMessageId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(messages.lastOrNull()?.id, readAloud, speakerStatus, voiceOn, cloudVoice) {
        val latest = messages.lastOrNull()
        if (readAloud && !voiceOn && speechAvailable &&
            latest != null && !latest.isSystem && latest.speakerId != Ids.MANAGER && latest.id != lastSpokenMessageId) {
            if (vm.speaker.speak(latest.text)) lastSpokenMessageId = latest.id
        }
    }
    val coreLevel by vm.core.level.collectAsState()
    val coreReal by vm.core.levelReal.collectAsState()
    Column(Modifier.fillMaxSize().navigationBarsPadding().padding(12.dp)) {
        // Reserve the bottom composer independently from the transcript. With adjustResize,
        // the transcript absorbs the height change instead of pushing the focused editor off-screen.
        Column(Modifier.weight(1f).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Dahrooga stays on screen the whole meeting (never recreated per participant); her expression is the real core state.
            CharacterFace(vm.container, if (running && coreState == com.drak.ai.orb.CoreState.IDLE) com.drak.ai.orb.CoreState.MEETING else coreState, coreLevel, coreReal, animated = true, size = 56.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("غرفة اجتماع DRAK AI", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(if (running) "الاجتماع جارٍ · ${coreState.label}" else "لا يوجد اجتماع جارٍ", fontSize = 11.sp, color = Color(0xFF82B1FF))
            }
            TextButton(onClick = { vm.showExport() }) { Text("السجل") }
            TextButton(onClick = onSettings) { Text("الإعدادات") }
        }

        if (!composerFocused && !topicFocused) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("المشاركون", fontSize = 12.sp, modifier = Modifier.weight(1f))
            TextButton(enabled = !running, onClick = {
                directoryNotice = if (vm.refreshMeetingParticipants()) "تم تحديث قائمة المشاركين من إعدادات المزودين المحلية (لا يجلب نماذج جديدة من الإنترنت)." else "أنه الاجتماع أولًا لتغيير المشاركين."
            }) { Text("تحديث المشاركين") }
        }
        Text("تحديث المشاركين محلي: يعيد قراءة قائمة المزودين المضبوطة في التطبيق ولا يجلب نماذج من الإنترنت.", fontSize = 10.sp)
        if (!voiceAvailable) Text("صوت الاجتماع يحتاج إعداد مزود OpenAI ومفتاحه (الإعدادات ← النماذج)؛ بدونه يعمل الاجتماع نصًا فقط.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
        directoryNotice?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary) }

        // Configured providers, including user-added compatible endpoints.
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            participants.forEach { p ->
                val isOn = p.isManager || enabled[p.id] == true
                val ready = p.isManager || vm.isMeetingProviderReady(p.id)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(56.dp).clip(CircleShape)
                            .background(if (isOn) Color(0xFF3949AB) else Color.DarkGray)
                            .border(if (speaking == p.id) 3.dp else 0.dp, Color(0xFF69F0AE), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text(p.displayName.take(1), fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                    Text(p.displayName, fontSize = 12.sp)
                    Text(when { speaking == p.id -> "يتحدث الآن"; !ready -> "غير جاهز"; isOn -> "مفعّل"; else -> "موقوف" },
                        fontSize = 10.sp, color = if (ready) Color(0xFF69F0AE) else MaterialTheme.colorScheme.error)
                    if (!p.isManager) Switch(checked = isOn, enabled = ready,
                        onCheckedChange = { m.setEnabled(p.id, it) }, modifier = Modifier.height(28.dp))
                }
            }
        }

        // Local Arabic speech for the human: works without an OpenAI audio key when Android has Arabic TTS data installed.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("قراءة ردود المشاركين بصوت دحروجة", fontSize = 11.sp, modifier = Modifier.weight(1f))
            if (speechAvailable) {
                Switch(
                    checked = readAloud,
                    onCheckedChange = {
                        readAloud = it
                        vm.db.setSetting("meeting.readAloud", if (it) "1" else "0")
                        if (!it) vm.speaker.stop()
                    }
                )
            } else {
                TextButton(onClick = { com.drak.ai.voice.VoiceSetup.open(context) }) {
                    Text("إعداد صوت العربية")
                }
            }
        }
        if (speakerStatus is com.drak.ai.voice.SpeakerStatus.Unavailable && !cloudVoice) {
            Text("الصوت المحلي غير جاهز: ثبّت بيانات الصوت العربي أو فعّل الصوت السحابي من محادثة دحروجة. سيظل نص الاجتماع يعمل.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
        }
        if (cloudVoice) Text("النطق السحابي عبر OpenAI مفعّل؛ قد تُحتسب رسوم API على الردود الصوتية.", fontSize = 10.sp, color = MaterialTheme.colorScheme.tertiary)

        }

        // Meeting controls
        if (!running) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(topic, { topic = it }, label = { Text("موضوع الاجتماع") }, singleLine = true,
                    modifier = Modifier.weight(1f).testTag("drak-meeting-topic").onFocusChanged { topicFocusRaw = it.isFocused || it.hasFocus })
                Spacer(Modifier.width(8.dp))
                Button(onClick = { m.start(topic) }, modifier = Modifier.testTag("drak-meeting-start")) { Text("بدء الاجتماع") }
            }
        } else if (!composerFocused) {
            FlowRowCompat {
                FilterChip(
                    selected = voiceOn,
                    onClick = { voiceOn = !voiceOn; m.voiceOn = voiceOn },
                    enabled = voiceAvailable,
                    label = { Text(if (!voiceAvailable) "🔇 صوت تبادل النماذج يحتاج مفتاح OpenAI" else if (voiceOn) "🔊 صوت متبادل بين النماذج" else "🔇 صوت تبادل النماذج متوقف") },
                )
                FilterChip(debate, { debate = !debate; m.debate = debate }, label = { Text("السماح بالرد على بعضهم") })
                FilterChip(
                    selected = voiceChatOn,
                    onClick = onVoiceChat,
                    label = { Text(if (voiceChatOn) "⏹ إيقاف المحادثة الصوتية" else "🎙 تحدث مع المشاركين صوتيًا") },
                )
                AssistChip(onClick = { m.interrupt() }, label = { Text("⏸ مقاطعة") })
                AssistChip(onClick = { m.stop() }, label = { Text("⏹ إنهاء") })
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(messages, key = { it.id }) { MessageBubble(it) }
        }

        if (running && !composerFocused) {
            Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(target == null, { target = null }, label = { Text("للجميع") })
                participants.filter { !it.isManager }.forEach { p ->
                    FilterChip(target == p.id, { target = p.id }, label = { Text(p.displayName) })
                }
                TextButton(onClick = { if (input.isNotBlank()) { m.approve(input); input = "" } }) { Text("اعتماد قرار") }
            }
        }
        } // End the flexible transcript/controls region; keep the active editor outside it.
        if (running) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, placeholder = { Text("اكتب أمرًا أو سؤالًا…") },
                    modifier = Modifier.weight(1f).testTag("drak-meeting-composer").onFocusChanged { composerFocusRaw = it.isFocused || it.hasFocus }, maxLines = 3)
                OutlinedButton(onClick = onDictate) { Text("🎤 إملاء صوتي") }
                Button(enabled = input.isNotBlank(), modifier = Modifier.testTag("drak-meeting-send"), onClick = {
                    val message = input.trim()
                    if (message.isNotEmpty()) { m.managerSays(message, target?.let { listOf(it) }); input = "" }
                }) { Text("إرسال") }
            }
        }
    }

    export?.let { t ->
        AlertDialog(
            onDismissRequest = { vm.closeExport() },
            confirmButton = { TextButton(onClick = { vm.closeExport() }) { Text("إغلاق") } },
            title = { Text("سجل آخر اجتماع") },
            text = { Text(t, modifier = Modifier.heightIn(max = 400.dp), fontSize = 13.sp) },
        )
    }
}

@Composable
private fun FlowRowCompat(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
private fun MessageBubble(msg: Message) {
    val (bg, align) = when {
        msg.isSystem -> Color(0xFF37474F) to Alignment.CenterHorizontally
        msg.speakerId == Ids.MANAGER -> Color(0xFF1B5E20) to Alignment.End
        msg.speakerId == Ids.CHATGPT -> Color(0xFF283593) to Alignment.Start
        else -> Color(0xFF4A148C) to Alignment.Start
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(bg).padding(10.dp).widthIn(max = 320.dp)) {
            if (!msg.isSystem) Text(msg.speakerName, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(msg.text, fontSize = 14.sp)
            msg.heardText?.let { Text("سُمع صوتيًا: $it", fontSize = 11.sp, color = Color(0xFFB0BEC5)) }
        }
    }
}
