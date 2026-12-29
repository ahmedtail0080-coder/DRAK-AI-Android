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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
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
    voiceChatOn: Boolean = false,
    onPickImage: () -> Unit = {},
    onTakePhoto: () -> Unit = {}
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
    var composerFocused by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf("auto") }
    var mode by remember { mutableStateOf(vm.registry.executionMode) }
    var speak by remember(speakerStatus) { mutableStateOf(vm.voiceReplyOn()) }
    var cloudVoice by remember { mutableStateOf(vm.db.getSetting("voice.cloud") == "1") }
    val cloudVoiceAvailable = vm.keys.openAiKey.isNotBlank()
    val speechAvailable = speakerStatus is SpeakerStatus.Ready || (cloudVoice && cloudVoiceAvailable)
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
    val clipboard = LocalClipboardManager.current
    val persona = vm.container.persona.collectAsState().value
    val attachedImage by vm.pendingImage.collectAsState()
    val conv = remember(convId, busy, tick) { vm.db.conversations.get(convId) }
    val project = remember(conv?.projectId, tick) { conv?.projectId?.let { vm.db.projects.get(it)?.name } }
        val imageRouteReady = when {
            attachedImage == null -> true
            choice != "auto" -> vm.providers.info(choice)?.let { it.config.enabled && it.hasKey && it.caps.images } == true
            vm.db.getSetting("brain.arabicBridge") == "1" -> usable.any { it.config.id == com.drak.ai.model.Ids.GEMINI && it.caps.images }
            vm.db.getSetting("brain.cloudFallback") == "1" -> usable.any { it.caps.images }
            else -> vm.providers.info(com.drak.ai.model.Ids.DRAK)?.let { it.config.enabled && it.hasKey && it.caps.images } == true
        }

    Column(
        Modifier.fillMaxSize()
            .background(ChatBackground)
            // MainActivity uses android:windowSoftInputMode="adjustResize"; do not apply imePadding a second time.
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Reserve the composer first at the outer level. The transcript and controls get only the remaining height.
        Column(Modifier.weight(1f).fillMaxWidth()) {
        // Compact identity header: it yields vertical room to the composer while the keyboard is open.
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!composerFocused) {
                CharacterFace(
                    vm.container, state, level, vm.core.levelReal.collectAsState().value,
                    animated = !lite, size = 48.dp
                )
                Spacer(Modifier.width(10.dp))
            }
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
            if (!composerFocused) IconButton(onClick = {
                if (speakerStatus !is SpeakerStatus.Ready && !cloudVoiceAvailable) {
                    com.drak.ai.voice.VoiceSetup.open(ctx)
                } else if (speakerStatus !is SpeakerStatus.Ready && !cloudVoice) {
                    advanced = true
                } else {
                    speak = !speak
                    vm.db.setSetting("voice.speak", if (speak) "1" else "0")
                    if (!speak) vm.speaker.stop()
                }
            }) {
                Text(if (speak && speechAvailable) "🔊" else "🔇", fontSize = 18.sp)
            }
            if (!composerFocused) TextButton(onClick = { advanced = !advanced }) {
                Text(if (advanced) "إخفاء ▲" else "خيارات ▼", color = ChatAccent, fontSize = 12.sp)
            }
        }

        if (!composerFocused) {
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

        }

        if (advanced && !composerFocused) {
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
                    if (cloudVoiceAvailable) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("صوت سحابي من OpenAI", color = ChatText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("يُرسل نص الرد إلى OpenAI لتحويله إلى صوت؛ قد تُحتسب تكلفة API. مغلق افتراضيًا.", color = ChatMuted, fontSize = 10.sp)
                            }
                            Switch(
                                checked = cloudVoice,
                                onCheckedChange = {
                                    cloudVoice = it
                                    vm.db.setSetting("voice.cloud", if (it) "1" else "0")
                                    if (it && vm.db.getSetting("voice.speak") == null) {
                                        speak = true
                                        vm.db.setSetting("voice.speak", "1")
                                    }
                                    if (!it && speakerStatus !is SpeakerStatus.Ready) {
                                        vm.speaker.stop()
                                        speak = false
                                        vm.db.setSetting("voice.speak", "0")
                                    }
                                }
                            )
                        }
                    } else {
                        Text("الصوت السحابي يحتاج مفتاح OpenAI في الإعدادات. يمكنك تثبيت صوت عربي على الهاتف لاستخدام النطق المحلي دون إرسال النص للصوت السحابي.", color = ChatMuted, fontSize = 10.sp)
                    }
                    Text("سرعة الصوت", color = ChatMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(0.8f, 1.0f, 1.3f).forEach { r ->
                            FilterChip(rate == r, { rate = r; vm.speaker.rate = r }, label = { Text("${r}x") })
                        }
                    }
                    Text(if (cloudVoice && cloudVoiceAvailable && speakerStatus !is SpeakerStatus.Ready) "حالة الصوت: النطق السحابي عبر OpenAI مفعّل (قد تُحتسب رسوم)" else "حالة الصوت: $voiceNote", color = ChatMuted, fontSize = 11.sp)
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
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            enabled = speakerStatus is SpeakerStatus.Ready || (cloudVoice && cloudVoiceAvailable),
                            onClick = { vm.speaker.speak("أهلًا، أنا دحروجة. ده اختبار الصوت.") }
                        ) { Text("🔈 جرّب الصوت") }
                        OutlinedButton(onClick = onVoiceChat) {
                            Text(if (voiceChatOn) "⏹ إنهاء المحادثة الصوتية" else "🎙 محادثة صوتية مستمرة")
                        }
                        OutlinedButton(onClick = { com.drak.ai.voice.VoiceSetup.open(ctx) }) {
                            Text("تثبيت/اختيار صوت")
                        }
                    }
                    if (speakerStatus !is SpeakerStatus.Ready && !cloudVoice) {
                        Text(com.drak.ai.voice.VoiceSetup.GUIDE, color = ChatMuted, fontSize = 11.sp)
                    }
                }
            }
        }

        if (!composerFocused && usable.isEmpty()) {
            Text(
                "لا يوجد مزود جاهز: أضف مفتاحًا في الإعدادات وفعّل المزود من تبويب النماذج.",
                color = Color(0xFFFFA0A0), fontSize = 11.sp
            )
        }
        if (!composerFocused) (speakerStatus as? SpeakerStatus.Unavailable)?.let {
            if (!cloudVoice || !cloudVoiceAvailable) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("لا يوجد صوت عربي محلي. ثبّت بيانات العربية أو فعّل صوت OpenAI السحابي من الخيارات.", color = Color(0xFFFFA0A0), fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { com.drak.ai.voice.VoiceSetup.open(ctx) }) { Text("إعداد الصوت", color = ChatAccent) }
            } else {
                Text("النطق السحابي مفعّل عبر OpenAI وقد تُحتسب رسوم على كل رد صوتي.", color = Color(0xFFFFC080), fontSize = 10.sp)
            }
        }

        if (lines.isEmpty() && composerFocused) {
            Spacer(Modifier.weight(1f))
        } else if (lines.isEmpty()) {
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
                                MessageBody(line.text, color = ChatText, fontSize = 14.sp, lineHeight = 21.sp, onOpenLink = { openMessageLink(ctx, it) })
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(
                                        modifier = Modifier.testTag("drak-copy-message"),
                                        onClick = {
                                            clipboard.setText(AnnotatedString(line.text))
                                            Toast.makeText(ctx, "تم نسخ نص الرسالة", Toast.LENGTH_SHORT).show()
                                        }
                                    ) { Text("نسخ", color = ChatMuted, fontSize = 11.sp) }
                                }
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
                                MessageBody(line.text, color = ChatText, fontSize = 14.sp, lineHeight = 22.sp, onOpenLink = { openMessageLink(ctx, it) })
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                    TextButton(
                                        modifier = Modifier.testTag("drak-copy-message"),
                                        onClick = {
                                            clipboard.setText(AnnotatedString(line.text))
                                            Toast.makeText(ctx, "تم نسخ نص الرسالة", Toast.LENGTH_SHORT).show()
                                        }
                                    ) { Text("نسخ النص", color = ChatMuted, fontSize = 11.sp) }
                                }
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

        // Media actions are visible before typing; when the keyboard is open the composer gets the full width and height.
        if (!composerFocused) {

        // The primary voice and media actions are visible in the chat; none are hidden in advanced settings.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AssistChip(
                onClick = onPickImage,
                label = { Text("صورة", fontSize = 11.sp) },
                leadingIcon = { Text("🖼", fontSize = 13.sp) },
                colors = AssistChipDefaults.assistChipColors(containerColor = ChatSurfaceRaised, labelColor = ChatText)
            )
            AssistChip(
                onClick = onTakePhoto,
                label = { Text("كاميرا", fontSize = 11.sp) },
                leadingIcon = { Text("📷", fontSize = 13.sp) },
                colors = AssistChipDefaults.assistChipColors(containerColor = ChatSurfaceRaised, labelColor = ChatText)
            )
            AssistChip(
                onClick = onDictate,
                label = { Text(if (listening) "إيقاف الإملاء" else "إملاء صوتي", fontSize = 11.sp) },
                leadingIcon = { Text(if (listening) "⏹" else "🎤", fontSize = 13.sp) },
                colors = AssistChipDefaults.assistChipColors(containerColor = ChatSurfaceRaised, labelColor = ChatText)
            )
            AssistChip(
                onClick = onVoiceChat,
                label = { Text(if (voiceChatOn) "إيقاف الصوت" else "محادثة صوتية", fontSize = 11.sp) },
                leadingIcon = { Text(if (voiceChatOn) "⏹" else "🎙", fontSize = 13.sp) },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = if (voiceChatOn) Color(0xFF285A50) else ChatSurfaceRaised,
                    labelColor = ChatText
                )
            )
        }


        }

        if (attachedImage != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ChatSurfaceRaised).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("📎 صورة جاهزة للإرسال إلى النموذج", color = ChatAccent, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.clearImage() }) { Text("إزالة", color = Color(0xFFFFA0A0)) }
            }
        }

        if (attachedImage != null && !imageRouteReady) {
            Text(
                "الصورة جاهزة، لكن المسار الحالي لا يدعم الصور. افتح «خيارات» واختر OpenAI أو Claude أو Gemini. لن تُرسل الصورة تلقائيًا إلى مزود آخر.",
                color = Color(0xFFFFC080), fontSize = 11.sp
            )
        }

        }

        // Composer is outside the weighted content so it always receives a measurable touch target.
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
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("اكتب رسالة لدحروجة…", color = ChatMuted, fontSize = 14.sp) },
                    modifier = Modifier.weight(1f)
                        .testTag("drak-chat-composer")
                        .onFocusChanged { composerFocused = it.isFocused || it.hasFocus },
                    maxLines = 3,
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
                        enabled = (input.isNotBlank() || attachedImage != null) && imageRouteReady,
                        onClick = {
                            val outgoing = input.ifBlank { if (attachedImage != null) "اشرح الصورة المرفقة." else "" }
                            val images = attachedImage?.let { listOf(it) } ?: emptyList()
                            if (vm.askWithImages(choice, outgoing, images)) input = ""
                        },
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
            title = { Text("طلب موافقة: ${p.spec.name}") },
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


