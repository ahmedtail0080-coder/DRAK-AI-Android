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

/**
 * DRAK LLM: the owner's private OpenAI-compatible server (HTTPS) that runs an open-weights model. When it is set up and enabled,
 * automatic chat uses ONLY it; company APIs stay optional meeting advisers unless the cloud-fallback switch is turned on.
 * The status text is only "connected" after a real test succeeded. A successful HTTP round-trip is not model evaluation or approval.
 */
@Composable
fun BrainCard(vm: MeetingViewModel) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val cfg = remember(tick) { vm.providers.brain() }
    var url by remember(cfg) { mutableStateOf(cfg?.baseUrl ?: "") }
    var model by remember(cfg) { mutableStateOf(cfg?.model ?: "") }
    var token by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var cloud by remember { mutableStateOf(vm.db.getSetting("brain.cloudFallback") == "1") }
    val status = when {
        cfg == null -> "غير مهيأ — لا يوجد خادم DRAK LLM"
        cfg.lastStatus == "OK" -> "الاتصال نجح ✓ (الجودة والاعتماد غير مُثبتين)"
        cfg.lastStatus == "FAILED" -> "غير متاح: ${cfg.lastError?.take(80) ?: ""}"
        else -> "مضبوط لكن لم يُختبر بعد"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("DRAK LLM — العقل الخاص", style = MaterialTheme.typography.titleMedium)
            Text("الحالة: $status", fontSize = 12.sp)
            Text("خادم خاص عبر HTTPS. توجد تجارب تدريب DRAK من الصفر، لكنها لم تجتز بعد تقييم قدرات المساعد. اختبار الاتصال يثبت أن الخادم ردّ فقط؛ ولا يثبت أن الأوزان معتمدة أو أن الإجابات جيدة.", fontSize = 11.sp)
            OutlinedTextField(url, { url = it }, label = { Text("عنوان الخادم https://…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(model, { model = it }, label = { Text("اسم النموذج على الخادم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text(if (cfg != null) "مفتاح الخادم (اتركه فارغًا للإبقاء على المحفوظ)" else "مفتاح الخادم (اختياري)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            msg?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { msg = vm.providers.configureBrain(url, model, token) ?: "تم الحفظ"; token = ""; tick++; vm.bump() }) { Text("حفظ") }
                OutlinedButton(enabled = cfg != null && !testing, onClick = {
                    testing = true; msg = "جارٍ الاختبار…"
                    scope.launch { val d = vm.providers.diagnoseBrain(); msg = d.text + (d.answer?.let { "\nالإجابة: $it" } ?: ""); testing = false; tick++; vm.bump() }
                }) { Text("اختبار الاتصال") }
                if (cfg != null) TextButton(onClick = { vm.providers.clearBrain(); tick++; msg = "أُزيل الخادم"; vm.bump() }) { Text("إزالة") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("السماح بمزودات الشركات كبديل للمحادثة الأساسية (غير موصى به)", Modifier.weight(1f), fontSize = 12.sp)
                Switch(cloud, { cloud = it; vm.db.setSetting("brain.cloudFallback", if (it) "1" else "0") })
            }
        }
    }
}
