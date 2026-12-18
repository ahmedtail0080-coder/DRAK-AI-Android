package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.security.PermState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SecurityScreen(vm: MeetingViewModel, onRequestMic: () -> Unit, onOpenAppSettings: () -> Unit, onBackup: () -> Unit, onRestore: () -> Unit) {
    val tick by vm.tick.collectAsState()
    val notice by vm.notice.collectAsState()
    var local by remember { mutableStateOf(0) }
    var confirmKeys by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }
    val retention = remember(local, tick) { vm.db.getSetting("retention.days") ?: "30" }
    val tools = remember(local, tick) { vm.db.recentTools(15) }
    val events = remember(local, tick) { vm.db.recentEvents(15) }
    val memoryCount = remember(local, tick) { vm.db.listMemories(100000).size }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("مركز الأمان", style = MaterialTheme.typography.titleLarge)

        Text("الصلاحيات", style = MaterialTheme.typography.titleMedium)
        vm.permissions.all.forEach { p ->
            val st = vm.permissions.state(p)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text("${p.name}: " + when (st) { PermState.GRANTED -> "ممنوحة"; PermState.DENIED -> "غير ممنوحة"; PermState.NORMAL_AUTO -> "تلقائية عند التثبيت"; PermState.INFO -> "—" }, fontSize = 14.sp)
                    Text("الغرض: ${p.purpose}", fontSize = 12.sp)
                    Text("السبب: ${p.reason}", fontSize = 12.sp)
                    Text("التفعيل: ${p.enableHow} • الإلغاء: ${p.revokeHow}", fontSize = 11.sp)
                    if (st == PermState.DENIED) TextButton(onClick = onRequestMic) { Text("منح") }
                    if (st == PermState.GRANTED && p.id == "mic") TextButton(onClick = onOpenAppSettings) { Text("إلغاء من إعدادات النظام") }
                }
            }
        }
        Text("الشاشة الرئيسية: " + if (vm.permissions.isDefaultLauncher()) "DRAK AI هو الافتراضي حاليًا (اختيار محفوظ في النظام)" else "ليست DRAK AI (الوضع الطبيعي)", fontSize = 13.sp)
        var homeRole by remember(local) { mutableStateOf(vm.permissions.homeRoleEnabled()) }
        val ctxHome = androidx.compose.ui.platform.LocalContext.current
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(homeRole, { vm.permissions.setHomeRole(it); homeRole = it; local++ }); Spacer(Modifier.width(6.dp))
            Text("السماح باختيار DRAK AI كشاشة رئيسية (اختياري، متوقف افتراضيًا)", fontSize = 12.sp)
        }
        if (homeRole) TextButton(onClick = { try { ctxHome.startActivity(vm.permissions.homeSettingsIntent()) } catch (e: Exception) { } }) { Text("فتح إعدادات الشاشة الرئيسية في النظام") }
        if (vm.permissions.isDefaultLauncher()) Text("إن كان هاتفك يعود إلى DRAK AI عند الخروج من التطبيقات فهذا بسبب اختيار محفوظ في Android: غيّره من إعدادات النظام ← التطبيقات ← التطبيقات الافتراضية ← تطبيق الشاشة الرئيسية. تحديث التطبيق لا يغيّره تلقائيًا.", fontSize = 11.sp)
        Text("الميكروفون: لا يعمل إلا أثناء ضغطك على 🎤، ولا يوجد استماع في الخلفية.", fontSize = 12.sp)
        Text("مشاركة الشاشة: غير مفعّلة (الميزة لم تُنفَّذ بعد).", fontSize = 12.sp)

        Text("المفاتيح", style = MaterialTheme.typography.titleMedium)
        Text("OpenAI: ${if (vm.keys.hasOpenAi) "محفوظ (مشفّر)" else "غير موجود"} • Anthropic: ${if (vm.keys.hasAnthropic) "محفوظ (مشفّر)" else "غير موجود"}", fontSize = 13.sp)
        Text("تحذير: مفاتيح API داخل تطبيق على الهاتف ليست محصّنة بالكامل؛ من يخترق الجهاز قد يستخرجها. استخدم مفاتيح بحد إنفاق، وألغِها من لوحة المزوّد عند الشك.", fontSize = 11.sp)
        OutlinedButton(onClick = { confirmKeys = true }) { Text("حذف كل المفاتيح") }

        Text("البيانات", style = MaterialTheme.typography.titleMedium)
        Text("عناصر الذاكرة: $memoryCount", fontSize = 13.sp)
        Text("الاحتفاظ بالسجلات (أيام):", fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("7", "30", "90", "0").forEach { d ->
                FilterChip(retention == d, { vm.db.setSetting("retention.days", d); vm.db.purgeLogs(d.toInt()); local++ }, label = { Text(if (d == "0") "دائم" else d) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onBackup) { Text("نسخ احتياطي") }
            OutlinedButton(onClick = onRestore) { Text("استعادة") }
        }
        Text("النسخة الاحتياطية لا تحتوي على مفاتيح API، وتُفحص سلامتها (SHA-256) قبل الاستعادة.", fontSize = 11.sp)
        notice?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }

        Text("سجل التدقيق (سلسلة SHA-256)", style = MaterialTheme.typography.titleMedium)
        var report by remember { mutableStateOf<com.drak.ai.security.AuditReport?>(null) }
        val health by vm.db.auditHealth.collectAsState()
        if (health.degraded) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.padding(10.dp)) {
                Text("⚠ سجل التدقيق متعطّل (AUDIT_DEGRADED): أحداث مفقودة ${health.lostEvents}" + if (health.anchorStale) " • النقطة المرجعية غير محدّثة" else "", fontSize = 13.sp)
                health.lastError?.let { Text(it, fontSize = 11.sp) }
                Text("الأدوات الحساسة لا تُنفَّذ بينما التسجيل متعطّل.", fontSize = 11.sp)
                TextButton(onClick = { vm.db.acknowledgeAuditDegraded() }) { Text("تم الاطلاع") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { report = vm.db.verifyAudit() }) { Text("فحص السلامة") }
            OutlinedButton(onClick = { vm.db.resetAuditAnchor(); report = vm.db.verifyAudit() }) { Text("إعادة إنشاء النقطة المرجعية") }
        }
        report?.let { r ->
            Text(if (r.chain.ok) "السلسلة سليمة (${r.chain.checked} سجل)" else "السلسلة: تلاعب — ${r.chain.reason}", fontSize = 13.sp)
            Text("النقطة المرجعية (HMAC في Keystore): ${r.anchor.label}", fontSize = 13.sp)
        }
        Text("النقطة المرجعية خارج قاعدة البيانات ومحمية بمفتاح Keystore غير قابل للتصدير، فتعديل ملف SQLite وحده يُكتشف. لا تحمي من جهاز مخترق بالكامل، ولا من استعادة قاعدة قديمة مع نقطة قديمة. «إعادة الإنشاء» تقبل الوضع الحالي كأساس جديد وتُسجَّل في السجل.", fontSize = 11.sp)
        Text("سجل الأدوات", style = MaterialTheme.typography.titleMedium)
        if (tools.isEmpty()) Text("—", fontSize = 12.sp)
        tools.forEach { Text("${fmt.format(Date(it.ts))} ${it.tool} → ${it.status}", fontSize = 11.sp) }
        Text("سجل الأحداث والأخطاء", style = MaterialTheme.typography.titleMedium)
        if (events.isEmpty()) Text("—", fontSize = 12.sp)
        events.forEach { Text("${fmt.format(Date(it.ts))} [${it.level}] ${it.tag}: ${it.message}", fontSize = 11.sp) }
        TextButton(onClick = { local++ }) { Text("تحديث") }
    }
    if (confirmKeys) AlertDialog(
        onDismissRequest = { confirmKeys = false }, title = { Text("حذف كل مفاتيح API؟") },
        confirmButton = { TextButton(onClick = { vm.keys.deleteAllKeys(); vm.db.log("INFO", "security", "all API keys deleted"); confirmKeys = false; local++ }) { Text("حذف") } },
        dismissButton = { TextButton(onClick = { confirmKeys = false }) { Text("إلغاء") } },
    )
}
