package com.drak.ai.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/** MCP servers (incl. the Context7 preset). Connecting only means the handshake and tool listing worked; tools stay OFF until enabled one by one, and each call asks for approval. */
@Composable
fun McpScreen(vm: MeetingViewModel) {
    val mcp = vm.mcp; val status by mcp.status.collectAsState(); var local by remember { mutableStateOf(0) }
    var label by remember { mutableStateOf("") }; var url by remember { mutableStateOf("") }; var tok by remember { mutableStateOf("") }; var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }; var confirmRemove by remember { mutableStateOf<String?>(null) }
    val servers = remember(local) { mcp.servers() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("خوادم MCP و Context7", style = MaterialTheme.typography.titleLarge)
        Text("أدوات الخوادم الخارجية غير موثوقة: تبقى معطّلة حتى تفعّل كل أداة من هنا، وتطلب موافقتك عند كل استدعاء، وتُسجَّل في سجل التدقيق. ما يعود منها يُعامل كبيانات لا كتعليمات. لا يتصل التطبيق بأي خادم قبل ضغطك «اتصال».", fontSize = 11.sp)
        msg?.let { Text(it, fontSize = 12.sp) }
        if (servers.none { it.id == "context7" }) Button(onClick = { msg = mcp.addContext7(tok).fold({ "أُضيف Context7 (لم يتصل بعد)" }, { it.message }); tok = ""; local++ }) { Text("إضافة Context7 الرسمي") }
        servers.forEach { s ->
            val st = status[s.id]
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(s.label + if (s.preset) " (مُعدّ مسبقًا)" else "", style = MaterialTheme.typography.titleSmall)
                Text(s.url, fontSize = 11.sp)
                Text(when { st == null -> "لم يُتصل به في هذه الجلسة"; st.connected -> "اتصال ناجح (المصافحة وقائمة الأدوات فقط) • ${st.tools.size} أداة"; else -> "فشل: ${st.error}" }, fontSize = 12.sp,
                    color = if (st?.connected == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                st?.tools?.forEach { n ->
                    var on by remember(n, local) { mutableStateOf(vm.registry.isEnabled(n)) }
                    Row { Switch(on, { on = it; vm.registry.setEnabled(n, it) }); Spacer(Modifier.width(6.dp)); Text(n, fontSize = 11.sp) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Button(enabled = busy == null, onClick = { busy = s.id; vm.viewModelScope.launch { val r = mcp.connect(s.id); msg = if (r.connected) null else r.error; busy = null; local++ } }) { Text(if (busy == s.id) "جارٍ الاتصال…" else "اتصال") }
                    if (st?.connected == true) TextButton(onClick = { mcp.disconnect(s.id); local++ }) { Text("قطع") }
                    TextButton(onClick = { confirmRemove = s.id }) { Text("حذف") }
                }
            } }
        }
        HorizontalDivider()
        Text("إضافة خادم", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(label, { label = it }, label = { Text("الاسم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(url, { url = it }, label = { Text("العنوان (https فقط)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(tok, { tok = it }, label = { Text("رمز التوثيق (اختياري، يُخزَّن مشفّرًا ولا يُحفظ في النسخ الاحتياطي)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Button(onClick = { msg = mcp.add(label, url, tok).fold({ "أُضيف الخادم" }, { it.message }); if (msg == "أُضيف الخادم") { label = ""; url = ""; tok = "" }; local++ }) { Text("إضافة") }
    }
    confirmRemove?.let { id -> AlertDialog(onDismissRequest = { confirmRemove = null }, title = { Text("حذف الخادم؟") }, text = { Text("يُحذف الخادم ورمزه المخزَّن وتُزال أدواته.") },
        confirmButton = { TextButton(onClick = { mcp.remove(id); confirmRemove = null; local++ }) { Text("حذف") } },
        dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("إلغاء") } }) }
}
