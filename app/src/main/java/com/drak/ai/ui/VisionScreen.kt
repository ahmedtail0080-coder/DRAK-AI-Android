package com.drak.ai.ui

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.drak.ai.camera.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume

private fun label(s: VisionStatus, analyzing: Boolean): String = when {
    s.state == VisionState.UNAVAILABLE -> "غير متاح"
    s.state == VisionState.ERROR -> "خطأ"
    s.state == VisionState.REQUESTING_PERMISSION -> "يطلب الإذن"
    s.cameraOn && analyzing -> "يحلل"
    s.cameraOn -> "يعمل"
    else -> "متوقف"
}

/**
 * Camera vision. The camera runs only while this screen is visible and the user has pressed start; it is released when the
 * user leaves, the app goes to the background, or the permission is withdrawn. Nothing is sent to a provider without a
 * confirmation; the interactive mode needs its own time-limited consent and analyses one still every few seconds, never every frame.
 */
@Composable
fun VisionScreen(vm: MeetingViewModel, lite: Boolean) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val ctl = vm.vision
    val scope = rememberCoroutineScope()
    val st by ctl.status.collectAsState()
    val pending by vm.pendingImage.collectAsState()
    val answer by vm.imageAnswer.collectAsState()
    val liveAnswer by vm.liveAnswer.collectAsState()
    val fileBusy by vm.fileBusy.collectAsState()
    val tick by vm.tick.collectAsState()
    val providers = remember(tick) { vm.providers.list().filter { it.config.enabled && it.hasKey && it.caps.images } }
    var providerIdx by remember { mutableIntStateOf(0) }
    var question by remember { mutableStateOf("") }
    var confirmSend by remember { mutableStateOf(false) }
    var confirmLive by remember { mutableStateOf(false) }
    var liveBusy by remember { mutableStateOf(false) }
    val policy = remember { LiveVisionPolicy(LiveVisionPolicy.intervalFor(lite)) }
    var liveOn by remember { mutableStateOf(false) }

    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var stateObserver by remember { mutableStateOf<Pair<androidx.lifecycle.LiveData<CameraState>, Observer<CameraState>>?>(null) }

    fun hasPermission() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun releaseHardware() {
        policy.stop(); liveOn = false
        stateObserver?.let { (live, obs) -> runCatching { live.removeObserver(obs) } }; stateObserver = null
        runCatching { cameraProvider?.unbindAll() }
        imageCapture = null
    }
    fun release(reason: String) { releaseHardware(); ctl.stop(reason) }
    fun fail(message: String) { releaseHardware(); ctl.onCameraError(message) }

    fun bind(lens: Lens) {
        val provider = cameraProvider ?: run { fail("مزود الكاميرا غير جاهز"); return }
        try {
            stateObserver?.let { (live, obs) -> runCatching { live.removeObserver(obs) } }; stateObserver = null
            provider.unbindAll() // one lens at a time: release the old one before binding the next
            val selector = CameraSelector.Builder()
                .requireLensFacing(if (lens == Lens.FRONT) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK).build()
            val preview = Preview.Builder().setResolutionSelector(
                ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build(),
            ).build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
                .build()
            val camera = provider.bindToLifecycle(owner, selector, preview, capture)
            imageCapture = capture
            val live = camera.cameraInfo.cameraState
            val obs = Observer<CameraState> { s -> s.error?.let { e -> fail("انقطعت الكاميرا أو يستخدمها تطبيق آخر (رمز ${e.code})") } }
            live.observe(owner, obs); stateObserver = live to obs
            ctl.onBound()
        } catch (e: Exception) {
            fail("تعذّر تشغيل الكاميرا: ${e.javaClass.simpleName}")
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (ctl.onPermissionResult(granted)) bind(ctl.status.value.lens)
    }

    fun start() {
        if (!ctl.requestStart()) return
        if (hasPermission()) { if (ctl.onPermissionResult(true)) bind(ctl.status.value.lens) }
        else permLauncher.launch(Manifest.permission.CAMERA)
    }

    // Provider + which lenses really exist (never assumed); released on leaving/background.
    DisposableEffect(owner) {
        val f = ProcessCameraProvider.getInstance(ctx)
        f.addListener({
            runCatching {
                val p = f.get(); cameraProvider = p
                val lenses = buildSet {
                    if (p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) add(Lens.BACK)
                    if (p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) add(Lens.FRONT)
                }
                ctl.setAvailable(lenses)
            }.onFailure { ctl.setAvailable(emptySet()) }
        }, ContextCompat.getMainExecutor(ctx))
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) release("background")
            if (e == Lifecycle.Event.ON_RESUME && ctl.status.value.cameraOn && !hasPermission()) { ctl.onPermissionRevoked(); release("permission revoked") }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); release("left screen"); executor.shutdown() }
    }

    suspend fun takeStill(): Result<ByteArray> = suspendCancellableCoroutine { cont ->
        val cap = imageCapture
        if (cap == null) { cont.resume(Result.failure(IllegalStateException("الكاميرا متوقفة"))); return@suspendCancellableCoroutine }
        cap.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val r = try {
                    val buf = image.planes[0].buffer; val raw = ByteArray(buf.remaining()); buf.get(raw)
                    Result.success(CameraImage.upright(raw, image.imageInfo.rotationDegrees))
                } catch (t: Throwable) { // includes OutOfMemoryError on a 2 GB phone
                    Result.failure(IllegalStateException(if (t is OutOfMemoryError) "نقص في الذاكرة أثناء الالتقاط" else "تعذّر تجهيز الصورة"))
                } finally { image.close() }
                if (cont.isActive) cont.resume(r)
            }
            override fun onError(exception: ImageCaptureException) { if (cont.isActive) cont.resume(Result.failure(IllegalStateException("فشل الالتقاط (رمز ${exception.imageCaptureError})"))) }
        })
    }

    // Interactive mode loop: one still per interval, only while consented, running and not expired. Never per-frame.
    LaunchedEffect(liveOn) {
        while (liveOn && policy.active) {
            if (policy.expired() || !ctl.status.value.cameraOn) { policy.stop(); liveOn = false; break }
            if (ctl.status.value.state == VisionState.RUNNING && policy.tryBeginSend()) {
                liveBusy = true
                var ok = false
                try {
                    val still = takeStill().getOrNull()
                    val part = still?.let { com.drak.ai.files.ImagePrep.prepare(it).getOrNull() }
                    if (part != null) ok = vm.analyzeLive(part, policy.consentedProvider!!)
                } finally { policy.endSend(ok); liveBusy = false }
            }
            delay(500)
        }
        liveOn = policy.active
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("الرؤية بالكاميرا", style = MaterialTheme.typography.titleLarge)
        Surface(color = if (st.mustShowIndicator) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Text(
                (if (st.cameraOn) "● الكاميرا تعمل (${if (st.lens == Lens.FRONT) "أمامية" else "خلفية"}) — " else "") + "الحالة: " + label(st, liveBusy || fileBusy),
                Modifier.padding(8.dp), fontSize = 13.sp,
            )
        }
        st.message?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
        Text("لا تعمل الكاميرا إلا بعد ضغطك «تشغيل»، وتتوقف عند مغادرة الشاشة أو إخفاء التطبيق أو سحب الإذن. لا يُرسل أي شيء لمزود إلا بعد تأكيدك. لا أفترض أن جهازك يشغّل الكاميرتين معًا: يُستخدم عدسة واحدة في كل مرة.", fontSize = 11.sp)

        Box(Modifier.fillMaxWidth().height(260.dp)) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            if (!st.cameraOn) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) { Text("الكاميرا متوقفة") }
            }
        }

        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!st.cameraOn && st.state != VisionState.REQUESTING_PERMISSION) Button(enabled = st.state != VisionState.UNAVAILABLE, onClick = { start() }) { Text("تشغيل الكاميرا") }
            if (st.cameraOn) {
                Button(enabled = st.state == VisionState.RUNNING && st.available.size > 1, onClick = { ctl.beginSwitch()?.let { bind(it) } }) { Text("تبديل الكاميرا") }
                Button(enabled = st.state == VisionState.RUNNING && !liveBusy, onClick = {
                    if (ctl.beginCapture()) scope.launch {
                        takeStill().fold(
                            { bytes -> vm.loadImageBytes(bytes); ctl.endCapture(true) },
                            { err -> ctl.endCapture(false, err.message) },
                        )
                    }
                }) { Text("التقاط صورة") }
                OutlinedButton(onClick = { release("user") }) { Text("إيقاف الكاميرا") }
            }
        }
        if (st.available.size == 1 && st.state != VisionState.UNAVAILABLE) Text("هذا الجهاز يوفّر كاميرا واحدة فقط.", fontSize = 11.sp)

        HorizontalDivider()
        if (providers.isEmpty()) Text("لا يوجد مزود جاهز يدعم الصور (OpenAI أو Anthropic أو Gemini بمفتاح). الالتقاط يعمل محليًا لكن التحليل غير متاح.", fontSize = 11.sp)
        else {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                providers.forEachIndexed { i, p -> FilterChip(providerIdx.coerceAtMost(providers.size - 1) == i, { providerIdx = i }, label = { Text(p.config.displayName) }, modifier = Modifier.padding(end = 4.dp)) }
            }
        }
        val provider = providers.getOrNull(providerIdx.coerceAtMost((providers.size - 1).coerceAtLeast(0)))
        if (pending != null) {
            Text("لقطة جاهزة (~${pending!!.base64.length * 3 / 4 / 1024} ك.ب). تظهر أيضًا في «الملفات».", fontSize = 12.sp)
            if (provider != null) {
                OutlinedTextField(question, { question = it }, label = { Text("سؤالك عن الصورة (نصوص، أشياء، مستند…)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                Button(enabled = !fileBusy, onClick = { confirmSend = true }) { Text(if (fileBusy) "جارٍ التحليل…" else "حلّل (يرسل الصورة للمزود)") }
            }
            TextButton(onClick = { vm.clearImage() }) { Text("إزالة اللقطة") }
            answer?.let { Text("الإجابة (من ${it.providerId}):", fontSize = 11.sp); Text(it.text, fontSize = 12.sp) }
        }

        if (provider != null && st.cameraOn) {
            HorizontalDivider()
            Text("الرؤية التفاعلية", style = MaterialTheme.typography.titleMedium)
            Text("بعد موافقتك المستقلة تُرسل لقطة واحدة كل ${policy.intervalMs / 1000} ثوانٍ إلى المزود المختار لمدة أقصاها ${policy.maxDurationMs / 60000} دقائق ثم تتوقف وحدها. ليست بثًا مستمرًا.", fontSize = 11.sp)
            if (!liveOn) Button(enabled = st.state == VisionState.RUNNING, onClick = { confirmLive = true }) { Text("بدء الرؤية التفاعلية") }
            else {
                Text("● الرؤية التفاعلية تعمل — لقطات مُرسلة: ${policy.sent}", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { policy.stop(); liveOn = false }) { Text("إيقاف الرؤية التفاعلية") }
            }
            liveAnswer?.let { Text("آخر وصف: $it", fontSize = 12.sp) }
        }
    }

    if (confirmSend) {
        val p = providers.getOrNull(providerIdx.coerceAtMost((providers.size - 1).coerceAtLeast(0)))
        if (p != null) AlertDialog(onDismissRequest = { confirmSend = false }, title = { Text("إرسال الصورة إلى المزود؟") },
            text = { Text("ستُرسل الصورة (مصغّرة، بدون بيانات الموقع) مع سؤالك إلى ${p.config.displayName}. قد تُحتسب تكلفة، وقد تحتوي الصورة معلومات حساسة.") },
            confirmButton = { TextButton(onClick = { vm.askImage(question, p.config.id); confirmSend = false }) { Text("أرسل") } },
            dismissButton = { TextButton(onClick = { confirmSend = false }) { Text("إلغاء") } })
        else confirmSend = false
    }
    if (confirmLive) {
        val p = providers.getOrNull(providerIdx.coerceAtMost((providers.size - 1).coerceAtLeast(0)))
        if (p != null) AlertDialog(onDismissRequest = { confirmLive = false }, title = { Text("موافقة على الرؤية التفاعلية") },
            text = { Text("ستُرسل لقطة كل ${policy.intervalMs / 1000} ثوانٍ تقريبًا إلى ${p.config.displayName} لمدة تصل إلى ${policy.maxDurationMs / 60000} دقائق، وقد تُحتسب تكلفة، وقد تظهر في الكاميرا أشخاص أو معلومات حساسة. تتوقف عند إيقاف الكاميرا أو مغادرة الشاشة.") },
            confirmButton = { TextButton(onClick = { if (policy.start(p.config.id)) { vm.noteLiveConsent(p.config.id); liveOn = true }; confirmLive = false }) { Text("أوافق وابدأ") } },
            dismissButton = { TextButton(onClick = { confirmLive = false }) { Text("إلغاء") } })
        else confirmLive = false
    }
}
