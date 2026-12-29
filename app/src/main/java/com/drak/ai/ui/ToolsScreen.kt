package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.tools.Risk

@Composable
fun ToolsScreen(vm: MeetingViewModel) {
    val states by vm.registry.states.collectAsState()
    var refresh by remember { mutableStateOf(0) }
    val coverage = remember(refresh, states) {
        com.drak.ai.brain.ToolAuditCoverage.build(vm.registry.all.map { it.spec }, vm.db.recentTools(1000), System.currentTimeMillis())
    }
    val coverageByName = remember(coverage) { coverage.rows.associateBy { it.tool } }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("مركز الأدوات", style = MaterialTheme.typography.titleLarge)
            Text("قائمة مسموحة ومحددة. لا يوجد تنفيذ أوامر Shell أو كود عشوائي. الأدوات متوسطة/عالية الخطورة تطلب موافقتك دائمًا.", fontSize = 12.sp)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("تغطية التدقيق الفعلي — آخر 30 يومًا", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "الأدوات المسجلة: ${coverage.registeredTools} • لها سجلات: ${coverage.toolsWithEvidence} • بلا سجلات: ${coverage.toolsWithoutEvidence}",
                        fontSize = 11.sp,
                    )
                    Text(
                        "عمليات مسجلة: ${coverage.recordedRuns} • متحقق: ${coverage.verifiedRuns} • غير متحقق: ${coverage.unverifiedRuns} • فشل: ${coverage.failedRuns} • مهلة: ${coverage.timeoutRuns} • رفض: ${coverage.deniedRuns}",
                        fontSize = 10.sp,
                    )
                    Text(
                        "رفض المستخدم أو تعطيل الأداة لا يُحسب فشلًا برمجيًا. الأداة التي لا يوجد لها سجل تظهر «لم تُشغّل في الفترة» وليست ناجحة بالافتراض. هذا التقرير لا ينفّذ أدوات.",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    TextButton(onClick = { refresh++ }) { Text("تحديث سجل التغطية") }
                }
            }
        }
        items(vm.registry.all.map { it.spec }) { spec ->
            val audit = coverageByName[spec.name]
            val st = states[spec.name]
            val enabled = remember(refresh) { vm.registry.isEnabled(spec.name) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(spec.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Switch(enabled, { vm.registry.setEnabled(spec.name, it); refresh++ })
                    }
                    Text(spec.description, fontSize = 12.sp)
                    Text(
                        "الخطورة: " + when (spec.risk) { Risk.LOW -> "منخفضة"; Risk.MEDIUM -> "متوسطة"; Risk.HIGH -> "عالية" } +
                            (if (spec.requiresApproval) " • تتطلب موافقة" else "") +
                            (if (spec.permissions.isNotEmpty()) " • " + spec.permissions.joinToString { it.substringAfterLast('.') } else ""),
                        fontSize = 11.sp,
                    )
                    Text(
                        if (!enabled) "الحالة: معطّلة" else if (st == null) "الحالة: لم تُشغَّل بعد"
                        else "آخر تشغيل: ${st.lastStatus} • عدد المرات: ${st.runs}",
                        fontSize = 11.sp,
                    )
                    st?.lastError?.let { Text("آخر خطأ: $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
                    Text(
                        when {
                            audit == null || audit.recordedRuns == 0 -> "سجل 30 يومًا: لم تُشغّل في الفترة"
                            audit.needsReview -> "سجل 30 يومًا: يحتاج مراجعة • عمليات ${audit.recordedRuns} • تحقق ${audit.verifiedRuns} • غير متحقق ${audit.unverifiedRuns} • فشل ${audit.failedRuns} • مهلة ${audit.timeoutRuns} • رفض ${audit.deniedRuns}"
                            else -> "سجل 30 يومًا: لا يوجد فشل مسجل • عمليات ${audit.recordedRuns} • متحقق ${audit.verifiedRuns} • رفض ${audit.deniedRuns}"
                        },
                        fontSize = 10.sp,
                        color = if (audit?.needsReview == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
        item {
            Text("إضافة أداة جديدة: اكتب صنفًا ينفّذ Tool وأضفه إلى defaultTools().", fontSize = 11.sp)
        }
    }
}
