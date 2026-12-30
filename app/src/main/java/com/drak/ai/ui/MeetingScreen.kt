package com.drak.ai.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.model.Ids
import com.drak.ai.meeting.MeetingMemberActivity
import com.drak.ai.meeting.TurnTimes
import kotlinx.coroutines.launch
import com.drak.ai.model.Message
import com.drak.ai.model.Participant
import com.drak.ai.orb.CoreState
import com.drak.ai.core.AppContainer
import kotlinx.coroutines.withContext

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
    val pendingMeetingImage by vm.pendingMeetingImage.collectAsState()
    val pendingMeetingDocument by vm.pendingMeetingDocument.collectAsState()
    val speaking by m.speaking.collectAsState()
    val running by m.running.collectAsState()
    val enabled by m.enabledMap.collectAsState()
    val memberActivity by m.memberActivity.collectAsState()
    val roomEvents by m.events.collectAsState()
    val roomHistory by vm.roomHistory.collectAsState()
    val savedRoomEvents by vm.savedRoomEvents.collectAsState()
    val turnTimes by m.turnTimes.collectAsState()
    val scope = rememberCoroutineScope()
    var showRoomLog by remember { mutableStateOf(false) }
    var showRoomHistory by remember { mutableStateOf(false) }
    var selectedHistoryMeetingId by remember { mutableStateOf<Long?>(null) }
    var showCompare by remember { mutableStateOf(false) }
    val participants by vm.meetingParticipants.collectAsState()
    val export by vm.exportText.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    var topic by rememberSaveable { mutableStateOf("") }
    val voiceAvailable = vm.meetingVoiceAvailable
    var voiceOn by remember(voiceAvailable) { mutableStateOf(voiceAvailable) }
    var voiceVolume by remember {
        mutableStateOf(vm.db.getSetting("meeting.voiceVolume")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.85f)
    }
    var debate by remember { mutableStateOf(false) }
    var directoryNotice by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<String?>(null) } // null = all
    var confirmAttachmentSend by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.loadMeetingImageForRoom(uri)
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.loadMeetingDocumentForRoom(uri)
    }
    val imageCandidates = participants.filter { participant ->
        !participant.isManager && enabled[participant.id] == true &&
            (target == null || target == participant.id) && vm.supportsMeetingImages(participant.id)
    }
    val imageExcluded = participants.filter { participant ->
        !participant.isManager && enabled[participant.id] == true &&
            (target == null || target == participant.id) && !vm.supportsMeetingImages(participant.id)
    }
    val documentCandidates = participants.filter { participant ->
        !participant.isManager && enabled[participant.id] == true &&
            (target == null || target == participant.id)
    }
    val attachmentCandidates = if (pendingMeetingImage != null) imageCandidates else documentCandidates
    val imagePreview by produceState<android.graphics.Bitmap?>(null, pendingMeetingImage?.base64) {
        val image = pendingMeetingImage
        value = if (image == null) null else withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val bytes = android.util.Base64.decode(image.base64, android.util.Base64.NO_WRAP)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }
    DisposableEffect(imagePreview) {
        onDispose { runCatching { imagePreview?.recycle() } }
    }
    // A field that leaves the composition (meeting ended / started) may never report focus loss; only count focus while its field exists.
    var composerFocusRaw by remember { mutableStateOf(false) }
    var topicFocusRaw by remember { mutableStateOf(false) }
    val composerFocused = composerFocusRaw && running
    val topicFocused = topicFocusRaw && !running

    LaunchedEffect(Unit) { vm.refreshMeetingParticipants() }
    LaunchedEffect(voiceAvailable) { voiceOn = voiceAvailable; m.voiceOn = voiceAvailable }
    LaunchedEffect(voiceVolume) {
        m.voiceVolume = voiceVolume
    }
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
            Column(Modifier.weight(1f)) {
                Text("غرفة اجتماع DRAK AI", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(if (running) "الاجتماع جارٍ · ${coreState.label}" else "لا يوجد اجتماع جارٍ", fontSize = 11.sp, color = Color(0xFF82B1FF))
            }
            TextButton(onClick = { vm.showExport() }) { Text("السجل") }
            TextButton(onClick = {
                selectedHistoryMeetingId = null
                vm.refreshRoomHistory()
                showRoomHistory = true
            }) { Text("سجلات الاجتماعات") }
            TextButton(onClick = onSettings) { Text("الإعدادات") }
        }
        if (!running) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(topic, { topic = it }, label = { Text("موضوع الاجتماع") }, singleLine = true,
                    modifier = Modifier.weight(1f).testTag("drak-meeting-topic").onFocusChanged { topicFocusRaw = it.isFocused || it.hasFocus })
                Spacer(Modifier.width(8.dp))
                Button(onClick = { m.start(topic) }, modifier = Modifier.testTag("drak-meeting-start")) { Text("بدء الاجتماع") }
            }
        }

            LiveHolographicMeetingPanel(
                container = vm.container,
                running = running,
                coreState = coreState,
                level = coreLevel,
                levelReal = coreReal,
                participants = participants,
                enabled = enabled,
                speaking = speaking,
                memberActivity = memberActivity,
            turnTimes = turnTimes,
                voiceOn = voiceOn,
                readAloud = readAloud,
                speechAvailable = speechAvailable,
                target = target,
                onSelectTarget = { target = it },
                isReady = { vm.isMeetingProviderReady(it) },
                onSetEnabled = { id, on -> m.setEnabled(id, on) },
            )

        if (!composerFocused && !topicFocused) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("المشاركون والإعدادات", fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(enabled = !running, onClick = {
                    directoryNotice = if (vm.refreshMeetingParticipants()) "تم تحديث قائمة المشاركين من إعدادات المزودين المحلية (لا يجلب نماذج جديدة من الإنترنت)." else "أنه الاجتماع أولًا لتغيير المشاركين."
                }) { Text("تحديث المشاركين") }
            }
            Text("تحديث المشاركين محليًا فقط؛ لا يجلب نماذج جديدة من الإنترنت.", fontSize = 10.sp)
            if (!voiceAvailable) Text("صوت الاجتماع يحتاج إعداد مزود OpenAI ومفتاحه لتبادل الصوت بين النماذج؛ بدونه يعمل الاجتماع نصًا فقط.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
            directoryNotice?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary) }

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
                    TextButton(onClick = { com.drak.ai.voice.VoiceSetup.open(context) }) { Text("إعداد صوت العربية") }
                }
            }
            if (speakerStatus is com.drak.ai.voice.SpeakerStatus.Unavailable && !cloudVoice) {
                Text("الصوت المحلي غير جاهز: ثبّت بيانات الصوت العربي أو فعّل الصوت السحابي من محادثة دحروجة. سيظل نص الاجتماع يعمل.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
            }
            if (cloudVoice) Text("النطق السحابي عبر OpenAI مفعّل؛ قد تُحتسب رسوم API على الردود الصوتية.", fontSize = 10.sp, color = MaterialTheme.colorScheme.tertiary)
        }

        // Meeting controls
        if (running && !composerFocused) {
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
        if (running && !composerFocused && voiceAvailable) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("مستوى صوت المشاركين", fontSize = 10.sp, modifier = Modifier.width(104.dp))
                Slider(
                    value = voiceVolume,
                    onValueChange = { voiceVolume = it; m.voiceVolume = it },
                    onValueChangeFinished = { vm.db.setSetting("meeting.voiceVolume", voiceVolume.toString()) },
                    valueRange = 0f..1f,
                    steps = 9,
                    modifier = Modifier.weight(1f).testTag("drak-meeting-voice-volume"),
                )
                Text("${(voiceVolume * 100).toInt()}%", fontSize = 10.sp)
            }
        }

        if (running && !composerFocused) {
            val replies = latestReplies(messages)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { showRoomLog = true }, modifier = Modifier.testTag("drak-room-log-open")) { Text("سجل الغرفة", fontSize = 11.sp) }
                if (replies.size > 1) TextButton(onClick = { showCompare = true }, modifier = Modifier.testTag("drak-compare-open")) { Text("قارن الإجابات", fontSize = 11.sp) }
            }
        }
        val nameOfMember: (String) -> String = { id -> participants.firstOrNull { it.id == id }?.displayName ?: id }
        if (showRoomLog) RoomLogDialog(roomEvents, nameOfMember, onOpenMessage = { id ->
            showRoomLog = false
            val index = messages.indexOfFirst { it.id == id }
            if (index >= 0) scope.launch { list.animateScrollToItem(index) }
        }, onClose = { showRoomLog = false })
        if (showRoomHistory) RoomHistoryDialog(
            meetings = roomHistory,
            selectedMeetingId = selectedHistoryMeetingId,
            events = savedRoomEvents,
            nameOf = nameOfMember,
            onSelectMeeting = { id -> selectedHistoryMeetingId = id; vm.loadSavedRoomEvents(id) },
            onBack = { selectedHistoryMeetingId = null },
            onClose = { showRoomHistory = false; selectedHistoryMeetingId = null },
        )
        if (showCompare) CompareRepliesDialog(latestReplies(messages), onReview = { id ->
            // Prepare the request only; the owner reviews it and presses send.
            showCompare = false; target = id; input = REVIEW_REQUEST
        }, onClose = { showCompare = false })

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
            if (pendingMeetingImage != null || pendingMeetingDocument != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    imagePreview?.let { bitmap ->
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "معاينة الصورة المرفقة",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        pendingMeetingImage?.let {
                            Text("صورة جاهزة — راجعها قبل الإرسال", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        pendingMeetingDocument?.let { document ->
                            Text("ملف: ${document.name} • ${document.text.length} حرفًا مستخرجًا", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                            if (document.truncated) Text("النص جزئي؛ قد تكون صفحات أو أسطر غير موجودة.", fontSize = 9.sp, color = MaterialTheme.colorScheme.error)
                            document.note?.let { note -> Text(note, fontSize = 9.sp, color = MaterialTheme.colorScheme.secondary, maxLines = 2) }
                        }
                    }
                    TextButton(onClick = { vm.clearMeetingImageForRoom(); vm.clearMeetingDocumentForRoom() }) { Text("إزالة") }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, placeholder = { Text("اكتب أمرًا أو سؤالًا…") },
                    modifier = Modifier.weight(1f).testTag("drak-meeting-composer").onFocusChanged { composerFocusRaw = it.isFocused || it.hasFocus }, maxLines = 3)
                IconButton(onClick = { imagePicker.launch("image/*") }, modifier = Modifier.testTag("drak-meeting-attach-image")) { Text("📎") }
                IconButton(
                    onClick = {
                        documentPicker.launch(arrayOf(
                            "application/pdf",
                            "text/plain",
                            "text/markdown",
                            "text/csv",
                            "application/json",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        ))
                    },
                    modifier = Modifier.testTag("drak-meeting-attach-document"),
                ) { Text("📄") }
                OutlinedButton(onClick = onDictate) { Text("🎤 إملاء") }
                Button(
                    enabled = input.isNotBlank() || pendingMeetingImage != null || pendingMeetingDocument != null,
                    modifier = Modifier.testTag("drak-meeting-send"),
                    onClick = {
                    if (pendingMeetingImage != null || pendingMeetingDocument != null) {
                        confirmAttachmentSend = true
                    } else {
                        val message = input.trim()
                        if (message.isNotEmpty()) { m.managerSays(message, target?.let { listOf(it) }); input = "" }
                    }
                }) { Text("إرسال") }
            }
        }
    }

    if (confirmAttachmentSend && (pendingMeetingImage != null || pendingMeetingDocument != null)) {
        AlertDialog(
            onDismissRequest = { confirmAttachmentSend = false },
            title = { Text("تأكيد إرسال مرفقات الاجتماع") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("سيصل المرفق إلى: ${attachmentCandidates.joinToString { vm.meetingImageDestination(it.id) }.ifBlank { "لا يوجد مشارك متوافق" }}.")
                    if (pendingMeetingImage != null && imageExcluded.isNotEmpty()) {
                        Text("لن تصل الصورة إلى: ${imageExcluded.joinToString { it.displayName }}؛ مزودهم لا يعلن دعم الصور.", color = MaterialTheme.colorScheme.error)
                    }
                    if (pendingMeetingImage != null) {
                        Text("ستغادر الصورة الهاتف إلى خوادم المزودين وقد تخضع لسياسات الاحتفاظ لديهم؛ لا ترفق بيانات حساسة.")
                        Text("الصورة مصغرة بعد إزالة بيانات EXIF/GPS، ولا تُحفظ في سجل الاجتماع.")
                    }
                    pendingMeetingDocument?.let { document ->
                        Text("سيُرسل النص المستخرج محليًا من «${document.name}» إلى المشاركين. لن يُرفع الملف الخام.")
                        if (document.truncated) Text("تحذير: النص جزئي وقد لا يشمل كامل المستند.", color = MaterialTheme.colorScheme.error)
                        document.note?.let { Text("ملاحظة المستخرج: $it", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary) }
                        Text("النص المرسل: ${document.text.length} حرفًا كحد أقصى. سيغادر الهاتف إلى خوادم المزودين وقد يخضع لسياسات الاحتفاظ لديهم. لا ترسل ملفًا حساسًا.")
                        Text("الصيغ المدعومة هنا: PDF وTXT وMD وCSV وJSON وDOCX وXLSX. قد لا يُستخرج نص PDF العربي إذا استخدم خطوط CID مضمنة أو كان صورة ممسوحة.")
                        Text("مقتطف من النص المستخرج: ${document.text.take(420)}", fontSize = 10.sp, maxLines = 6)
                    }
                    Text("تُحذف المرفقات المؤقتة من ذاكرة الاجتماع بعد انتهاء الجولة أو مقاطعتها. لا تُخزّن بايتات الصور أو نص المستند في سجل الاجتماع.")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = attachmentCandidates.isNotEmpty(),
                    onClick = {
                        val image = pendingMeetingImage
                        val document = pendingMeetingDocument
                        if ((image != null || document != null) && attachmentCandidates.isNotEmpty()) {
                            val defaultPrompt = when {
                                image != null && document != null -> "حلّل الصورة ونص المستند المرفقين واربطهما بموضوع الاجتماع."
                                image != null -> "حلّل الصورة المرفقة واشرح ما يظهر فيها في سياق موضوع الاجتماع."
                                else -> "حلّل نص المستند المرفق وقدّم أهم النقاط المرتبطة بموضوع الاجتماع."
                            }
                            m.managerSays(
                                input.trim().ifBlank { defaultPrompt },
                                attachmentCandidates.map { it.id },
                                listOfNotNull(image),
                                document,
                            )
                            input = ""
                            vm.clearMeetingImageForRoom()
                            vm.clearMeetingDocumentForRoom()
                        }
                        confirmAttachmentSend = false
                    },
                ) { Text("تأكيد الإرسال للمشاركين") }
            },
            dismissButton = { TextButton(onClick = { confirmAttachmentSend = false }) { Text("إلغاء") } },
        )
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
            Text(android.text.format.DateFormat.format("HH:mm:ss", msg.timestamp).toString(), fontSize = 9.sp, color = Color(0xFFB0BEC5))
            Text(msg.text, fontSize = 14.sp)
            if (msg.images.isNotEmpty()) Text("📎 صورة مرفقة لهذه الجولة", fontSize = 10.sp, color = Color(0xFFB0BEC5))
            if (msg.document != null) Text("📄 ملف مرفق لهذه الجولة", fontSize = 10.sp, color = Color(0xFFB0BEC5))
            msg.heardText?.let { Text("سُمع صوتيًا: $it", fontSize = 11.sp, color = Color(0xFFB0BEC5)) }
        }
    }
}

