package com.drak.ai.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.ai.PlanStatus
import com.drak.ai.tools.Risk

private fun label(s: PlanStatus) = when (s) {
    PlanStatus.PROPOSED -> "مقترحة"; PlanStatus.APPROVAL_REQUIRED -> "تحتاج موافقة"; PlanStatus.APPROVED -> "معتمدة"; PlanStatus.RUNNING -> "قيد التنفيذ"
    PlanStatus.SUCCEEDED -> "نجحت"; PlanStatus.FAILED -> "فشلت"; PlanStatus.CANCELLED -> "أُلغيت"; PlanStatus.INTERRUPTED -> "انقطعت"; PlanStatus.OUTCOME_UNKNOWN -> "النتيجة غير معروفة"
}

/** The agent's plans: propose → read → approve → run → report. Nothing runs before the user approves; tool approvals still apply per step. */
@Composable
fun PlansScreen(vm: MeetingViewModel) {
    val o = vm.orchestrator; val db = vm.db
    val st by o.state.collectAsState(); val tick by vm.tick.collectAsState()
    var goal by remember { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }; var busyPlanning by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Long?>(null) }; var local by remember { mutableStateOf(0) }
    var confirmUnknown by remember { mutableStateOf<Long?>(null) }
    var confirmExecute by remember { mutableStateOf<Long?>(null) }
    val plans = remember(tick, local, st.running, st.currentStepId) { db.plans.plans(20) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("خطط الوكيل", style = MaterialTheme.typography.titleLarge)
        Text("اطلب هدفًا، فيقترح الوكيل خطوات. لا يُنفَّذ شيء قبل موافقتك، والأدوات الحساسة تطلب موافقة إضافية عند تشغيلها.", fontSize = 11.sp)
        OutlinedTextField(goal, { goal = it }, label = { Text("الهدف") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        Button(enabled = !busyPlanning && goal.isNotBlank(), onClick = {
            busyPlanning = true; err = null
            vm.proposePlan(goal) { e -> busyPlanning = false; err = e; if (e == null) goal = ""; local++ }
        }) { Text(if (busyPlanning) "جارٍ إعداد الخطة…" else "اقترح خطة") }
        st.message?.let { Text(it, fontSize = 12.sp) }
        plans.forEach { p ->
            val steps = remember(p.id, tick, local, st.currentStepId, p.status) { db.plans.steps(p.id) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(p.goal.take(100), style = MaterialTheme.typography.titleSmall)
                    Text("الحالة: ${label(p.status)}" + if (p.fallback) " • خطة محدودة/يدوية" else "", fontSize = 12.sp)
                    if (p.fallback) Text(
                        "لا تتوفر كل الأدوات المطلوبة أو لا تحمل بوابات الموافقة اللازمة. هذه الخطة للقراءة اليدوية فقط ولا يمكن تشغيلها آليًا.",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (p.summary.isNotBlank()) Text(p.summary, fontSize = 11.sp)
                    steps.forEach { s ->
                        Text("${s.ord + 1}. ${s.title} [${label(s.status)}]" + (s.tool?.let { " • أداة: $it (${s.risk})" } ?: "") + if (s.needsApproval) " • تطلب موافقتك عند التنفيذ" else "", fontSize = 12.sp)
                        if (open == p.id) {
                            if (s.detail.isNotBlank()) Text("   ${s.detail}", fontSize = 11.sp)
                            s.result?.let { Text("   النتيجة: ${it.take(300)}", fontSize = 11.sp) }
                            s.error?.let { Text("   خطأ: ${it.take(200)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
                        }
                        if (s.status == PlanStatus.OUTCOME_UNKNOWN && !st.running) TextButton(onClick = { confirmUnknown = s.id }) { Text("إعادة يدوية للخطوة ${s.ord + 1}") }
                    }
                    p.report?.takeIf { open == p.id }?.let { Text("التقرير:\n$it", fontSize = 11.sp) }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { open = if (open == p.id) null else p.id }) { Text(if (open == p.id) "إخفاء" else "تفاصيل") }
                        if (!st.running && !p.fallback && p.status in listOf(PlanStatus.PROPOSED, PlanStatus.APPROVAL_REQUIRED, PlanStatus.FAILED, PlanStatus.INTERRUPTED, PlanStatus.OUTCOME_UNKNOWN))
                            Button(onClick = { confirmExecute = p.id }) {
                                Text(if (p.status == PlanStatus.PROPOSED || p.status == PlanStatus.APPROVAL_REQUIRED) "مراجعة ثم موافقة وتنفيذ" else "مراجعة ثم إكمال المتبقي")
                            }
                        if (st.running && st.planId == p.id) Button(onClick = { o.stop() }) { Text("إيقاف") }
                        if (!st.running && p.status != PlanStatus.SUCCEEDED && p.status != PlanStatus.CANCELLED) TextButton(onClick = { err = o.cancel(p.id).exceptionOrNull()?.message; local++ }) { Text("إلغاء الخطة") }
                        if (!st.running) TextButton(onClick = { db.plans.delete(p.id); local++ }) { Text("حذف") }
                    }
                }
            }
        }
        if (plans.isEmpty()) Text("لا توجد خطط.")
    }
    confirmExecute?.let { planId ->
        val plan = db.plans.plan(planId)
        val planSteps = db.plans.steps(planId)
        AlertDialog(
            onDismissRequest = { confirmExecute = null },
            title = { Text("مراجعة خطة التنفيذ قبل البدء") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(plan?.goal ?: "الخطة #$planId", style = MaterialTheme.typography.titleSmall)
                    Text("سيُستخدم مزود الذكاء الاصطناعي المضبوط في التطبيق لفهم كل خطوة وقد يترتب على ذلك استهلاك أو رسوم API حسب حسابك. لن نضيف اشتراكًا أو مزودًا جديدًا.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    Text("الأدوات الحساسة ستطلب موافقة منفصلة قبل التنفيذ. لا تُدمج طلبات GitHub ولا تُنشر إصدارات تلقائيًا.", fontSize = 11.sp)
                    planSteps.forEach { step ->
                        Text("${step.ord + 1}. ${step.title}", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontSize = 12.sp)
                        Text("الأداة: ${step.tool ?: "يدوي"} • الخطورة: ${step.risk} • موافقة إضافية: ${if (step.needsApproval) "نعم" else "لا"}", fontSize = 10.sp)
                        Text(step.detail.take(300), fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val approved = o.approve(planId)
                    err = approved.exceptionOrNull()?.message
                    if (approved.isSuccess) err = o.execute(planId).exceptionOrNull()?.message
                    confirmExecute = null
                    local++
                }) { Text("أوافق على بدء التنفيذ") }
            },
            dismissButton = { TextButton(onClick = { confirmExecute = null }) { Text("تراجع") } },
        )
    }
    confirmUnknown?.let { sid ->
        AlertDialog(onDismissRequest = { confirmUnknown = null }, title = { Text("إعادة خطوة نتيجتها غير معروفة؟") },
            text = { Text("تحذير: قد تكون الأداة نُفّذت فعلًا قبل الانقطاع، والإعادة قد تكرّر الأثر (رسالة، حذف، تكلفة…). تُسجَّل هذه الموافقة في سجل التدقيق.") },
            confirmButton = { TextButton(onClick = { err = o.retryUnknown(sid).exceptionOrNull()?.message; confirmUnknown = null; local++ }) { Text("أعد المحاولة") } },
            dismissButton = { TextButton(onClick = { confirmUnknown = null }) { Text("تراجع") } })
    }
}
