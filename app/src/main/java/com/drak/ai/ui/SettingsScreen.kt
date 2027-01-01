package com.drak.ai.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.core.AppContainer
import com.drak.ai.tools.SettingsShortcuts
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(c: AppContainer, onLiteChanged: (Boolean) -> Unit, onDone: () -> Unit) {
    val keys = c.keys
    var openai by remember { mutableStateOf(keys.openAiKey) }
    var anth by remember { mutableStateOf(keys.anthropicKey) }
    var gem by remember { mutableStateOf(keys.geminiKey) }
    var lite by remember { mutableStateOf(c.liteMode()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("إعدادات DRAK AI", style = MaterialTheme.typography.headlineSmall)
        Text("المفاتيح تُحفظ مشفّرة بمفتاح Android Keystore على هذا الجهاز فقط. اشتراك ChatGPT/Claude العادي لا يعمل كمفتاح API، والاستخدام مدفوع من حساب API.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(openai, { openai = it }, label = { Text("OpenAI API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(anth, { anth = it }, label = { Text("Anthropic API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(gem, { gem = it }, label = { Text("Google Gemini API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Text("معرّفات النماذج تُضبط من تبويب «النماذج».", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("الوضع الخفيف (بدون حركة مستمرة، أنسب لـ 2GB RAM)", Modifier.weight(1f))
            Switch(lite, { lite = it; c.setLiteMode(it); onLiteChanged(it) })
        }
        PersonaSettings(c)
        Button(onClick = {
            keys.openAiKey = openai; keys.anthropicKey = anth; keys.geminiKey = gem
            c.db.log("INFO", "settings", "settings saved")
            onDone()
        }, modifier = Modifier.fillMaxWidth()) { Text("حفظ") }

        Text("الواجهة الرئيسية للهاتف", style = MaterialTheme.typography.titleMedium)
        Text("DRAK يمكن أن يكون واجهة الهاتف الرئيسية، ويمكنك الرجوع لواجهة الهاتف الأصلية في أي وقت.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { SettingsShortcuts.open(c.app, "home") }) { Text("تغيير الواجهة الافتراضية") }
    }
}


/** Dahrooga controls: kill switch, humor level, honest voice status, explicit "remember my style" (a visible, deletable memory item). */
@Composable
fun PersonaSettings(c: com.drak.ai.core.AppContainer) {
    val on by c.persona.collectAsState()
    var humor by remember { mutableStateOf(com.drak.ai.ai.DahroogaPersona.Humor.of(c.db.getSetting("persona.humor"))) }
    var saved by remember { mutableStateOf<String?>(null) }
    val voice by c.speaker.voiceNote.collectAsState()
    HorizontalDivider()
    Text("دحروجة", style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("تفعيل شخصية دحروجة (إيقافها يرجّع واجهة DRAK Core العادية ويشيل أسلوب الشخصية)", Modifier.weight(1f))
        Switch(on, { c.setPersona(it) })
    }
    val gazeOn by c.gazeEnabled.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val camPerm = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) c.setGaze(true) else android.widget.Toast.makeText(ctx, "إذن الكاميرا مرفوض؛ التتبع لم يُفعَّل", android.widget.Toast.LENGTH_LONG).show()
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("خلّي عيون دحروجة تتابع مكان وجهي (اختياري)", Modifier.weight(1f))
        Switch(gazeOn, { want ->
            if (!want) c.setGaze(false)
            else if (!c.faceGaze.hasFrontCamera()) android.widget.Toast.makeText(ctx, "لا توجد كاميرا أمامية على هذا الجهاز", android.widget.Toast.LENGTH_LONG).show()
            else if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) c.setGaze(true)
            else camPerm.launch(android.Manifest.permission.CAMERA)
        })
    }
    Text("يستخدم الكاميرا الأمامية اختياريًا فقط عندما تكون دحروجة ظاهرة في الرئيسية أو المحادثة أو غرفة الاجتماع، بمعالجة محلية لموضع الوجه فقط: لا يتعرف على هويتك، ولا يحفظ صورًا، ولا يرسل شيئًا لأي مزود. يتوقف عند مغادرة هذه الشاشات أو خروج التطبيق للخلفية أو انشغال كاميرا الرؤية أو إيقاف الخيار. وضع Lite يخفض دقة التحليل إلى 160×120 ومعدلها إلى إطار واحد في الثانية لتقليل الحمل. دقته على الهاتف الحقيقي لم تُختبر بعد.", fontSize = 11.sp)
    Text("درجة المزاح", fontSize = 13.sp)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        com.drak.ai.ai.DahroogaPersona.Humor.values().forEach { h ->
            FilterChip(humor == h, { humor = h; c.db.setSetting("persona.humor", h.key) }, label = { Text(h.label) }, modifier = Modifier.padding(end = 6.dp))
        }
    }
    Text("الصوت: $voice", fontSize = 12.sp)
    val modelState by c.egyptianModelStore.state.collectAsState()
    val speaking by c.speaker.speaking.collectAsState()
    val modelBusy = modelState is com.drak.ai.voice.egyptian.EgyptianModelState.Checking ||
        modelState is com.drak.ai.voice.egyptian.EgyptianModelState.Downloading
    var confirmModelSetup by remember { mutableStateOf(false) }
    val modelStatusText = when (val state = modelState) {
        com.drak.ai.voice.egyptian.EgyptianModelState.Idle -> "نموذج الصوت المصري لم يُجهّز بعد."
        com.drak.ai.voice.egyptian.EgyptianModelState.Checking -> "جارٍ فحص نسخة بطاقة SD والنسخة الداخلية…"
        is com.drak.ai.voice.egyptian.EgyptianModelState.Downloading -> {
            val total = state.totalBytes?.takeIf { it > 0L }
            if (total != null) {
                val percent = (state.receivedBytes * 100L / total).coerceIn(0L, 100L)
                "جارٍ تجهيز نموذج الصوت: $percent% (${state.receivedBytes / 1024L} من ${total / 1024L} KB)"
            } else {
                "جارٍ تجهيز نموذج الصوت: ${state.receivedBytes / 1024L} KB"
            }
        }
        com.drak.ai.voice.egyptian.EgyptianModelState.Ready -> "نموذج الصوت موجود وتم التحقق من بصمة SHA-256."
        is com.drak.ai.voice.egyptian.EgyptianModelState.Failed -> "تعذّر تجهيز النموذج: ${state.reason}"
    }
    Text("النموذج العصبي المصري", style = MaterialTheme.typography.titleSmall)
    Text("هذا نموذج مرجعي تجريبي لاختبار مسار النطق؛ ليس مدرّبًا على تسجيلاتك ولا يُعد الصوت النهائي لدحروجة. حجمه نحو 27.3 ميجابايت. يحاول التطبيق استخدام نسخة بطاقة SD المختارة أولًا، ويحتفظ بنسخة داخلية للتشغيل. لن يبدأ تنزيل من الإنترنت إلا بعد موافقتك. يلزم أيضًا تثبيت eSpeak companion المنفصل والمتوافق في التوقيع حتى يعمل مسار النطق المصري.", fontSize = 11.sp)
    Text(modelStatusText, fontSize = 12.sp)
    Button(
        onClick = { confirmModelSetup = true },
        enabled = !modelBusy && !speaking,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (modelBusy) "جارٍ تجهيز النموذج…" else "تجهيز نموذج الصوت المصري") }
    OutlinedButton(
        onClick = { c.speaker.refresh(force = true) },
        enabled = !modelBusy && !speaking,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("إعادة فحص الصوت بعد تثبيت eSpeak") }
    if (confirmModelSetup) {
        AlertDialog(
            onDismissRequest = { confirmModelSetup = false },
            title = { Text("تجهيز نموذج الصوت المصري") },
            text = { Text("سيبحث التطبيق أولًا عن نسخة سليمة على بطاقة SD. إذا لم يجدها، قد ينزّل نحو 27.3 ميجابايت من مصدر النموذج المثبّت، ثم يتحقق من SHA-256 قبل استخدامه. هل توافق على التجهيز؟") },
            confirmButton = {
                TextButton(onClick = {
                    confirmModelSetup = false
                    c.appScope.launch {
                        try {
                            c.egyptianModelStore.ensureAvailable()
                            c.speaker.refresh(force = true)
                            android.widget.Toast.makeText(ctx, "تم تجهيز النموذج والتحقق منه. افحص حالة الصوت بالأعلى.", android.widget.Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(ctx, "فشل تجهيز النموذج: ${e.message?.take(140) ?: "خطأ غير معروف"}", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text("موافق، جهّز النموذج") }
            },
            dismissButton = {
                TextButton(onClick = { confirmModelSetup = false }) { Text("إلغاء") }
            },
        )
    }
    Text("دحروجة برنامج: لا تدّعي وعيًا ولا مشاعر، ولا تنفّذ شيئًا إلا عبر الأدوات والموافقات، وتقدر توقفها بكتابة «وقف دحروجة» أو من هنا.", fontSize = 11.sp)
    OutlinedButton(onClick = {
        c.db.addMemory("style", "أسلوب التعامل المفضّل: درجة المزاح ${humor.label}.")
        saved = "اتحفظ في «الذاكرة» وتقدر تعدّله أو تمسحه من هناك."
    }) { Text("احفظ تفضيلي في الذاكرة") }
    saved?.let { Text(it, fontSize = 12.sp) }
}
