package com.drak.ai.qa

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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

/** On-device Device Lab. Read-only checks and APK inspection; actual install remains an explicit Android Package Installer action. */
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
        var apkReport by remember { mutableStateOf<ApkCandidateReport?>(null) }
        var apkFile by remember { mutableStateOf<File?>(null) }
        var apkBusy by remember { mutableStateOf(false) }
        var apkMessage by remember { mutableStateOf<String?>(null) }
        val releaseUrl = remember { intent.getStringExtra("release_apk_url") }
        val releaseSha = remember { intent.getStringExtra("release_apk_sha256") }
        val releaseName = remember {
            (intent.getStringExtra("release_apk_name") ?: "DRAKAI-update.apk")
                .filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
                .take(80)
                .ifBlank { "DRAKAI-update.apk" }
        }
        val releaseTag = remember { intent.getStringExtra("release_tag") ?: "" }
        val scope = rememberCoroutineScope()
        val pickApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                apkBusy = true; apkReport = null; apkFile = null; apkMessage = "جارٍ فحص ملف APK…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) { copyAndValidateApk(uri) }
                    apkFile = result.first
                    apkReport = result.second
                    apkMessage = null
                    apkBusy = false
                }
            }
        }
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
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("فحص APK قبل التثبيت", style = MaterialTheme.typography.titleMedium)
                    Text("اختر ملف APK الذي نزّلته من GitHub. سيفحص DRAK الحزمة والتوافق والتوقيع وبصمة الشهادة وSHA-256. لا يثبت الملف تلقائيًا.", fontSize = 11.sp)
                    OutlinedButton(enabled = !apkBusy, onClick = { pickApk.launch(arrayOf("*/*")) }) {
                        Text(if (apkBusy) "جارٍ الفحص…" else "اختيار APK وفحصه")
                    }
                    if (!releaseUrl.isNullOrBlank() && !releaseSha.isNullOrBlank()) {
                        Button(enabled = !apkBusy, onClick = {
                            apkBusy = true; apkReport = null; apkFile = null
                            apkMessage = "جارٍ تنزيل الإصدار $releaseTag والتحقق من SHA-256…"
                            scope.launch {
                                try {
                                    val destination = File(cacheDir, "qa/$releaseName")
                                    val downloaded = withContext(Dispatchers.IO) {
                                        ReleaseApkDownloader().download(releaseUrl, releaseSha, destination)
                                    }
                                    val candidate = withContext(Dispatchers.IO) {
                                        ApkCandidateValidator(packageManager, expectedSha256 = releaseSha).validate(downloaded.file)
                                    }
                                    apkFile = downloaded.file
                                    apkReport = candidate
                                    apkMessage = if (candidate.canInstall) {
                                        "تم تنزيل الملف والتحقق من SHA-256. راجع بيانات APK قبل التثبيت."
                                    } else {
                                        "اكتمل التنزيل لكن فحص APK رفض الملف."
                                    }
                                } catch (e: Exception) {
                                    apkMessage = "فشل تجهيز التحديث: ${e.message?.take(180)}"
                                    apkFile = null; apkReport = null
                                } finally {
                                    apkBusy = false
                                }
                            }
                        }) { Text("تنزيل $releaseTag والتحقق تلقائيًا") }
                    } else {
                        Text("لا توجد بصمة SHA-256 ورابط APK موثوقان من بيانات الإصدار؛ استخدم الاختيار اليدوي للفحص.", fontSize = 11.sp)
                    }
                    apkMessage?.let { Text(it, fontSize = 12.sp) }
                    apkReport?.let { candidate ->
                        Text(candidate.summary(), fontSize = 11.sp)
                        if (candidate.canInstall && apkFile != null) {
                            Button(onClick = { handOffToAndroidInstaller(apkFile!!, candidate) { apkMessage = it } }) {
                                Text("فتح مثبّت Android بعد التحقق")
                            }
                        } else {
                            Text("لن يُفتح المثبّت لأن الفحص لم يجتز جميع الشروط.", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                        }
                    }
                }
            }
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

    private suspend fun copyAndValidateApk(uri: Uri): Pair<File?, ApkCandidateReport> {
        val dir = File(cacheDir, "qa").apply { mkdirs() }
        val out = File(dir, "candidate.apk")
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= ApkCandidateValidator.DEFAULT_MAX_BYTES) { "ملف APK أكبر من 250MB" }
                        output.write(buffer, 0, n)
                    }
                }
            } ?: throw IllegalStateException("تعذر فتح الملف المختار")
            val report = ApkCandidateValidator(packageManager).validate(out)
            out to report
        } catch (e: Exception) {
            out.delete()
            null to ApkCandidateReport(
                state = ApkValidationState.INVALID,
                fileName = "candidate.apk",
                bytes = 0,
                sha256 = null,
                packageName = null,
                versionName = null,
                versionCode = null,
                minSdk = null,
                debuggable = null,
                certificateSha256 = null,
                reasons = listOf(e.message?.take(180) ?: "تعذر نسخ الملف أو فحصه"),
            )
        }
    }

    private fun handOffToAndroidInstaller(file: File, report: ApkCandidateReport, onMessage: (String) -> Unit) {
        if (!report.canInstall || !file.isFile) {
            onMessage("يجب اجتياز فحص APK قبل فتح المثبّت.")
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            onMessage("اسمح لهذا التطبيق بالتثبيت من هذا المصدر في إعدادات Android، ثم ارجع واضغط التثبيت مرة أخرى.")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.photos", file)
        val install = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(install)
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
