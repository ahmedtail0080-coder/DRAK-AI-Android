package com.drak.ai.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** SD-card memory: choose the folder (Android's folder picker), see state, save/restore encrypted snapshots. Nothing happens without a tap. */
@Composable
fun SdMemoryCard(vm: MeetingViewModel) {
    val sd = vm.container.sdMemory
    val ui by sd.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmRestore by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { sd.refresh(); sd.syncPending() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { u -> scope.launch(Dispatchers.IO) { sd.choose(u) } } }
    fun run(f: () -> Unit) { if (busy) return; busy = true; scope.launch { withContext(Dispatchers.IO) { f() }; busy = false; vm.bump() } }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("ذاكرة بطاقة SD", style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    !ui.configured -> "لم تختر مجلدًا على البطاقة؛ النسخ تُحفظ داخل التطبيق فقط."
                    ui.cardAvailable -> "المجلد متاح — المساحة الحرة ${ui.freeMb} ميغابايت"
                    else -> "المجلد/البطاقة غير متاحة الآن — تُحفظ النسخ داخل التطبيق وتُنقل عند عودتها"
                } + " • نسخ: ${ui.snapshots} • بانتظار النقل: ${ui.pending}", fontSize = 12.sp,
            )
            Text("النسخ مشفّرة بمفتاح محفوظ في الهاتف فقط (لا يُكتب على البطاقة). عند إعادة تثبيت التطبيق أو تغيير الهاتف لن تُقرأ؛ استخدم «نسخ احتياطي» العادي من تبويب الأمان للنقل.", fontSize = 11.sp)
            ui.lastMessage?.let { Text(it, fontSize = 12.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { pick.launch(null) }, enabled = !busy) { Text(if (ui.configured) "تغيير المجلد" else "اختيار مجلد SD") }
                Button(onClick = { run { sd.saveNow() } }, enabled = !busy) { Text("احفظ نسخة الآن") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { confirmRestore = true }, enabled = !busy && ui.snapshots > 0) { Text("استعادة آخر نسخة") }
                if (ui.configured) TextButton(onClick = { run { sd.forget() } }, enabled = !busy) { Text("إلغاء الربط") }
            }
        }
    }
    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false },
        title = { Text("استعادة آخر نسخة؟") },
        text = { Text("ستُستبدل بيانات التطبيق الحالية (المحادثات والاجتماعات والذاكرة) ببيانات النسخة. لا تُحذف النسخ نفسها.") },
        confirmButton = { TextButton({ confirmRestore = false; run { sd.restoreNow(); vm.agent.reload() } }) { Text("استعادة") } },
        dismissButton = { TextButton({ confirmRestore = false }) { Text("إلغاء") } },
    )
}
