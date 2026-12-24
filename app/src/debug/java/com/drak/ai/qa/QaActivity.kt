package com.drak.ai.qa

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Debug-only QA screen: one button runs the checks, shows PASS/FAIL/BLOCKED/NOT_RUN, saves JSON+TXT+HTML locally; sharing needs an explicit tap. */
class QaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Surface(Modifier.fillMaxSize()) { Screen() } }
            }
        }
    }

    @Composable
    private fun Screen() {
        var report by remember { mutableStateOf<QaReport?>(null) }
        var running by remember { mutableStateOf(false) }
        var progress by remember { mutableIntStateOf(0) }
        var saved by remember { mutableStateOf<List<File>>(emptyList()) }
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("DRAK Device QA", style = MaterialTheme.typography.headlineSmall)
            Text("يفحص حالة التطبيق على هذا الجهاز دون قراءة محادثاتك أو ملفاتك أو صوتك أو صورك، ودون اتصال بأي مزوّد مدفوع. التقرير يبقى على الجهاز ولا يُرسل إلا إذا ضغطت «مشاركة».", fontSize = 12.sp)
            Button(enabled = !running, onClick = {
                running = true; progress = 0
                scope.launch {
                    val r = withContext(Dispatchers.Default) { QaRunner.run(this@QaActivity) { progress = it } }
                    saved = withContext(Dispatchers.IO) { save(r) }; report = r; running = false
                }
            }) { Text(if (running) "جارٍ الفحص… ($progress)" else "ابدأ الفحص") }
            report?.let { r ->
                Text("نجح ${r.count(QaStatus.PASS)} • فشل ${r.count(QaStatus.FAIL)} • محجوب ${r.count(QaStatus.BLOCKED)} • لم يُشغَّل ${r.count(QaStatus.NOT_RUN)}", fontSize = 14.sp)
                Text("commit ${r.commit} • ${r.device.model} • ${r.device.environment} • API ${r.device.sdk} • RAM ${r.device.ramMb}MB • OPPO A3s: ${r.device.matchesTarget ?: "غير معروف"}", fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { share(saved) }, enabled = saved.isNotEmpty()) { Text("مشاركة التقرير") }
                    Text("حُفظ في: ${saved.firstOrNull()?.parentFile?.name ?: "-"}", fontSize = 11.sp)
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(r.checks) { c ->
                        val col = when (c.status) { QaStatus.PASS -> Color(0xFF4CAF50); QaStatus.FAIL -> Color(0xFFFF5252); QaStatus.BLOCKED -> Color(0xFFFFB300); QaStatus.NOT_RUN -> Color(0xFF90A4AE) }
                        Column { Text("${c.status} • ${c.name}", color = col, fontSize = 13.sp); Text(c.detail + (c.fixHint?.let { " — $it" } ?: ""), fontSize = 11.sp) }
                    }
                }
            }
        }
    }

    private fun save(r: QaReport): List<File> {
        val dir = File(cacheDir, "qa").apply { mkdirs() }
        val stamp = r.generatedAt
        return listOf("json" to QaReportWriter.toJson(r), "txt" to QaReportWriter.toText(r), "html" to QaReportWriter.toHtml(r)).map { (ext, body) -> File(dir, "drak-qa-$stamp.$ext").also { it.writeText(body) } }
    }

    private fun share(files: List<File>) {
        val f = files.firstOrNull { it.extension == "txt" } ?: return
        val uri = FileProvider.getUriForFile(this, "$packageName.photos", f)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "مشاركة تقرير QA"))
    }
}
