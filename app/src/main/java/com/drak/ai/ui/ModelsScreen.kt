package com.drak.ai.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.ai.ProviderKind
import com.drak.ai.model.Ids
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ModelsScreen(vm: MeetingViewModel) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val infos = remember(tick) { vm.providers.list() }
    val msgs = remember { mutableStateMapOf<String, String>() }
    val picks = remember { mutableStateMapOf<String, List<String>>() }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }
    var showAdd by remember { mutableStateOf(false) }
    var fallback by remember { mutableStateOf(vm.db.getSetting("router.fallback") == "1") }
    val gemini = infos.firstOrNull { it.config.id == Ids.GEMINI }
    val arabicBridgeOn = vm.db.getSetting("brain.arabicBridge") == "1"

    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { BrainCard(vm) }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("عقل دحروجة العربي", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "استخدام Gemini 3.8 Flash للردود العربية والمصرية عبر الإنترنت كجسر مؤقت، مع بقاء DRAK LLM الخاص بالمشروع هدفًا مستقلًا يجري تطويره.",
                        fontSize = 12.sp,
                    )
                    Text(
                        "المزود: ${if (gemini?.hasKey == true) "مفتاح Google مضبوط" else "مفتاح Google غير مضبوط"} • النموذج: gemini-3.8-flash",
                        fontSize = 11.sp,
                        color = if (gemini?.hasKey == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                    Text(
                        "عند التفعيل، تُرسل رسالة المحادثة وسياق المشروع والذاكرة التي يضيفها التطبيق إلى Google لمعالجتها. قد تُحتسب رسوم استخدام API وفق حسابك. لا يتم الإرسال بمجرد فتح هذه الشاشة؛ يبدأ عند إرسال رسالة بعد التفعيل.",
                        fontSize = 11.sp,
                    )
                    if (arabicBridgeOn) {
                        Text("المسار العربي مفعّل. اختيار «تلقائي» في المحادثة سيقدّم Gemini على DRAK LLM.", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                        OutlinedButton(onClick = {
                            vm.db.setSetting("brain.arabicBridge", "0")
                            vm.db.setSetting("brain.cloudFallback", "0")
                            if (vm.db.getSetting("router.preferred") == Ids.GEMINI) vm.db.setSetting("router.preferred", "")
                            tick++
                        }, modifier = Modifier.fillMaxWidth()) { Text("إيقاف الجسر العربي والعودة إلى توجيه DRAK") }
                    } else {
                        Button(
                            enabled = gemini?.hasKey == true,
                            onClick = {
                                vm.providers.setEnabled(Ids.GEMINI, true)
                                vm.db.setSetting("router.preferred", Ids.GEMINI)
                                vm.db.setSetting("brain.cloudFallback", "1")
                                vm.db.setSetting("brain.arabicBridge", "1")
                                tick++
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("تفعيل Gemini 3.8 Flash لدحروجة") }
                        if (gemini?.hasKey != true) {
                            Text("أدخل Google Gemini API key من الإعدادات أولًا، ثم ارجع إلى هنا وفعّل الجسر.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        item {
            Text("إدارة النماذج", style = MaterialTheme.typography.titleLarge)
            Text("المفاتيح من الإعدادات. المزودات المدفوعة لا تُستخدم قبل إدخال مفتاحك وتفعيلها. لا يُرسل أي طلب دون أمر منك.", fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("السماح بمزود بديل عند فشل المزود المختار", Modifier.weight(1f), fontSize = 13.sp)
                Switch(fallback, { fallback = it; vm.db.setSetting("router.fallback", if (it) "1" else "0") })
            }
        }
        items(infos, key = { it.config.id }) { info ->
            val c = info.config
            var model by remember(c.id, c.model) { mutableStateOf(c.model) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Switch(c.enabled, { vm.providers.setEnabled(c.id, it); tick++ })
                    }
                    Text("النوع: ${info.kind.label} • المفتاح/العنوان: ${if (info.hasKey) "جاهز" else "غير مضبوط"}", fontSize = 12.sp)
                    Text(
                        "القدرات العامة للمزود: أدوات ${if (info.caps.tools) "✓" else "✗ (غير مفترضة)"} • صور ${if (info.caps.images) "✓" else "✗"} • " +
                            "صوت ${if (info.caps.audio) "✓" else "✗"} • بث تدريجي: غير منفّذ في التطبيق", fontSize = 11.sp,
                    )
                    Text(
                        when (c.lastStatus) {
                            "OK" -> "آخر اختبار: متصل ✓ ${c.lastOkAt?.let { fmt.format(Date(it)) } ?: ""}"
                            "FAILED" -> "آخر اختبار: فشل — ${c.lastError ?: ""}"
                            else -> "لم يُختبر الاتصال بعد"
                        }, fontSize = 11.sp,
                    )
                    OutlinedTextField(model, { model = it }, label = { Text("معرّف النموذج") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        Button(onClick = { vm.providers.setModel(c.id, model); tick++ }) { Text("حفظ النموذج") }
                        OutlinedButton(enabled = info.hasKey, onClick = {
                            msgs[c.id] = "جارٍ الاختبار…"
                            scope.launch { msgs[c.id] = vm.providers.test(c.id); tick++ }
                        }) { Text("اختبار الاتصال") }
                        OutlinedButton(enabled = info.hasKey, onClick = {
                            scope.launch { picks[c.id] = try { vm.providers.listModels(c.id) } catch (e: Exception) { msgs[c.id] = "تعذّر جلب القائمة: ${e.message?.take(100)}"; emptyList() } }
                        }) { Text("جلب النماذج") }
                        if (!info.builtIn) OutlinedButton(onClick = { vm.providers.remove(c.id); tick++ }) { Text("حذف") }
                    }
                    msgs[c.id]?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary) }
                    picks[c.id]?.takeIf { it.isNotEmpty() }?.let { ids ->
                        Text("اختر نموذجًا (${ids.size}):", fontSize = 11.sp)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ids.take(40).forEach { id -> AssistChip({ model = id }, { Text(id, fontSize = 10.sp) }) }
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = { showAdd = !showAdd }) { Text(if (showAdd) "إخفاء" else "＋ إضافة مزود متوافق مع OpenAI (خادم خاص/محلي)") }
            if (showAdd) AddCustom(vm) { tick++; showAdd = false }
        }
    }
}

@Composable
private fun AddCustom(vm: MeetingViewModel, done: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var model by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text("الاسم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(url, { url = it }, label = { Text("عنوان الخادم (https://… أو http://127.0.0.1:11434)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(model, { model = it }, label = { Text("معرّف النموذج") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(key, { key = it }, label = { Text("المفتاح (اختياري للخوادم المحلية)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Text("ملاحظة: HTTP غير المشفّر مسموح فقط لـ localhost و127.0.0.1 و10.0.2.2؛ باقي الخوادم عبر HTTPS. الأدوات غير مفترضة لهذه المزودات.", fontSize = 11.sp)
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        Button(onClick = { err = vm.providers.addCustom(name, url, model, key); if (err == null) done() }) { Text("إضافة") }
    }
}
