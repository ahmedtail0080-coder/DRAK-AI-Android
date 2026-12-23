package com.drak.ai.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.data.GLOBAL
import com.drak.ai.data.MemoryEntry
import com.drak.ai.data.MemoryRepo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val mf = SimpleDateFormat("yyyy-MM-dd", Locale.US)

/** What DRAK remembers: scoped (global / per project), editable, expirable, with conflicts shown (never silently resolved), a blocklist and a global off switch. */
@Composable
fun MemoryScreen(vm: MeetingViewModel) {
    val db = vm.db; val repo = db.memory
    val tick by vm.tick.collectAsState()
    var local by remember { mutableStateOf(0) }
    var scope by remember { mutableStateOf<Long?>(null) }          // null = all, GLOBAL, or project id
    var enabled by remember(local) { mutableStateOf(repo.enabled) }
    val projects = remember(tick, local) { db.projects.list(true) }
    val items = remember(tick, local, scope) { repo.list(scope) }
    val conflicts = remember(tick, local) { repo.conflicts() }
    val blocks = remember(tick, local) { repo.blocks() }
    var newText by remember { mutableStateOf("") }; var topic by remember { mutableStateOf("") }; var days by remember { mutableStateOf("") }; var blockText by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<MemoryEntry?>(null) }; var editText by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) msg = try { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(repo.exportJson(scope).toByteArray()) }; "تم التصدير (بدون مفاتيح)" } catch (e: Exception) { "فشل التصدير: ${e.message?.take(80)}" }
    }
    fun scopeName(id: Long?) = if (id == null) "عام" else projects.firstOrNull { it.id == id }?.name ?: "مشروع"
    val target = if (scope == null || scope == GLOBAL) null else scope

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SdMemoryCard(vm)
        LessonsCard(vm)
        Text("ما يتذكره DRAK", style = MaterialTheme.typography.titleLarge)
        Text("لا يُحفظ شيء تلقائيًا كحقيقة دائمة. كلمات المرور والمفاتيح وأرقام البطاقات لا تُحفظ. تتبع الذاكرة نطاقها: العام يراه الكل، وذاكرة المشروع تراها محادثات ذلك المشروع فقط.", fontSize = 11.sp)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(enabled, { repo.enabled = it; enabled = it; vm.bump() }); Spacer(Modifier.width(8.dp)); Text(if (enabled) "الذاكرة مفعّلة" else "الذاكرة معطّلة (لا حفظ ولا استخدام)")
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(scope == null, { scope = null }, label = { Text("الكل") }); FilterChip(scope == GLOBAL, { scope = GLOBAL }, label = { Text("عام") })
            projects.forEach { p -> FilterChip(scope == p.id, { scope = p.id }, label = { Text(p.name.take(14)) }) }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(newText, { newText = it }, label = { Text("إضافة معلومة إلى: ${scopeName(target)}") }, modifier = Modifier.weight(1f), maxLines = 2)
            Spacer(Modifier.width(6.dp))
            Button(onClick = {
                val exp = days.toLongOrNull()?.let { System.currentTimeMillis() + it * 86_400_000L }
                val r = repo.add("fact", newText, target, "user", topic.ifBlank { null }, exp)
                msg = if (r > 0) null else MemoryRepo.reason(r); if (r > 0) { newText = ""; topic = ""; days = "" }; local++
            }) { Text("حفظ") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(topic, { topic = it }, label = { Text("الموضوع (لكشف التعارض)") }, singleLine = true, modifier = Modifier.weight(2f))
            OutlinedTextField(days, { days = it.filter(Char::isDigit) }, label = { Text("ينتهي بعد (أيام)") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        msg?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
        if (conflicts.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(8.dp)) {
                    Text("تعارض بين معلومات (لم يُحسم تلقائيًا):", fontSize = 12.sp)
                    conflicts.forEach { g -> g.forEach { Text("• [${it.topic}] ${it.content} — ${it.source ?: "؟"} ${mf.format(Date(it.createdAt))} (${scopeName(it.projectId)})", fontSize = 11.sp) } }
                }
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(items, key = { it.id }) { m ->
                val expired = m.expiresAt != null && m.expiresAt <= System.currentTimeMillis()
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text(m.content, fontSize = 14.sp)
                        Text("${scopeName(m.projectId)} • ${m.source ?: "—"} • ${mf.format(Date(m.createdAt))}" + (m.topic?.let { " • $it" } ?: "") +
                            (m.expiresAt?.let { " • ${if (expired) "منتهية" else "تنتهي"} ${mf.format(Date(it))}" } ?: ""), fontSize = 10.sp)
                        Row {
                            TextButton(onClick = { editing = m; editText = m.content }) { Text("تعديل") }
                            TextButton(onClick = { repo.delete(m.id); local++ }) { Text("حذف") }
                        }
                    }
                }
            }
            if (items.isEmpty()) item { Text("لا توجد عناصر في هذا النطاق.") }
        }
        Text("ما لا يُحفظ أبدًا (نص يتضمن أيًّا منها يُرفض):", fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            blocks.forEach { (id, pat) -> AssistChip({ repo.removeBlock(id); local++ }, { Text("✕ $pat") }) }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(blockText, { blockText = it }, label = { Text("إضافة نمط ممنوع") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { repo.addBlock(blockText); blockText = ""; local++ }) { Text("منع") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { export.launch("drak-memory.json") }) { Text("تصدير هذا النطاق") }
            TextButton(onClick = { repo.purgeExpired(); local++ }) { Text("حذف المنتهية") }
            if (items.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("مسح هذا النطاق") }
        }
    }
    editing?.let { m ->
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("تعديل") },
            text = { OutlinedTextField(editText, { editText = it }) },
            confirmButton = { TextButton(onClick = { msg = if (repo.update(m.id, editText)) null else "لا يمكن حفظ هذا النص (فارغ/ممنوع/يبدو سرًّا)"; editing = null; local++ }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("إلغاء") } })
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("مسح ${if (scope == null) "كل الذاكرة" else "ذاكرة: " + scopeName(target)}؟") },
        confirmButton = { TextButton(onClick = { repo.clear(scope); confirmClear = false; local++ }) { Text("مسح") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("إلغاء") } })
}
