package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import com.drak.ai.brain.BrainRelease
import com.drak.ai.brain.BrainEvalReportParser
import com.drak.ai.brain.GateResult

/**
 * DRAK LLM: the owner's private OpenAI-compatible server (HTTPS) that runs an open-weights model. When it is set up and enabled,
 * automatic chat uses ONLY it; company APIs stay optional meeting advisers unless the cloud-fallback switch is turned on.
 * A successful chat ping never approves the brain. Activation requires a persisted evaluation report and an exact live server-weight fingerprint match.
 */
@Composable
fun BrainCard(vm: MeetingViewModel) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val cfg = remember(tick) { vm.providers.brain() }
    val releases = remember(tick) { vm.brainRegistry.all() }
    val activeRelease = remember(tick) { vm.brainRegistry.active() }
    val testedWeights = vm.providers.verifiedDRAKWeightsSha256()
    val testedTokenizer = vm.providers.verifiedDRAKTokenizerSha256()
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
    var releaseTokenizerSha by remember { mutableStateOf("") }
    var releaseQuantization by remember { mutableStateOf("none") }
    var cloud by remember { mutableStateOf(vm.db.getSetting("brain.cloudFallback") == "1") }
    var evaluationVersion by remember { mutableStateOf("") }
    var importingEvaluation by remember { mutableStateOf(false) }
    val evaluationPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val targetVersion = evaluationVersion.trim()
            if (targetVersion.isBlank()) {
                msg = "اكتب إصدار المرشح أولًا."
            } else if (!releases.any { it.version == targetVersion }) {
                msg = "الإصدار غير مسجل كمرشح."
            } else {
                importingEvaluation = true
                scope.launch {
                    try {
                        val json = withContext(Dispatchers.IO) {
                            val stream = context.contentResolver.openInputStream(uri) ?: error("تعذر فتح ملف التقييم")
                            stream.use { input ->
                                val output = ByteArrayOutputStream()
                                val buffer = ByteArray(4096)
                                var total = 0
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    require(total <= 131_072) { "ملف التقييم أكبر من 128 KiB" }
                                    output.write(buffer, 0, count)
                                }
                                output.toString(Charsets.UTF_8.name())
                            }
                        }
                        val report = BrainEvalReportParser.parse(json)
                        vm.brainRegistry.attachEval(targetVersion, report)
                        msg = "تم ربط تقرير التقييم بالإصدار $targetVersion. لم يتم تفعيله بعد."
                    } catch (error: Exception) {
                        msg = "رفض تقرير التقييم: ${error.message?.take(160) ?: error.javaClass.simpleName}"
                    } finally {
                        importingEvaluation = false
                        tick++
                        vm.bump()
                    }
                }
            }
        }
    }
    val status = when {
        cfg == null -> "غير مهيأ — لا يوجد خادم DRAK LLM"
        cfg.lastStatus == "FAILED" -> "غير متاح: ${cfg.lastError?.take(80) ?: ""}"
        cfg.lastStatus != "OK" -> "مضبوط لكن لم يُختبر بعد"
        activeRelease == null -> "الخادم متصل، لكن لا يوجد إصدار أوزان DRAK معتمد؛ لن يُستخدم للعقل الأساسي"
        testedWeights == null -> "الإصدار معتمد محليًا، لكن يجب إعادة اختبار بصمة الخادم بعد فتح التطبيق"
        !activeRelease.weightsSha256.equals(testedWeights, ignoreCase = true) -> "بصمة أوزان الخادم لا تطابق الإصدار المعتمد؛ تم تعطيل العقل الأساسي"
        !activeRelease.tokenizerSha256.equals(testedTokenizer, ignoreCase = true) -> "بصمة tokenizer لا تطابق الإصدار المعتمد؛ تم تعطيل العقل الأساسي"
        else -> "الخادم متصل وإصدار DRAK ${activeRelease.version} وبصمتا الأوزان وtokenizer مطابقتان ✓"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("DRAK LLM — العقل الخاص", style = MaterialTheme.typography.titleMedium)
            Text("الحالة: $status", fontSize = 12.sp)
            Text("خادم خاص عبر HTTPS. توجد تجارب تدريب DRAK من الصفر، لكنها لم تجتز بعد تقييم قدرات المساعد. يلزم تسجيل بصمتي checkpoint وtokenizer، وإرفاق تقرير مراجعة بشرية مطابق، ثم اعتماد الإصدار. اختبار الاتصال وحده لا يفعّل العقل.", fontSize = 11.sp)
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
                OutlinedTextField(releaseTokenizerSha, { releaseTokenizerSha = it }, label = { Text("SHA-256 للـtokenizer.json (64 خانة hex)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(releaseQuantization, { releaseQuantization = it }, label = { Text("التكميم (none / int8 / …)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    val result = vm.brainRegistry.register(BrainRelease(
                        version = releaseVersion.trim(),
                        baseModel = releaseBase.trim(),
                        license = releaseLicense.trim(),
                        weightsSha256 = releaseSha.trim(),
                        tokenizerSha256 = releaseTokenizerSha.trim(),
                        quantization = releaseQuantization.trim().ifBlank { "none" },
                    ))
                    msg = result.fold({ "تم تسجيل الإصدار كمرشح فقط. يلزمه تقرير تقييم موثّق قبل التفعيل." }, { "تعذّر التسجيل: ${it.message?.take(120) ?: "بيانات غير صالحة"}" })
                    tick++
                }, enabled = releaseVersion.isNotBlank() && releaseBase.isNotBlank() && releaseLicense.isNotBlank() && releaseSha.isNotBlank() && releaseTokenizerSha.isNotBlank()) {
                    Text("تسجيل كمرشح غير نشط")
                }
            }
            Divider()
            Text("اعتماد إصدار DRAK", style = MaterialTheme.typography.titleSmall)
            Text("استورد تقرير drak-eval-v1 الصادر عن أداة التقييم. يجب أن تطابق بصمتا الأوزان والـtokenizer المرشح، مع بصمات مجموعة البيانات والأدلة وإثبات مراجعتين بشريتين مستقلتين.", fontSize = 11.sp)
            OutlinedTextField(evaluationVersion, { evaluationVersion = it }, label = { Text("إصدار المرشح المراد تقييمه") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !importingEvaluation && evaluationVersion.isNotBlank(), onClick = { evaluationPicker.launch(arrayOf("application/json", "text/json")) }) {
                    Text(if (importingEvaluation) "جارٍ الاستيراد…" else "استيراد تقرير التقييم JSON")
                }
                val selectedRelease = releases.firstOrNull { it.version == evaluationVersion.trim() }
                Button(enabled = selectedRelease?.eval != null && selectedRelease.status != com.drak.ai.brain.ReleaseStatus.ACTIVE, onClick = {
                    when (val gate = vm.brainRegistry.activate(evaluationVersion.trim())) {
                        GateResult.Pass -> msg = "تم اعتماد إصدار DRAK بعد اجتياز بوابة التقييم."
                        is GateResult.Fail -> msg = "لم يتم الاعتماد: " + gate.reasons.joinToString("؛ ")
                    }
                    tick++
                    vm.bump()
                }) { Text("تقييم البوابة واعتماد الإصدار") }
            }
            val selectedRelease = releases.firstOrNull { it.version == evaluationVersion.trim() }
            if (selectedRelease?.eval != null) {
                Text("تقرير موجود • الأوزان: ${selectedRelease.eval.weightsSha256.take(12)}… • tokenizer: ${selectedRelease.eval.tokenizerSha256.take(12)}… • ${selectedRelease.eval.evaluatorVersion}", fontSize = 10.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("السماح بمزودات الشركات كبديل للمحادثة الأساسية (يتطلب موافقتك)", Modifier.weight(1f), fontSize = 12.sp)
                Switch(cloud, { cloud = it; vm.db.setSetting("brain.cloudFallback", if (it) "1" else "0") })
            }
        }
    }
}