private data class PositionedMessageLink(
    val start: Int,
    val endExclusive: Int,
    val label: String,
    val url: String,
)

@Composable
internal fun MessageBody(
    text: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    onOpenLink: (String) -> Unit,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null
) {
    val segments = remember(text) { MessageLinkParser.parse(text) }
    val links = remember(segments) {
        buildList {
            var offset = 0
            segments.forEach { segment ->
                when (segment) {
                    is MessageTextSegment.Plain -> offset += segment.text.length
                    is MessageTextSegment.Link -> {
                        add(
                            PositionedMessageLink(
                                start = offset,
                                endExclusive = offset + segment.label.length,
                                label = segment.label,
                                url = segment.url,
                            )
                        )
                        offset += segment.label.length
                    }
                }
            }
        }
    }
    val annotated = remember(segments, color) {
        buildAnnotatedString {
            segments.forEach { segment ->
                when (segment) {
                    is MessageTextSegment.Plain -> append(segment.text)
                    is MessageTextSegment.Link -> withStyle(
                        SpanStyle(color = ChatAccent, textDecoration = TextDecoration.Underline)
                    ) { append(segment.label) }
                }
            }
        }
    }
    var layoutResult by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val latestLayout = rememberUpdatedState(layoutResult)
    val latestOpen = rememberUpdatedState(onOpenLink)

    Text(
        text = annotated,
        modifier = Modifier
            .pointerInput(annotated, links) {
                detectTapGestures { position ->
                    val characterOffset = latestLayout.value?.getOffsetForPosition(position)
                    val target = characterOffset?.let { offset ->
                        links.firstOrNull { offset >= it.start && offset < it.endExclusive }
                    }
                    target?.let { latestOpen.value(it.url) }
                }
            }
            .semantics {
                if (links.size == 1) {
                    onClick(label = "فتح \${links.single().label}") {
                        latestOpen.value(links.single().url)
                        true
                    }
                } else if (links.isNotEmpty()) {
                    customActions = links.map { link ->
                        CustomAccessibilityAction("فتح \${link.label}") {
                            latestOpen.value(link.url)
                            true
                        }
                    }
                }
            },
        onTextLayout = {
            layoutResult = it
            onTextLayout?.invoke(it)
        },
        style = TextStyle(color = color, fontSize = fontSize, lineHeight = lineHeight)
    )
}

internal fun openMessageLink(context: android.content.Context, rawUrl: String) {
    val safeUrl = MessageLinkParser.safeHttpUrl(rawUrl) ?: return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
    try {
        context.startActivity(Intent.createChooser(intent, "فتح الرابط باستخدام"))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "لا يوجد تطبيق لفتح هذا الرابط", Toast.LENGTH_SHORT).show()
    }
}