/**
 * Compact live room stage for the interactive meeting tab. Participant highlighting is driven
 * only by MeetingManager's actual speaking/running/enabled/readiness flows; tap a card to route
 * the existing composer to that participant. The transcript below remains the complete event log.
 */
@Composable
private fun LiveHolographicMeetingPanel(
    container: AppContainer,
    running: Boolean,
    coreState: CoreState,
    level: Float,
    levelReal: Boolean,
    participants: List<Participant>,
    enabled: Map<String, Boolean>,
    speaking: String?,
    memberActivity: Map<String, MeetingMemberActivity>,
    turnTimes: Map<String, TurnTimes>,
    voiceOn: Boolean,
    readAloud: Boolean,
    speechAvailable: Boolean,
    target: String?,
    onSelectTarget: (String?) -> Unit,
    isReady: (String) -> Boolean,
    onSetEnabled: (String, Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().border(1.dp, Color(0x7758BFE8), RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF091B2D)),
    ) {
        Column(Modifier.fillMaxWidth().padding(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CharacterFace(
                    c = container,
                    state = if (running && coreState == CoreState.IDLE) CoreState.MEETING else coreState,
                    level = level,
                    levelReal = levelReal,
                    animated = true,
                    size = 54.dp,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("غرفة الاجتماع الهولوجرامية", color = Color(0xFF9FEAFF), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(if (running) "جلسة مباشرة • ${coreState.label}" else "المساحة جاهزة لبدء الاجتماع", color = Color(0xFFBDD3E2), fontSize = 10.sp)
                    val activeParticipant = participants.firstOrNull { it.id == speaking }
                    val liveActivity = activeParticipant?.let { memberActivity[it.id] }
                    Text(
                        when {
                            liveActivity == MeetingMemberActivity.SPEAKING -> "يتحدث الآن: ${activeParticipant?.displayName}"
                            liveActivity == MeetingMemberActivity.THINKING -> "يفكر الآن: ${activeParticipant?.displayName}"
                            liveActivity == MeetingMemberActivity.WAITING -> "ينتظر دوره: ${activeParticipant?.displayName}"
                            running -> "لا يوجد مشارك يتحدث الآن"
                            else -> "دحروجة جاهزة مع قائمة المشاركين المضبوطة"
                        },
                        color = if (liveActivity == MeetingMemberActivity.SPEAKING) Color(0xFF69DFA5) else Color(0xFFBDD3E2),
                        fontSize = 10.sp,
                    )
                    Text(
                        when {
                            voiceOn -> "تبادل الصوت بين المشاركين: مفعّل"
                            readAloud && speechAvailable -> "قراءة الردود: مفعّلة"
                            else -> "نمط الاجتماع: نصّي"
                        },
                        color = Color(0xFF8EB4CE), fontSize = 9.sp,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("المشاركون • اضغط لتوجيه رسالتك", color = Color(0xFF9FEAFF), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(if (target == null) "للجميع" else "موجّه", color = Color(0xFF8EB4CE), fontSize = 9.sp)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                participants.forEach { participant ->
                    val isOn = participant.isManager || enabled[participant.id] == true
                    val ready = participant.isManager || isReady(participant.id)
                    val selected = !participant.isManager && target == participant.id
                    val activity = memberActivity[participant.id] ?: if (isOn) MeetingMemberActivity.READY else MeetingMemberActivity.DISABLED
                    val statusText = when {
                        !ready -> "غير جاهز"
                        activity == MeetingMemberActivity.DISABLED -> "موقوف"
                        activity == MeetingMemberActivity.WAITING -> "ينتظر دوره"
                        activity == MeetingMemberActivity.THINKING -> "يفكر الآن"
                        activity == MeetingMemberActivity.SPEAKING -> "يتحدث الآن"
                        activity == MeetingMemberActivity.DONE -> "أنهى الرد"
                        activity == MeetingMemberActivity.FAILED -> "فشل الرد"
                        activity == MeetingMemberActivity.STOPPED -> "توقف"
                        else -> "جاهز"
                    }
                    val tone = when (activity) {
                        MeetingMemberActivity.SPEAKING, MeetingMemberActivity.DONE -> Color(0xFF69DFA5)
                        MeetingMemberActivity.THINKING, MeetingMemberActivity.WAITING -> Color(0xFF62D6FF)
                        MeetingMemberActivity.FAILED -> Color(0xFFFF8A80)
                        MeetingMemberActivity.STOPPED -> Color(0xFFFFB74D)
                        else -> if (!ready) Color(0xFFFF8A80) else if (selected) Color(0xFF62D6FF) else Color(0xFF58758D)
                    }
                    Card(
                        onClick = { if (!participant.isManager) onSelectTarget(if (selected) null else participant.id) },
                        modifier = Modifier.width(104.dp).border(1.dp, tone.copy(alpha = 0.8f), RoundedCornerShape(13.dp)),
                        shape = RoundedCornerShape(13.dp),
                        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF143D57) else Color(0xFF102840)),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(participant.displayName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
                            Text(
                                if (participant.isManager) "مدير الاجتماع" else statusText,
                                color = tone, fontSize = 9.sp, maxLines = 1,
                            )
                            turnTimes[participant.id]?.let { times ->
                                val started = times.startedAt?.let { android.text.format.DateFormat.format("HH:mm:ss", it).toString() } ?: return@let
                                val took = times.durationMs?.let { " • ${(it + 500) / 1000} ث" } ?: ""
                                Text("بدأ $started$took", color = Color(0xFF8EB4CE), fontSize = 8.sp, maxLines = 1)
                            }
                            if (!participant.isManager) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isOn) "مفعّل" else "موقوف", color = Color(0xFF9FB7CB), fontSize = 8.sp, modifier = Modifier.weight(1f))
                                    Switch(
                                        checked = isOn,
                                        enabled = ready && !participant.isManager,
                                        onCheckedChange = { onSetEnabled(participant.id, it) },
                                        modifier = Modifier.height(24.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
