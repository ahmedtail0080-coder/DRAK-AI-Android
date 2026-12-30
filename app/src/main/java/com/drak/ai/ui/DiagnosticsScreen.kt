package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.core.DrakApp
import com.drak.ai.diagnostics.DiagnosticsReport

/** Local diagnostics. The report contains no keys or content; copying it is the user's explicit action (nothing is uploaded). */
@Composable
fun DiagnosticsScreen(vm: MeetingViewModel, onOpenPlans: () -> Unit = {}) {
    val app = vm.getApplication<DrakApp>(); val clip = LocalClipboardManager.current
    var local by remember { mutableStateOf(0) }; var copied by remember { mutableStateOf(false) }
    var refreshedAt by remember { mutableStateOf<Long?>(null) }
    var createdPlanId by remember { mutableStateOf<Long?>(null) }
    var planError by remember { mutableStateOf<String?>(null) }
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
        if (app.crash.hasCrash()) Text("يوجد سجل انهيار محلي سابق (مُنقَّح).", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        Text(report, fontSize = 11.sp)
        Button(onClick = { clip.setText(AnnotatedString(report)); copied = true }) { Text(if (copied) "نُسخ" else "نسخ التقرير") }
        Button(onClick = { local++; refreshedAt = System.currentTimeMillis() }) { Text("تحديث التقرير") }
        refreshedAt?.let { Text("تم إنشاء التقرير من جديد الساعة " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(it)), fontSize = 11.sp) }
        val improvement = remember(local) {
            com.drak.ai.brain.ImprovementAdvisor.analyze(vm.db.recentTools(250), System.currentTimeMillis())
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("مراجعة الأداء والتطور الآمن", style = MaterialTheme.typography.titleMedium)
                Text(
                    "تحليل محلي لآخر 7 أيام من سجل الأدوات المنقّح: ${improvement.analyzedRuns} سجلًا، ${improvement.executedRuns} تنفيذًا، ${improvement.deniedRuns} رفض/تعطيل.",
                    fontSize = 11.sp,
                )
                if (improvement.findings.isEmpty()) {
                    Text("لا توجد حاليًا أدلة كافية على عطل متكرر أو نتيجة غير متحقق منها ضمن السجلات المتاحة.", fontSize = 11.sp)
                } else {
                    improvement.findings.forEach { f ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(f.tool, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 12.sp)
                            Text(
                                "سجلات: ${f.recordedRuns} • نُفّذ: ${f.executedRuns} • فشل: ${f.failedRuns} • مهلة: ${f.timeoutRuns} • غير متحقق: ${f.unverifiedRuns}",
                                fontSize = 10.sp,
                            )
                            Text(f.recommendation, fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
                Text(
                    "هذا تحليل واقتراح فقط: لا يشغّل أدوات ولا يعدّل ملفات أو إعدادات. اعتماد أي تغيير يتطلب عرض الفارق وموافقتك؛ التراجع يظل متاحًا عبر نقاط الحفظ.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        planError = null
                        runCatching {
                            val branch = "drak/self-review-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
                            val draft = com.drak.ai.brain.ImprovementPlanBuilder.build(
                                improvement,
                                vm.registry.enabledSpecs(),
                                branch,
                            )
                            val id = vm.db.plans.createPlan(
                                goal = draft.title + " • " + draft.branchName,
                                summary = draft.summary,
                                conversationId = null,
                                status = draft.status,
                                fallback = draft.fallback,
                                steps = draft.steps,
                                now = System.currentTimeMillis(),
                            )
                            val audited = vm.db.audit(
                                "agent-plan",
                                id.toString(),
                                "IMPROVEMENT_PLAN_PROPOSED",
                                "owner_review",
                                "PROPOSED",
                                "branch=${draft.branchName}; steps=${draft.steps.size}",
                            )
                            if (!audited) {
                                vm.db.plans.delete(id)
                                throw IllegalStateException("تعذّر تسجيل الخطة في سجل التدقيق؛ لم تُحفظ.")
                            }
                            createdPlanId = id
                        }.onFailure { planError = it.message ?: "تعذّر إنشاء الخطة" }
                    },
                ) { Text("إنشاء خطة تحسين للمراجعة") }
                planError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
                createdPlanId?.let { id ->
                    Text("أُنشئت خطة مراجعة محلية رقم #$id. لم يُنشأ فرع ولم تُرسل طلبات إلى GitHub.", fontSize = 11.sp)
                    OutlinedButton(onClick = onOpenPlans, modifier = Modifier.fillMaxWidth()) { Text("فتح خطة التحسين في خطط الوكيل") }
                }
            }
        }
        HorizontalDivider()
        val upd by vm.updateResult.collectAsState()
        val uri = LocalUriHandler.current
        val repoPage = com.drak.ai.update.UpdateChecker.releasesPage("ahmedtail0080-coder/DRAK-AI-Android")
        Button(enabled = !checking, onClick = { vm.checkUpdate() }) { Text(if (checking) "جارٍ التحقق…" else "التحقق من تحديث التطبيق") }
        if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("يتحقق فقط من وجود إصدار أحدث؛ لا يحمّل ولا يثبّت شيئًا (يحتاج إنترنت).", fontSize = 11.sp)
        when (val u = upd) {
            null -> {}
            is com.drak.ai.update.UpdateResult.Unavailable -> {
                Text("تعذّر التحقق: ${u.reason}", fontSize = 12.sp)
                Text("إن لم يُنشر إصدار رسمي بعد فهذا طبيعي: النسخ الجديدة تأتي من صفحة GitHub يدويًا ولا يُثبَّت شيء دون موافقتك.", fontSize = 11.sp)
                OutlinedButton(onClick = { runCatching { uri.openUri(repoPage) } }) { Text("فتح صفحة الإصدارات في المتصفح") }
            }
            is com.drak.ai.update.UpdateResult.Ok -> {
                Text(if (u.info.newer) "يوجد إصدار أحدث: ${u.info.tag}" else "أنت على أحدث إصدار منشور (${u.info.tag})", fontSize = 12.sp)
                if (u.info.newer) {
                    Text("لا يُثبَّت شيء تلقائيًا. افتح صفحة الإصدار في المتصفح، نزّل الـAPK وقارن SHA-256 ثم ثبّته يدويًا (يجب أن يكون موقّعًا بنفس مفتاح النسخة الحالية).", fontSize = 11.sp)
                    u.info.sha256?.let { Text("SHA-256 المذكور في نص الإصدار: $it", fontSize = 11.sp) } ?: Text("نص الإصدار لا يذكر SHA-256.", fontSize = 11.sp)
                    Text(u.info.pageUrl, fontSize = 11.sp)
                    OutlinedButton(onClick = { runCatching { uri.openUri(u.info.pageUrl) } }) { Text("فتح صفحة الإصدار") }
                    u.info.apkUrl?.let { a -> OutlinedButton(onClick = { runCatching { uri.openUri(a) } }) { Text("تنزيل ${u.info.apkName ?: "الـAPK"} (عبر المتصفح)") } }
                }
            }
        }
        OutlinedButton(enabled = app.crash.hasCrash(), onClick = { app.crash.clear(); local++ }) { Text("مسح سجل الانهيار") }
    }
}
