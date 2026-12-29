package com.drak.ai

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.drak.ai.core.container
import com.drak.ai.ui.*

class MainActivity : ComponentActivity() {
    private val vm: MeetingViewModel by viewModels()
    private var startTab by mutableIntStateOf(-1)
    private var startCommand by mutableStateOf<String?>(null)
    private var dictationRef: com.drak.ai.voice.Dictation? = null
    private var loopStopper: (String) -> Unit = {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readIntent(intent)
        val c = applicationContext.container
        c.db.markRunningAsInterrupted()
        runCatching { val n = c.db.plans.markInterrupted(System.currentTimeMillis()); if (n > 0) c.db.audit("agent-plan", "-", "plan", "", "PLANS_INTERRUPTED", "count=$n") }
        runCatching { val n = c.db.markInterrupted(); if (n > 0) c.db.audit("meeting", "-", "meeting", "", "MEETINGS_INTERRUPTED", "count=$n") }
        c.refreshOnline()
        c.db.purgeLogs(c.db.getSetting("retention.days")?.toIntOrNull() ?: 30)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF72DCC0),
                onPrimary = Color(0xFF08231D),
                secondary = Color(0xFF8DB9FF),
                onSecondary = Color(0xFF08172D),
                background = Color(0xFF0B1015),
                onBackground = Color(0xFFF2F6F8),
                surface = Color(0xFF151D25),
                onSurface = Color(0xFFF2F6F8),
                surfaceVariant = Color(0xFF1B2630),
                onSurfaceVariant = Color(0xFF9BAAB4),
                error = Color(0xFFFF8A8A)
            ), shapes = Shapes(
                small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(30.dp)
            )) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) { Root(c) }
                }
            }
        }
    }

    override fun onStop() {
        loopStopper("التطبيق خرج من الشاشة؛ أوقفتُ المحادثة الصوتية")
        dictationRef?.cancel() // never keep the microphone open while the app is not visible
        Thread { runCatching { applicationContext.container.sdMemory.autoSaveIfDue() } }.start()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(i: Intent?) {
        startTab = i?.getIntExtra(EXTRA_TAB, -1) ?: -1
        // A command is consumed only by the exact internal launch that queued it.
        // The exported Activity ignores both arbitrary command extras and requests lacking the one-time token.
        val db = applicationContext.container.db
        val suppliedToken = i?.getStringExtra(EXTRA_INTERNAL_COMMAND_TOKEN)
        val storedToken = db.getSetting("launcher.pending_command_token")
        val authorized = !suppliedToken.isNullOrBlank() && !storedToken.isNullOrBlank() &&
            java.security.MessageDigest.isEqual(
                suppliedToken.toByteArray(Charsets.UTF_8),
                storedToken.toByteArray(Charsets.UTF_8),
            )
        startCommand = null
        if (authorized) {
            val queuedAt = db.getSetting("launcher.pending_command_at")?.toLongOrNull()
            val fresh = queuedAt != null && (System.currentTimeMillis() - queuedAt) in 0..30_000
            startCommand = if (fresh) db.getSetting("launcher.pending_command")?.takeIf { it.isNotBlank() } else null
            db.setSetting("launcher.pending_command", "")
            db.setSetting("launcher.pending_command_at", "")
            db.setSetting("launcher.pending_command_token", "")
        }
    }

    @Composable
    private fun Root(c: com.drak.ai.core.AppContainer) {
        var tab by rememberSaveable { mutableStateOf(TAB_HOME) } // survives rotation/recreation
        var lite by remember { mutableStateOf(c.liteMode()) }
        var dictated by remember { mutableStateOf<String?>(null) }

        // Chat attachments: import from gallery or capture a photo with Android's camera app.
        val chatImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) vm.loadImage(uri)
        }
        val chatCamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
            if (bitmap != null) {
                val bytes = java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
                    out.toByteArray()
                }
                vm.loadImageBytes(bytes)
                bitmap.recycle()
            }
        }

        // Declaring CAMERA in the manifest makes Android's camera intent require the permission too; launching it
        // without the grant throws SecurityException (API 23+). Ask first, only after the user pressed the camera button.
        val chatCameraPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            when (com.drak.ai.camera.CameraGate.onPermissionResult(ok)) {
                com.drak.ai.camera.CameraGate.AfterRequest.LAUNCH_CAMERA -> chatCamera.launch(null)
                com.drak.ai.camera.CameraGate.AfterRequest.SHOW_GALLERY_FALLBACK ->
                    android.widget.Toast.makeText(this@MainActivity, com.drak.ai.camera.CameraGate.DENIED_MESSAGE, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val takeChatPhoto = {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
            when (com.drak.ai.camera.CameraGate.onTap(granted)) {
                com.drak.ai.camera.CameraGate.Action.LAUNCH_CAMERA -> chatCamera.launch(null)
                com.drak.ai.camera.CameraGate.Action.REQUEST_PERMISSION -> chatCameraPerm.launch(Manifest.permission.CAMERA)
            }
        }

        // Deep links from the launcher
        LaunchedEffect(startTab) { if (startTab in Nav.pageLabels.indices) { tab = startTab; startTab = -1 } }
        LaunchedEffect(startCommand) { startCommand?.let { cmd -> tab = 1; vm.ask("auto", cmd); startCommand = null } }

        var loopRef by remember { mutableStateOf<com.drak.ai.voice.ConversationLoop?>(null) }
        var voiceTarget by remember { mutableStateOf("chat") } // chat | meeting; the same mic is never routed to both
        val dictation = remember {
            com.drak.ai.voice.Dictation(
                c.core, com.drak.ai.voice.AndroidSpeech(this@MainActivity),
                onText = { t -> val l = loopRef; if (l != null && l.active) l.onHeard(t) else dictated = t },
                log = { c.db.log("WARN", "voice", it) },
                onEnded = { delivered, msg -> loopRef?.onListenEnded(delivered, msg) },
            ).also { dictationRef = it }
        }
        val micGranted = { androidx.core.content.ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        val loop = remember {
            com.drak.ai.voice.ConversationLoop(
                listen = { if (!micGranted() || !dictation.ui.value.phase.let { it == com.drak.ai.voice.ListenPhase.IDLE }) false else { vm.speaker.stop(); dictation.onPermissionResult(true); dictation.ui.value.phase == com.drak.ai.voice.ListenPhase.LISTENING } },
                send = { t ->
                    if (voiceTarget == "meeting") {
                        val hasParticipant = vm.manager.participants.any { p -> !p.isManager && vm.manager.enabledMap.value[p.id] == true }
                        if (!vm.manager.running.value) {
                            loopRef?.onReply(false, false)
                            true
                        } else if (!hasParticipant) {
                            loopRef?.onReply(false, false)
                            true
                        } else {
                            vm.manager.managerSays(t)
                            true
                        }
                    } else {
                        vm.ask("auto", t) { ok, spoke -> loopRef?.onReply(ok, spoke) }
                    }
                },
            ).also { loopRef = it; loopStopper = { r -> it.stop(r) } }
        }
        val speaking by vm.speaker.speaking.collectAsState()
        val convUi by loop.ui.collectAsState()
        val meetingRoundActive by vm.manager.roundActive.collectAsState()
        val meetingRunning by vm.manager.running.collectAsState()
        LaunchedEffect(meetingRunning, voiceTarget) {
            if (!meetingRunning && voiceTarget == "meeting" && loop.active) {
                loop.stop("انتهى اجتماع النماذج؛ أوقفت الاستماع.")
                dictation.cancel()
                vm.speaker.stop()
            }
        }
        // Chat mode: wait for local TTS to finish before reopening the microphone.
        LaunchedEffect(convUi.phase, speaking, voiceTarget) {
            if (voiceTarget == "chat" && convUi.phase == com.drak.ai.voice.ConvPhase.SPEAKING) {
                if (speaking) { while (vm.speaker.speaking.value) kotlinx.coroutines.delay(150); kotlinx.coroutines.delay(350); loop.onSpeechDone() }
                else { kotlinx.coroutines.delay(5000); if (!vm.speaker.speaking.value) loop.onSpeechDone() }
            }
        }
        // Meeting mode: one heard utterance is sent to the active meeting, then listening resumes only after its round finishes.
        LaunchedEffect(convUi.phase, meetingRoundActive, voiceTarget) {
            if (voiceTarget == "meeting" && convUi.phase == com.drak.ai.voice.ConvPhase.THINKING && !meetingRoundActive) {
                // If participant text is being read aloud locally, wait for that output before reopening the mic.
                val localVoiceReady = vm.speaker.status.value is com.drak.ai.voice.SpeakerStatus.Ready
                val cloudVoiceReady = vm.db.getSetting("voice.cloud") == "1" && vm.keys.openAiKey.isNotBlank()
                val readAloudSetting = vm.db.getSetting("meeting.readAloud")
                val readAloudEnabled = readAloudSetting?.let { it == "1" } ?: (localVoiceReady || cloudVoiceReady)
                if (!vm.manager.voiceOn && readAloudEnabled && (localVoiceReady || cloudVoiceReady)) {
                    var startWait = 0
                    while (!vm.speaker.speaking.value && startWait < 3000) {
                        kotlinx.coroutines.delay(100)
                        startWait += 100
                    }
                    while (vm.speaker.speaking.value) kotlinx.coroutines.delay(150)
                    kotlinx.coroutines.delay(250)
                } else {
                    kotlinx.coroutines.delay(350)
                }
                // Speech has already finished (or is unavailable); advance directly to listening, not SPEAKING.
                loop.onReply(true, false)
            }
        }
        DisposableEffect(Unit) { onDispose { dictation.shutdown(); dictationRef = null } }
        var voiceChatAfterGrant by remember { mutableStateOf(false) }
        val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (voiceChatAfterGrant) { voiceChatAfterGrant = false; if (ok) loopRef?.start() else dictation.onPermissionResult(false) }
            else dictation.onPermissionResult(ok)
            vm.bump()
        }
        val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::backupTo) }
        val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::restoreFrom) }
        // Tapping the mic: stop any spoken reply first, then ask Android for the permission (or reuse it). Never starts by itself.
        val grantOnly = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (!ok) c.db.log("WARN", "voice", "microphone permission denied (security tab)")
            vm.bump()
        }
        val dictate = {
            if (dictation.ui.value.phase != com.drak.ai.voice.ListenPhase.IDLE) dictation.stop()
            else { vm.speaker.stop(); micPerm.launch(Manifest.permission.RECORD_AUDIO) }
        }
        val toggleVoiceChat: (String) -> Unit = { target ->
            if (loop.active && voiceTarget == target) {
                loop.stop("أوقفتَ المحادثة الصوتية")
                dictation.cancel()
                vm.speaker.stop()
            } else {
                if (loop.active) {
                    loop.stop("تم تغيير وجهة المحادثة الصوتية")
                    dictation.cancel()
                    vm.speaker.stop()
                }
                voiceTarget = target
                if (micGranted()) loop.start()
                else { voiceChatAfterGrant = true; micPerm.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().testTag("drak-root-page-$tab")) {
            com.drak.ai.ui.ScreenShareBanner(vm)
            // Keep opt-in gaze tracking available on Home, Chat and Meeting, not Chat only.
            FaceTrackingEffect(c, lite, characterVisible = tab == TAB_HOME || tab == TAB_CHAT || tab == TAB_ROOM)
            com.drak.ai.ui.ConversationBar(loop) { dictation.cancel(); vm.speaker.stop() }
            com.drak.ai.ui.ListeningBar(dictation) { vm.speaker.stop(); micPerm.launch(Manifest.permission.RECORD_AUDIO) }
            val section = Nav.sectionOf(tab)
            ScrollableTabRow(selectedTabIndex = section, edgePadding = 10.dp, containerColor = Color(0xFF0B1015), contentColor = Color(0xFF72DCC0)) {
                Nav.sections.forEachIndexed { i, sec -> Tab(section == i, { if (i != section) tab = sec.pages.first() }, selectedContentColor = Color(0xFF72DCC0), unselectedContentColor = Color(0xFF9BAAB4), text = { Text(sec.title) }) }
            }
            if (Nav.sections[section].pages.size > 1) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Nav.sections[section].pages.forEach { p -> FilterChip(tab == p, { tab = p }, label = { Text(Nav.label(p)) }) }
            }
            when (tab) {
                TAB_HOME -> HomeScreen(vm, lite, onMeeting = { tab = TAB_MEETINGS }, onChat = { tab = TAB_CHAT }, onFiles = { tab = TAB_FILES }, onSettings = { tab = TAB_SETTINGS }, onMic = { dictate(); tab = TAB_CHAT })
                TAB_ROOM -> MeetingScreen(
                    vm, dictated, { dictated = null }, dictate, { tab = TAB_SETTINGS },
                    onVoiceChat = { toggleVoiceChat("meeting") },
                    voiceChatOn = convUi.active && voiceTarget == "meeting",
                )
                TAB_CHAT -> ChatScreen(vm, lite, dictated, { dictated = null }, dictate, onConversations = { tab = TAB_CONVS }, onVoiceChat = { toggleVoiceChat("chat") },
                    voiceChatOn = convUi.active && voiceTarget == "chat",
                    onPickImage = { chatImagePicker.launch("image/*") },
                    onTakePhoto = { takeChatPhoto() })
                TAB_MODELS -> ModelsScreen(vm)
                TAB_TASKS -> TasksScreen(vm)
                TAB_TOOLS -> ToolsScreen(vm)
                TAB_MEMORY -> MemoryScreen(vm)
                TAB_WORKSPACE -> WorkspaceScreen(vm)
                TAB_GITHUB -> GitHubScreen(vm)
                TAB_USAGE -> UsageScreen(vm)
                TAB_CONVS -> ConversationsScreen(vm, onOpened = { tab = TAB_CHAT })
                TAB_PLANS -> PlansScreen(vm)
                TAB_FILES -> FilesScreen(vm)
                TAB_DIAG -> DiagnosticsScreen(vm) { tab = TAB_PLANS }
                TAB_MCP -> McpScreen(vm)
                TAB_VISION -> com.drak.ai.ui.VisionScreen(vm, lite)
                TAB_PROJECTS -> ProjectsScreen(vm, onOpenConversation = { tab = TAB_CHAT })
                TAB_MEETINGS -> com.drak.ai.ui.MeetingsScreen(vm, c)
                TAB_SECURITY -> SecurityScreen(vm, onRequestMic = { grantOnly.launch(Manifest.permission.RECORD_AUDIO) },
                    onOpenAppSettings = { startActivity(c.permissions.appSettingsIntent()) },
                    onBackup = { saveFile.launch("drak-backup.json") }, onRestore = { openFile.launch(arrayOf("application/json", "*/*")) })
                else -> SettingsScreen(c, { lite = it }) { tab = if (c.providers.list().any { it.config.enabled && it.hasKey }) TAB_CHAT else TAB_SETTINGS }
            }
        }
    }

    companion object {
        const val TAB_ROOM = 0; const val TAB_CHAT = 1; const val TAB_MODELS = 2; const val TAB_TASKS = 3
        const val TAB_TOOLS = 4; const val TAB_MEMORY = 5; const val TAB_SECURITY = 6; const val TAB_SETTINGS = 7; const val TAB_WORKSPACE = 8; const val TAB_GITHUB = 9; const val TAB_USAGE = 10; const val TAB_MEETINGS = 11; const val TAB_CONVS = 12; const val TAB_PROJECTS = 13; const val TAB_PLANS = 14; const val TAB_FILES = 15; const val TAB_DIAG = 16; const val TAB_MCP = 17; const val TAB_VISION = 18; const val TAB_HOME = 19
        const val EXTRA_TAB = "drak.tab"
        const val EXTRA_COMMAND = "drak.command" // ignored for external intents; retained for old callers
        const val EXTRA_INTERNAL_COMMAND_TOKEN = "drak.internal_command_token"
    }
}
