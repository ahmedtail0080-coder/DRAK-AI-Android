package com.drak.ai.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.data.Conversation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val convFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

/** Multiple conversations: search, open (continue from last message), rename, archive, delete (confirmed), attach to a project, summarise. Paged. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(vm: MeetingViewModel, onOpened: () -> Unit) {
    val db = vm.db
    val tick by vm.tick.collectAsState()
    val busy by vm.agent.busy.collectAsState()
    val current by vm.agent.conversationId.collectAsState()
    var query by remember { mutableStateOf("") }
    var archived by remember { mutableStateOf(false) }
    var pages by remember { mutableStateOf(1) }
    var local by remember { mutableStateOf(0) }
    var rename by remember { mutableStateOf<Conversation?>(null) }
    var renameText by remember { mutableStateOf("") }
    var delete by remember { mutableStateOf<Conversation?>(null) }
    var attach by remember { mutableStateOf<Conversation?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    val notice by vm.notice.collectAsState()
    val list = remember(tick, local, query, archived, pages) { db.conversations.list(archived, query.ifBlank { null }, null, pages * 20, 0) }
    val projects = remember(tick, local) { db.projects.list(true).associateBy { it.id } }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("المحادثات", style = MaterialTheme.typography.titleLarge)
        Text("كل محادثة معزولة: لا ينتقل محتواها إلى محادثة أخرى. المحادثة المرتبطة بمشروع ترى ذاكرة ذلك المشروع فقط.", fontSize = 11.sp)
        OutlinedTextField(query, { query = it; pages = 1 }, label = { Text("بحث في العناوين والرسائل") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(!archived, { archived = false; pages = 1 }, label = { Text("النشطة") })
            FilterChip(archived, { archived = true; pages = 1 }, label = { Text("المؤرشفة") })
            Spacer(Modifier.weight(1f))
            Button(enabled = !busy, onClick = { vm.agent.newConversation(); vm.bump(); onOpened() }) { Text("＋ محادثة جديدة") }
        }
        (msg ?: notice)?.let { Text(it, fontSize = 12.sp) }
        if (busy) Text("هناك طلب قيد التنفيذ: لا يمكن تبديل المحادثة الآن.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { c ->
                val n = remember(c.id, local, tick) { db.conversations.count(c.id) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text((if (c.id == current) "● " else "") + c.title, style = MaterialTheme.typography.titleSmall)
                        Text("${convFmt.format(Date(c.updatedAt))} • $n رسالة" + (c.projectId?.let { " • مشروع: ${projects[it]?.name ?: "؟"}" } ?: ""), fontSize = 11.sp)
                        c.summary?.takeIf { it.isNotBlank() }?.let { Text("الملخص: ${it.take(160)}", fontSize = 11.sp) }
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton(enabled = !busy, onClick = { if (vm.agent.open(c.id)) { vm.bump(); onOpened() } else msg = "تعذّر فتح المحادثة" }) { Text("فتح") }
                            TextButton(onClick = { rename = c; renameText = c.title }) { Text("إعادة تسمية") }
                            TextButton(onClick = { attach = c }) { Text("مشروع") }
                            TextButton(onClick = { vm.summarizeConversation(c.id) }) { Text("تلخيص") }
                            TextButton(enabled = !(busy && c.id == current), onClick = { db.conversations.setArchived(c.id, !c.archived); vm.agent.refresh(); local++ }) { Text(if (c.archived) "إلغاء الأرشفة" else "أرشفة") }
                            TextButton(enabled = !(busy && c.id == current), onClick = { delete = c }) { Text("حذف") }
                        }
                    }
                }
            }
            if (list.isEmpty()) item { Text("لا توجد محادثات.") }
            if (list.size >= pages * 20) item { TextButton(onClick = { pages++ }) { Text("عرض المزيد") } }
        }
    }
    rename?.let { c ->
        AlertDialog(onDismissRequest = { rename = null }, title = { Text("إعادة تسمية") },
            text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { db.conversations.rename(c.id, renameText); rename = null; local++; vm.bump() }) { Text("حفظ") } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("إلغاء") } })
    }
    delete?.let { c ->
        AlertDialog(onDismissRequest = { delete = null }, title = { Text("حذف المحادثة؟") }, text = { Text("«${c.title}» ورسائلها تُحذف نهائيًا.") },
            confirmButton = { TextButton(onClick = {
                db.conversations.delete(c.id); delete = null; local++
                if (c.id == current) vm.agent.refresh(); vm.bump()
            }) { Text("حذف") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("تراجع") } })
    }
    attach?.let { c ->
        AlertDialog(onDismissRequest = { attach = null }, title = { Text("ربط بمشروع") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { db.conversations.setProject(c.id, null); attach = null; vm.agent.refresh(); local++ }) { Text("بدون مشروع (فصل)") }
                projects.values.filter { it.status != "ARCHIVED" }.forEach { p ->
                    TextButton(onClick = { db.conversations.setProject(c.id, p.id); attach = null; vm.agent.refresh(); local++ }) { Text(p.name) }
                }
            } },
            confirmButton = {}, dismissButton = { TextButton(onClick = { attach = null }) { Text("إغلاق") } })
    }
}
