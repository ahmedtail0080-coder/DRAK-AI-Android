package com.drak.ai.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.data.AgentTask
import com.drak.ai.data.TaskStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TasksScreen(vm: MeetingViewModel) {
    val tick by vm.tick.collectAsState()
    val busy by vm.agent.busy.collectAsState()
    var local by remember { mutableStateOf(0) }
    val todos = remember(tick, local) { vm.db.listTasks(true, 30) }
    val runs = remember(tick, local, busy) { vm.db.listAgentTasks(40) }
    var open by remember { mutableStateOf<Long?>(null) }
    var newTodo by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }

    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text("المهام", style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newTodo, { newTodo = it }, label = { Text("مهمة جديدة") }, singleLine = true, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                Button(onClick = { if (newTodo.isNotBlank()) { vm.db.addTask(newTodo.trim(), null); newTodo = ""; local++ } }) { Text("إضافة") }
            }
        }
        items(todos, key = { "t" + it.id }) { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(t.done, { vm.db.setTaskDone(t.id, it); local++ })
                Text(t.title, fontSize = 14.sp)
            }
        }
        item { Text("سجل تنفيذ الوكيل", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp)) }
        if (runs.isEmpty()) item { Text("لم يُنفَّذ شيء بعد.", fontSize = 12.sp) }
        items(runs, key = { "r" + it.id }) { r -> RunCard(vm, r, fmt, open == r.id, { open = if (open == r.id) null else r.id }) { local++ } }
    }
}

@Composable
private fun RunCard(vm: MeetingViewModel, r: AgentTask, fmt: SimpleDateFormat, expanded: Boolean, toggle: () -> Unit, changed: () -> Unit) {
    val status = TaskStatus.values().firstOrNull { it.name == r.status }
    val retryable = status in listOf(TaskStatus.FAILED, TaskStatus.INTERRUPTED, TaskStatus.WAITING_NETWORK, TaskStatus.CANCELLED)
    Card(Modifier.fillMaxWidth().clickable { toggle() }) {
        Column(Modifier.padding(10.dp)) {
            Text(r.title, fontSize = 14.sp, maxLines = 2)
            Text("${status?.label ?: r.status} • ${r.mode} • ${fmt.format(Date(r.createdAt))}", fontSize = 11.sp)
            r.error?.let { Text("خطأ: $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
            if (expanded) {
                r.result?.let { Text("النتيجة: ${it.take(300)}", fontSize = 12.sp) }
                vm.db.taskEvents(r.id).forEach { Text("${fmt.format(Date(it.ts))} ${it.kind}: ${it.detail}", fontSize = 10.sp) }
            }
            Row {
                if (retryable) TextButton(onClick = { vm.ask(r.provider ?: "auto", r.title); changed() }) { Text("إعادة المحاولة") }
                TextButton(onClick = { vm.db.deleteAgentTask(r.id); changed() }) { Text("حذف") }
            }
        }
    }
}
