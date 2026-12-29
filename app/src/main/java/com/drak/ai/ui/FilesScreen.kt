
package com.drak.ai.ui
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.files.AudioFileRules
import com.drak.ai.files.FileSearch
import com.drak.ai.usage.CostCalculator

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.files.FileSearch

/** File Center: import → local text extraction (nothing leaves the phone) → search with snippets → optional, confirmed question to a provider. */
@Composable
fun FilesScreen(vm: MeetingViewModel) {
    val db = vm.db; val tick by vm.tick.collectAsState(); val answer by vm.fileAnswer.collectAsState(); val busy by vm.fileBusy.collectAsState()
    var local by remember { mutableStateOf(0) }
    var open by remember { mutableStateOf<Long?>(null) }; var query by remember { mutableStateOf("") }; var question by remember { mutableStateOf("") }
    var confirmAsk by remember { mutableStateOf<Long?>(null) }; var confirmDelete by remember { mutableStateOf<Long?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.importFile(u, null); local++ } }
    val pending by vm.pendingImage.collectAsState(); val imgAnswer by vm.imageAnswer.collectAsState()
    var imgQuestion by remember { mutableStateOf("") }; var confirmImage by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val imgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.loadImage(u) } }
    var photoFile by remember { mutableStateOf<java.io.File?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = photoFile; photoFile = null
        if (ok && f != null) vm.loadImage(androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".photos", f), deleteAfter = f) else f?.delete()
    }
    fun launchPhoto() {
        val f = java.io.File(java.io.File(ctx.cacheDir, "photos").also { it.mkdirs() }, "p_${System.nanoTime()}.jpg"); photoFile = f
        camera.launch(androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".photos", f))
    }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) launchPhoto() }
    val files = remember(tick, local) { db.files.list() }
    val providers = remember(tick) { vm.providers.list().filter { it.config.enabled && it.hasKey } }
    var providerIdx by remember { mutableStateOf(0) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AudioTranscriptionPanel(vm)

        Text("مركز الملفات", style = MaterialTheme.typography.titleLarge)
        Text("يُستخرج النص محليًا على الجهاز ويُحفظ النص فقط (لا يُحفظ الملف الأصلي). لا يُرسل شيء لأي مزود إلا بعد تأكيدك. محتوى الملف يُعامل كبيانات لا كتعليمات.", fontSize = 11.sp)
        Button(onClick = { picker.launch(arrayOf("text/*", "application/pdf", "application/json", "text/csv", "*/*")) }) { Text("إضافة ملف") }
        Text("المدعوم: TXT, MD, CSV, JSON, DOCX, XLSX (القيم المخزنة فقط), PDF نصّي (تقريبي؛ يدعم خرائط ToUnicode المتوافقة). ملفات PDF الممسوحة ضوئيًا والصوت لا تُحوَّل لنص هنا.", fontSize = 11.sp)
        HorizontalDivider()
        Text("تحليل صورة", style = MaterialTheme.typography.titleMedium)
        Text("اختر صورة أو التقط واحدة بالكاميرا (بإذنك وبتطبيق الكاميرا الخاص بالنظام، لا يوجد تصوير خفي). تُصغَّر الصورة وتُزال بيانات الموقع منها، ولا تُرسل إلا بعد تأكيدك.", fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Button(onClick = { imgPicker.launch(arrayOf("image/*")) }) { Text("اختيار صورة") }; Spacer(Modifier.width(6.dp))
            Button(onClick = {
                // Declaring CAMERA makes the system camera intent require it too, so ask first (user-initiated).
                if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) launchPhoto()
                else camPerm.launch(android.Manifest.permission.CAMERA)
            }) { Text("التقاط صورة") }
        }
        val visionProviders = providers.filter { it.caps.images }
        if (pending != null) {
            Text("صورة جاهزة (~${pending!!.base64.length * 3 / 4 / 1024} ك.ب بعد التصغير)", fontSize = 12.sp)
            if (visionProviders.isEmpty()) Text("لا يوجد مزود جاهز يدعم الصور (OpenAI أو Anthropic أو Gemini بمفتاح).", fontSize = 11.sp)
            else {
                OutlinedTextField(imgQuestion, { imgQuestion = it }, label = { Text("سؤالك عن الصورة") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                Row(Modifier.horizontalScroll(rememberScrollState())) { visionProviders.forEachIndexed { i, p -> FilterChip(providerIdx.coerceAtMost(visionProviders.size - 1) == i, { providerIdx = i }, label = { Text(p.config.displayName) }, modifier = Modifier.padding(end = 4.dp)) } }
                Button(enabled = !busy, onClick = { confirmImage = true }) { Text(if (busy) "جارٍ التحليل…" else "حلّل (يرسل الصورة للمزود)") }
            }
            TextButton(onClick = { vm.clearImage() }) { Text("إزالة الصورة") }
            imgAnswer?.let { Text("الإجابة (من ${it.providerId}):", fontSize = 11.sp); Text(it.text, fontSize = 12.sp) }
        }
        HorizontalDivider()
        if (files.isEmpty()) Text("لا توجد ملفات بعد.", fontSize = 12.sp)
        files.forEach { f ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(f.name, style = MaterialTheme.typography.titleSmall)
                    Text("${f.kind} • ${f.size / 1024} ك.ب • " + if (f.supported) "${f.parts.size} ${f.partLabel}" + (if (f.truncated) " • جزئي" else "") else "لم يُقرأ", fontSize = 11.sp)
                    f.note?.let { Text("ملاحظة: $it", fontSize = 11.sp, color = if (f.supported && !f.truncated) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error) }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        if (f.supported) TextButton(onClick = { open = if (open == f.id) null else f.id; query = ""; question = "" }) { Text(if (open == f.id) "إغلاق" else "فتح / بحث / سؤال") }
                        TextButton(onClick = { confirmDelete = f.id }) { Text("حذف") }
                    }
                    if (open == f.id) {
                        OutlinedTextField(query, { query = it }, label = { Text("بحث في الملف") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        if (query.isNotBlank()) {
                            val hits = FileSearch.find(f.parts, f.partLabel, query)
                            Text(if (hits.isEmpty()) "لا نتائج" else "${hits.size} نتيجة" + if (hits.size >= 50) " (أول 50)" else "", fontSize = 12.sp)
                            hits.forEach { Text("• ${it.partLabel} ${it.partIndex}: …${it.snippet}…", fontSize = 11.sp) }
                        } else Text(f.text.take(1500) + if (f.text.length > 1500) "\n…(المعروض أول 1500 حرف)" else "", fontSize = 11.sp)
                        HorizontalDivider()
                        if (providers.isEmpty()) Text("لا يوجد مزود جاهز للأسئلة (أضف مفتاحًا من الإعدادات).", fontSize = 11.sp)
                        else {
                            OutlinedTextField(question, { question = it }, label = { Text("اسأل عن الملف") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                providers.forEachIndexed { i, p -> FilterChip(providerIdx == i, { providerIdx = i }, label = { Text(p.config.displayName) }, modifier = Modifier.padding(end = 4.dp)) }
                            }
                            Button(enabled = !busy && question.isNotBlank(), onClick = { confirmAsk = f.id }) { Text(if (busy) "جارٍ السؤال…" else "اسأل (يرسل نصًا للمزود)") }
                        }
                        answer?.let { a ->
                            Text("الإجابة (أُرسل ${a.sentChars} من ${a.totalChars} حرفًا إلى ${a.providerId}):", fontSize = 11.sp)
                            Text(a.text, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
    if (confirmImage) {
        val vp = providers.filter { it.caps.images }; val p = vp.getOrNull(providerIdx.coerceAtMost(vp.size - 1))
        if (p != null) AlertDialog(onDismissRequest = { confirmImage = false }, title = { Text("إرسال الصورة إلى المزود؟") },
            text = { Text("ستُرسل الصورة (مصغّرة، بدون بيانات الموقع) مع سؤالك إلى ${p.config.displayName}. قد تُحتسب تكلفة، وقد تحتوي الصورة معلومات حساسة.") },
            confirmButton = { TextButton(onClick = { vm.askImage(imgQuestion, p.config.id); confirmImage = false }) { Text("أرسل") } },
            dismissButton = { TextButton(onClick = { confirmImage = false }) { Text("إلغاء") } })
        else confirmImage = false
    }
    confirmAsk?.let { id ->
        val f = files.firstOrNull { it.id == id }; val p = providers.getOrNull(providerIdx)
        if (f != null && p != null) AlertDialog(onDismissRequest = { confirmAsk = null },
            title = { Text("إرسال نص الملف إلى المزود؟") },
            text = { Text("سيُرسل إلى ${p.config.displayName} أول ${minOf(f.text.length, FILE_SEND_LIMIT)} حرفًا من «${f.name}» (من ${f.text.length}) مع سؤالك. قد تُحتسب تكلفة. لا تُرسل ملفات حساسة إن لم تثق بالمزود.") },
            confirmButton = { TextButton(onClick = { vm.askFile(id, question, p.config.id); confirmAsk = null }) { Text("أرسل") } },
            dismissButton = { TextButton(onClick = { confirmAsk = null }) { Text("إلغاء") } })
        else confirmAsk = null
    }
    confirmDelete?.let { id -> AlertDialog(onDismissRequest = { confirmDelete = null }, title = { Text("حذف الملف؟") }, text = { Text("يُحذف النص المستخرج من التطبيق.") },
        confirmButton = { TextButton(onClick = { db.files.delete(id); if (open == id) open = null; confirmDelete = null; local++ }) { Text("حذف") } },
        dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("إلغاء") } }) }
}

@Composable
private fun AudioTranscriptionPanel(vm: MeetingViewModel) {
    val context = LocalContext.current
    val pending by vm.pendingAudio.collectAsState()
    val busy by vm.audioBusy.collectAsState()
    val error by vm.audioError.collectAsState()
    val warning by vm.audioWarning.collectAsState()
    val overrideMessage by vm.audioBudgetOverrideMessage.collectAsState()
    val transcript by vm.audioTranscript.collectAsState()
    var confirmUpload by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspectAudio(uri, context.applicationContext)
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("تفريغ ملف صوتي", style = MaterialTheme.typography.titleMedium)
            Text("اختر ملفًا صوتيًا. سيُفحص الحجم والمدة على الجهاز أولًا، ولن يُرفع الملف إلا بعد موافقتك الصريحة.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { picker.launch(arrayOf("audio/*", "video/mp4")) }, enabled = !busy) { Text("اختيار ملف صوتي") }
            pending?.let { audio ->
                HorizontalDivider()
                Text(audio.fileName, style = MaterialTheme.typography.titleSmall)
                Text("المدة: ${AudioFileRules.formatDuration(audio.durationSeconds)} • الحجم: ${"%.2f".format(audio.sizeBytes / (1024.0 * 1024.0))} MB")
                val estimate = AudioFileRules.referenceEstimateMicroUsd(audio.durationSeconds)
                Text("التكلفة المرجعية التقريبية: ${CostCalculator.format(estimate ?: 0L, "USD")}. السعر المرجعي فقط وليس سعرًا مضمونًا أو فاتورة.", style = MaterialTheme.typography.bodySmall)
                Text("المزود: OpenAI • النموذج: ${AudioFileRules.MODEL}. عند الموافقة سيُرسل ملف الصوت نفسه إلى OpenAI لمعالجته. قبل الإرسال احفظ سعر الثانية ومصدره في قسم الاستخدام والتكلفة؛ لا يُرفع ملف بسعر مجهول. لا يُحفظ ملف الصوت أو التفريغ تلقائيًا.", style = MaterialTheme.typography.bodySmall)
                warning?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { confirmUpload = true }, enabled = !busy) { Text("مراجعة الموافقة والرفع") }
                    TextButton(onClick = { vm.clearAudio() }, enabled = !busy) { Text("إلغاء الملف") }
                }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("جارٍ تفريغ الصوت بعد موافقتك…")
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            transcript?.let { result ->
                HorizontalDivider()
                Text("النص المفرغ", style = MaterialTheme.typography.titleSmall)
                Text("${result.fileName} • ${AudioFileRules.formatDuration(result.durationSeconds)}")
                if (result.truncated) Text("تم اختصار النص إلى الحد المسموح به.", color = MaterialTheme.colorScheme.tertiary)
                SelectionContainer { Text(result.text, style = MaterialTheme.typography.bodyMedium) }
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("DRAK audio transcript", result.text))
                }) { Text("نسخ النص المفرغ") }
            }
        }
    }
    if (confirmUpload && pending != null) {
        AlertDialog(
            onDismissRequest = { confirmUpload = false },
            title = { Text("موافقة على إرسال ملف صوتي") },
            text = { Text("سيُرسل ملف ${pending!!.fileName} إلى OpenAI باستخدام ${AudioFileRules.MODEL}. المدة ${AudioFileRules.formatDuration(pending!!.durationSeconds)}، والتكلفة المرجعية ${CostCalculator.format(AudioFileRules.referenceEstimateMicroUsd(pending!!.durationSeconds) ?: 0L, "USD")}. هذا تقدير تقريبي فقط. لا يبدأ الإرسال إلا بعد ضغطك على موافقة الرفع.") },
            confirmButton = { TextButton(onClick = { confirmUpload = false; vm.transcribePendingAudio() }) { Text("أوافق وأرسل الملف") } },
            dismissButton = { TextButton(onClick = { confirmUpload = false }) { Text("إلغاء") } },
        )
    }
    if (overrideMessage != null) {
        AlertDialog(
            onDismissRequest = { vm.cancelAudioBudgetOverride() },
            title = { Text("تأكيد تجاوز/تكلفة غير مقدّرة") },
            text = { Text(overrideMessage!!) },
            confirmButton = { TextButton(onClick = { vm.confirmAudioBudgetOverride() }) { Text("أوافق على المتابعة") } },
            dismissButton = { TextButton(onClick = { vm.cancelAudioBudgetOverride() }) { Text("إلغاء") } },
        )
    }
}
