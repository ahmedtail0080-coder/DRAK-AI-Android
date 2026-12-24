package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.drak.ai.brain.BrainRelease

/**
 * DRAK LLM: the owner's private OpenAI-compatible server (HTTPS) that runs an open-weights model. When it is set up and enabled,
 * automatic chat uses ONLY it; company APIs stay optional meeting advisers unless the cloud-fallback switch is turned on.
 * The status text is only "connected" after a real test succeeded. No trained DRAK weights exist yet; the server runs whatever open model the owner loads.
 */
@Composable
fun BrainCard(vm: MeetingViewModel) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val cfg = remember(tick) { vm.providers.brain() }
    val releases = remember(tick) { vm.brainRegistry.all() }
    val activeRelease = remember(tick) { vm.brainRegistry.active() }
    var url by remember(cfg) { mutableStateOf(cfg?.baseUrl ?: "") }
    var model by remember(cfg) { mutableStateOf(cfg?.model ?: "") }
    var token by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var showReleaseRegistration by remember { mutableStateOf(false) }
    var releaseVersion by remember { mutableStateOf("") }
    var releaseBase by remember { mutableStateOf("drak-transformer-from-scratch") }
    var releaseLicense by remember { mutableStateOf("") }
    var releaseSha by remember { mutableStateOf("") }
    var releaseQuantization by remember { mutableStateOf("none") }
    var cloud by remember { mutableStateOf(vm.db.getSetting("brain.cloudFallback") == "1") }
    val status = when {
        cfg == null -> "غير مهيأ — لا يوجد خادم DRAK LLM"
        cfg.lastStatus == "FAILED" -> "غير متاح: ${cfg.lastError?.take(80) ?: ""}"
        cfg.lastStatus != "OK" -> "مضبوط لكن لم يُختبر بعد"
        activeRelease == null -> "الخادم متصل، لكن لا يوجد إصدار أوزان DRAK معتمد؛ لن يُستخدم للعقل الأساسي"
        else -> "الخادم متصل وإصدار DRAK ${activeRelease.version} معتمد ✓"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("DRAK LLM — العقل الخاص", style = MaterialTheme.typography.titleMedium)
            Text("الحالة: $status", fontSize = 12.sp)
            Text("خادم تستضيفه أنت عبر HTTPS. الاتصال وحده لا يكفي: يجب تسجيل بصمة الأوزان، وإرفاق تقرير تقييم مطابق، ثم اعتماد الإصدار. لن يتحول أي نموذج آخر على الخادم إلى عقل DRAK تلقائيًا.", fontSize = 11.sp)
            Text("الإصدار النشط: ${activeRelease?.let { "${it.version} • ${it.weightsSha256.take(12)}…" } ?: "لا يوجد"}", fontSize = 12.sp)
            if (releases.isNotEmpty()) Text("سجل الإصدارات: " + releases.joinToString(" | ") { "${it.version}: ${it.status.name}" }, fontSize = 10.sp)
            OutlinedTextField(url, { url = it }, label = { Text("عنوان الخادم https://…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(model, { model = it }, label = { Text("اسم النموذج على الخادم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text(if (cfg != null) "مفتاح الخادم (مطلوب أول مرة؛ اتركه فارغًا للإبقاء على المحفوظ)" else "مفتاح الخادم (مطلوب: 24 حرفًا/رقمًا على الأقل)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            msg?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { msg = vm.providers.configureBrain(url, model, token) ?: "تم الحفظ"; token = ""; tick++; vm.bump() }) { Text("حفظ") }
                OutlinedButton(enabled = cfg != null && !testing, onClick = {
                    testing = true; msg = "جارٍ الاختبار…"
                    scope.launch { msg = vm.providers.test(com.drak.ai.model.Ids.DRAK); testing = false; tick++; vm.bump() }
                }) { Text("اختبار الاتصال") }
                if (cfg != null) TextButton(onClick = { vm.providers.clearBrain(); tick++; msg = "أُزيل الخادم"; vm.bump() }) { Text("إزالة") }
            }
            OutlinedButton(onClick = { showReleaseRegistration = !showReleaseRegistration }) {
                Text(if (showReleaseRegistration) "إخفاء تسجيل الإصدار" else "＋ تسجيل إصدار أوزان مرشح")
            }
            if (showReleaseRegistration) {
                Text("سجّل بيانات بطاقة النموذج الناتجة من تدريب DRAK. لا تدخل بيانات تقديرية؛ أدخل بصمة الملف الفعلية ومرجع الترخيص.", fontSize = 11.sp)
                OutlinedTextField(releaseVersion, { releaseVersion = it }, label = { Text("إصدار DRAK (مثال 0.1.0)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(releaseBase, { releaseBase = it }, label = { Text("معمارية/أصل النموذج من بطاقة النموذج") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(releaseLicense, { releaseLicense = it }, label = { Text("الترخيص ومرجع إثباته") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(releaseSha, { releaseSha = it }, label = { Text("SHA-256 للأوزان (64 خانة hex)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(releaseQuantization, { releaseQuantization = it }, label = { Text("التكميم (none / int8 / …)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    val result = vm.brainRegistry.register(BrainRelease(
                        version = releaseVersion.trim(),
                        baseModel = releaseBase.trim(),
                        license = releaseLicense.trim(),
                        weightsSha256 = releaseSha.trim(),
                        quantization = releaseQuantization.trim().ifBlank { "none" },
                    ))
                    msg = result.fold({ "تم تسجيل الإصدار كمرشح فقط. يلزمه تقرير تقييم موثّق قبل التفعيل." }, { "تعذّر التسجيل: ${it.message?.take(120) ?: "بيانات غير صالحة"}" })
                    tick++
                }, enabled = releaseVersion.isNotBlank() && releaseBase.isNotBlank() && releaseLicense.isNotBlank() && releaseSha.isNotBlank()) {
                    Text("تسجيل كمرشح غير نشط")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("السماح بمزودات الشركات كبديل للمحادثة الأساسية (غير موصى به)", Modifier.weight(1f), fontSize = 12.sp)
                Switch(cloud, { cloud = it; vm.db.setSetting("brain.cloudFallback", if (it) "1" else "0") })
            }
        }
    }
}
