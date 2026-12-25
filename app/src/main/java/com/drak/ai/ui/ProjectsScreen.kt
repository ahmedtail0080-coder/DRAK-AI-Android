package com.drak.ai.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.data.GLOBAL
import com.drak.ai.data.MemoryRepo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val pf = SimpleDateFormat("MM-dd HH:mm", Locale.US)

/** Project workspace: description, goals, tasks, history, checkpoints (restorable), summary, linked conversations and project-only memory. */
@Composable
fun ProjectsScreen(vm: MeetingViewModel, onOpenConversation: () -> Unit) {
    var openId by remember { mutableStateOf<Long?>(null) }
    if (openId == null) ProjectList(vm, onOpen = { openId = it }) else ProjectDetail(vm, openId!!, onBack = { openId = null }, onOpenConversation)
}

@Composable
private fun ProjectList(vm: MeetingViewModel, onOpen: (Long) -> Unit) {
    val db = vm.db; val tick by vm.tick.collectAsState()
    var local by remember { mutableStateOf(0) }
    var showArchived by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }; var desc by remember { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }
    val list = remember(tick, local, showArchived) { db.projects.list(showArchived) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("المشروعات", style = MaterialTheme.typography.titleLarge)
        Text("كل مشروع له محادثاته وذاكرته ومهامه وسجله، ولا تنتقل معلوماته إلى مشروع آخر.", fontSize = 11.sp)
        OutlinedTextField(name, { name = it }, label = { Text("اسم مشروع جديد") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(desc, { desc = it }, label = { Text("وصف (اختياري)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        Button(onClick = { if (name.isBlank()) err = "اسم المشروع مطلوب" else { val id = db.projects.create(name, desc); name = ""; desc = ""; err = null; local++; onOpen(id) } }) { Text("إنشاء مشروع") }
        FilterChip(showArchived, { showArchived = !showArchived }, label = { Text("إظهار المؤرشفة") })
        list.forEach { p ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    Text("${p.status} • آخر تحديث ${pf.format(Date(p.updatedAt))} • مهام ${db.projects.tasks(p.id).size}", fontSize = 11.sp)
                    TextButton(onClick = { onOpen(p.id) }) { Text("فتح") }
                }
            }
        }
        if (list.isEmpty()) Text("لا توجد مشروعات.")
    }
}

@Composable
private fun ProjectDetail(vm: MeetingViewModel, id: Long, onBack: () -> Unit, onOpenConversation: () -> Unit) {
    val db = vm.db; val tick by vm.tick.collectAsState(); val busy by vm.agent.busy.collectAsState()
    var local by remember { mutableStateOf(0) }
    val p = remember(tick, local) { db.projects.get(id) }
    if (p == null) { Text("المشروع غير موجود"); TextButton(onClick = onBack) { Text("رجوع") }; return }
    var desc by remember(p.id, local) { mutableStateOf(p.description) }
    var goals by remember(p.id, local) { mutableStateOf(p.goals) }
    var summary by remember(p.id, local) { mutableStateOf(p.summary) }
    var task by remember { mutableStateOf("") }; var cpLabel by remember { mutableStateOf("") }; var mem by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }; var restoreId by remember { mutableStateOf<Long?>(null) }; var clearMem by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val tasks = remember(tick, local) { db.projects.tasks(id) }
    val events = remember(tick, local) { db.projects.events(id, 15) }
    val cps = remember(tick, local) { db.projects.checkpoints(id) }
    val convs = remember(tick, local) { db.projects.conversations(id) }
    val memories = remember(tick, local) { db.memory.list(id) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = onBack) { Text("‹ المشروعات") }
        Text(p.name, style = MaterialTheme.typography.titleLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ACTIVE" to "نشط", "PAUSED" to "متوقف", "DONE" to "منتهٍ", "ARCHIVED" to "مؤرشف").forEach { (s, l) -> FilterChip(p.status == s, { db.projects.update(id, status = s); local++ }, label = { Text(l) }) }
        }
        OutlinedTextField(desc, { desc = it }, label = { Text("الوصف") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        OutlinedTextField(goals, { goals = it }, label = { Text("الأهداف") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        OutlinedTextField(summary, { summary = it }, label = { Text("الملخص (يُحدَّث يدويًا)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        Button(onClick = { db.projects.update(id, description = desc, goals = goals, summary = summary); note = "تم الحفظ"; local++ }) { Text("حفظ التعديلات") }
        note?.let { Text(it, fontSize = 12.sp) }

        HorizontalDivider(); Text("المهام", style = MaterialTheme.typography.titleMedium)
        tasks.forEach { t ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(t.status == "DONE", { db.projects.setTaskStatus(t.id, if (it) "DONE" else "TODO"); local++ })
                Text(t.title, Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { db.projects.deleteTask(t.id); local++ }) { Text("حذف") }
            }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(task, { task = it }, label = { Text("مهمة جديدة") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { if (task.isNotBlank()) { db.projects.addTask(id, task); task = ""; local++ } }) { Text("إضافة") }
        }

        HorizontalDivider(); Text("المحادثات المرتبطة", style = MaterialTheme.typography.titleMedium)
        Button(enabled = !busy, onClick = { vm.agent.newConversation(id); vm.bump(); onOpenConversation() }) { Text("＋ محادثة جديدة في هذا المشروع") }
        convs.forEach { c -> TextButton(enabled = !busy, onClick = { if (vm.agent.open(c.id)) { vm.bump(); onOpenConversation() } }) { Text(c.title + if (c.archived) " (مؤرشفة)" else "") } }

        HorizontalDivider(); Text("ذاكرة المشروع (لا تظهر لغيره)", style = MaterialTheme.typography.titleMedium)
        memories.forEach { m -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Text(m.content, Modifier.weight(1f), fontSize = 12.sp); TextButton(onClick = { db.memory.delete(m.id); local++ }) { Text("حذف") } } }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(mem, { mem = it }, label = { Text("معلومة للمشروع") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { val r = db.memory.add("fact", mem, id, "user"); note = if (r > 0) null else MemoryRepo.reason(r); if (r > 0) mem = ""; local++ }) { Text("حفظ") }
        }
        if (memories.isNotEmpty()) TextButton(onClick = { clearMem = true }) { Text("مسح ذاكرة هذا المشروع") }

        HorizontalDivider(); Text("نقاط الحفظ", style = MaterialTheme.typography.titleMedium)
        Text("تحفظ الاسم والوصف والأهداف والملخص وقائمة المهام. الاستعادة لا تمسّ المحادثات ولا الذاكرة، وتحفظ الحالة الحالية أولًا حتى يمكن التراجع.", fontSize = 11.sp)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(cpLabel, { cpLabel = it }, label = { Text("اسم نقطة الحفظ") }, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = { db.projects.checkpoint(id, cpLabel); cpLabel = ""; local++ }) { Text("حفظ") }
        }
        cps.forEach { c -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Text("${c.label} • ${pf.format(Date(c.ts))}", Modifier.weight(1f), fontSize = 12.sp); TextButton(onClick = { restoreId = c.id }) { Text("استعادة") } } }

        HorizontalDivider(); Text("سجل التغييرات", style = MaterialTheme.typography.titleMedium)
        events.forEach { e -> Text("${pf.format(Date(e.ts))} • ${e.kind} • ${e.detail}", fontSize = 11.sp) }
        HorizontalDivider()
        TextButton(onClick = { confirmDelete = true }) { Text("حذف المشروع", color = MaterialTheme.colorScheme.error) }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("حذف المشروع؟") },
        text = { Text("تُحذف مهامه وسجله ونقاط حفظه وذاكرته. المحادثات تبقى لكن تُفصل عنه.") },
        confirmButton = { TextButton(onClick = { db.projects.delete(id); vm.agent.refresh(); confirmDelete = false; onBack() }) { Text("حذف") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("تراجع") } })
    restoreId?.let { cid -> AlertDialog(onDismissRequest = { restoreId = null }, title = { Text("استعادة نقطة الحفظ؟") },
        text = { Text("ستُستبدل بيانات المشروع وقائمة مهامه. تُحفظ الحالة الحالية أولًا.") },
        confirmButton = { TextButton(onClick = { note = if (db.projects.restore(cid)) "تمت الاستعادة" else "تعذّرت الاستعادة"; restoreId = null; local++ }) { Text("استعادة") } },
        dismissButton = { TextButton(onClick = { restoreId = null }) { Text("تراجع") } }) }
    if (clearMem) AlertDialog(onDismissRequest = { clearMem = false }, title = { Text("مسح ذاكرة المشروع؟") },
        confirmButton = { TextButton(onClick = { db.memory.clear(id); clearMem = false; local++ }) { Text("مسح") } },
        dismissButton = { TextButton(onClick = { clearMem = false }) { Text("تراجع") } })
}
