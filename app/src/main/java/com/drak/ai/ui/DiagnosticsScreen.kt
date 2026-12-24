package com.drak.ai.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.core.DrakApp
import com.drak.ai.diagnostics.DiagnosticsReport

/** Local diagnostics. The report contains no keys or content; copying it is the user's explicit action (nothing is uploaded). */
@Composable
fun DiagnosticsScreen(vm: MeetingViewModel) {
    val app = vm.getApplication<DrakApp>(); val clip = LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var local by remember { mutableStateOf(0) }; var copied by remember { mutableStateOf(false) }
    var refreshedAt by remember { mutableStateOf<Long?>(null) }
    val checking by vm.updateChecking.collectAsState()
    val report = remember(local) {
        val a = vm.db.verifyAudit(); val ps = vm.providers.list()
        val ver = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }
        DiagnosticsReport.build(DiagnosticsReport.Input(ver, android.os.Build.VERSION.SDK_INT, "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}", vm.db.readableDatabase.version,
            a.ok, "chain=${a.chain.ok} anchor=${a.anchor} degraded=${a.health.degraded}", ps.count { it.config.enabled }, ps.count { it.hasKey },
            vm.db.countRows("conversations"), vm.db.countRows("projects"), vm.db.countRows("files"), vm.db.countRows("meetings"), app.crash.read(), System.currentTimeMillis()))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("التشخيص", style = MaterialTheme.typography.titleLarge)
        Text("التقرير محلي ولا يحتوي مفاتيح ولا محتوى محادثات أو ملفات. لا يُرسل تلقائيًا؛ النسخ إجراء منك.", fontSize = 11.sp)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("مختبر DRAK على الجهاز", style = MaterialTheme.typography.titleMedium)
                Text("يفحص التطبيق على الهاتف المثبّت عليه، ويحدد هل التشغيل على محاكي أم جهاز حقيقي، وهل يطابق OPPO A3s/CPH1803. التقرير لا يرسل تلقائيًا.", fontSize = 11.sp)
                Button(onClick = { context.startActivity(Intent(context, com.drak.ai.qa.QaActivity::class.java)) }) {
                    Text("فتح DRAK Device Lab")
                }
            }
        }
        if (app.crash.hasCrash()) Text("يوجد سجل انهيار محلي سابق (مُنقَّح).", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        Text(report, fontSize = 11.sp)
        Button(onClick = { clip.setText(AnnotatedString(report)); copied = true }) { Text(if (copied) "نُسخ" else "نسخ التقرير") }
        Button(onClick = { local++; refreshedAt = System.currentTimeMillis() }) { Text("تحديث التقرير") }
        refreshedAt?.let { Text("تم إنشاء التقرير من جديد الساعة " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(it)), fontSize = 11.sp) }
        HorizontalDivider()
        val upd by vm.updateResult.collectAsState()
        Button(enabled = !checking, onClick = { vm.checkUpdate() }) { Text(if (checking) "جارٍ التحقق…" else "التحقق من تحديث التطبيق") }
        if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("يتحقق تلقائيًا مرة كل 24 ساعة عند فتح التطبيق إذا توفر الإنترنت، ويمكنك إعادة الفحص يدويًا. لا يُثبّت أي APK بصمت.", fontSize = 11.sp)
        when (val u = upd) {
            null -> {}
            is com.drak.ai.update.UpdateResult.Unavailable -> Text("تعذّر التحقق: ${u.reason}", fontSize = 12.sp)
            is com.drak.ai.update.UpdateResult.Ok -> {
                Text(if (u.info.newer) "يوجد إصدار أحدث: ${u.info.tag}" else "أنت على أحدث إصدار منشور (${u.info.tag})", fontSize = 12.sp)
                if (u.info.newer) {
                    Text("نزّل النسخة من GitHub، ثم افتح DRAK Device Lab واختر APK لفحص الحزمة والحد الأدنى والشهادة وSHA-256. بعد اجتياز الفحص، Android نفسه يطلب تأكيد التحديث.", fontSize = 11.sp)
                    Text("الملف: ${u.info.apkName ?: "لم يُنشر APK"}" + (u.info.apkSize?.let { " • ${it / 1024} KB" } ?: ""), fontSize = 11.sp)
                    u.info.sha256?.let { Text("SHA-256 المتوقع من بيانات GitHub/الإصدار: $it", fontSize = 11.sp) } ?: Text("لا توجد بصمة موثوقة منشورة؛ سيحسب Device Lab بصمة الملف لكن لا يمكنه مطابقتها بمصدر موثوق.", fontSize = 11.sp)
                    u.info.publishedAt?.let { Text("تاريخ النشر: $it", fontSize = 11.sp) }
                    Button(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u.info.pageUrl))) }
                    }) { Text("فتح صفحة الإصدار على GitHub") }
                    if (u.info.newer && !u.info.apkUrl.isNullOrBlank() && !u.info.sha256.isNullOrBlank()) {
                        Button(onClick = {
                            val handoff = Intent(context, com.drak.ai.qa.QaActivity::class.java).apply {
                                putExtra("release_apk_url", u.info.apkUrl)
                                putExtra("release_apk_sha256", u.info.sha256)
                                putExtra("release_apk_name", u.info.apkName)
                                putExtra("release_tag", u.info.tag)
                            }
                            context.startActivity(handoff)
                        }) { Text("تنزيل وفحص التحديث داخل DRAK Device Lab") }
                    } else if (u.info.newer) {
                        Text("التنزيل التلقائي غير متاح لعدم وجود رابط APK وبصمة موثوقة معًا.", fontSize = 11.sp)
                    }
                }
            }
        }
        OutlinedButton(enabled = app.crash.hasCrash(), onClick = { app.crash.clear(); local++ }) { Text("مسح سجل الانهيار") }
    }
}
