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
import kotlinx.coroutines.launch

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
    val plans = remember(tick, local, st.running, st.currentStepId) { db.plans.plans(20) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("خطط الوكيل", style = MaterialTheme.typography.titleLarge)
        Text("اطلب هدفًا، فيقترح الوكيل خطوات. لا يُنفَّذ شيء قبل موافقتك، والأدوات الحساسة تطلب موافقة إضافية عند تشغيلها.", fontSize = 11.sp)
        SavedWorkflowPanel(vm) { local++ }
        Divider()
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
                    Text("الحالة: ${label(p.status)}" + if (p.fallback) " • خطة احتياطية (تعذّر فهم رد النموذج)" else "", fontSize = 12.sp)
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
                        if (!st.running && p.status in listOf(PlanStatus.PROPOSED, PlanStatus.APPROVAL_REQUIRED, PlanStatus.FAILED, PlanStatus.INTERRUPTED, PlanStatus.OUTCOME_UNKNOWN))
                            Button(onClick = { err = o.approve(p.id).exceptionOrNull()?.message ?: o.execute(p.id).exceptionOrNull()?.message; local++ }) {
                                Text(if (p.status == PlanStatus.PROPOSED || p.status == PlanStatus.APPROVAL_REQUIRED) "موافقة وتنفيذ" else "موافقة وإكمال المتبقي")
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
    confirmUnknown?.let { sid ->
        AlertDialog(onDismissRequest = { confirmUnknown = null }, title = { Text("إعادة خطوة نتيجتها غير معروفة؟") },
            text = { Text("تحذير: قد تكون الأداة نُفّذت فعلًا قبل الانقطاع، والإعادة قد تكرّر الأثر (رسالة، حذف، تكلفة…). تُسجَّل هذه الموافقة في سجل التدقيق.") },
            confirmButton = { TextButton(onClick = { err = o.retryUnknown(sid).exceptionOrNull()?.message; confirmUnknown = null; local++ }) { Text("أعد المحاولة") } },
            dismissButton = { TextButton(onClick = { confirmUnknown = null }) { Text("تراجع") } })
    }
}


/** Owner-facing Tool Factory: workflows are generated from enabled tool schemas, saved disabled, reviewed, versioned, then enabled explicitly. */
@Composable
private fun SavedWorkflowPanel(vm: MeetingViewModel, onChanged: () -> Unit) {
    val tick by vm.tick.collectAsState()
    val agentBusy by vm.agent.busy.collectAsState()
    val pending by vm.agent.pending.collectAsState()
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var runningId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val workflows = remember(tick, revision, agentBusy) { vm.db.toolWorkflows.list(includeDisabled = true, limit = 30) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("مصنع الأدوات وسير العمل", style = MaterialTheme.typography.titleMedium)
            Text("اكتب المهمة بلغة طبيعية. سيقترح عقل DRAK سلسلة من الأدوات المسجّلة فقط، ويتحقق من مدخلاتها ويحفظها كإصدار معطّل حتى تراجعه وتفعّله.", fontSize = 11.sp)
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(100) },
                label = { Text("اسم سير العمل") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            )
            OutlinedTextField(
                value = goal, onValueChange = { goal = it.take(3000) },
                label = { Text("ماذا تريد أن ينفّذ؟") }, modifier = Modifier.fillMaxWidth(), minLines = 2,
            )
            Button(
                enabled = !creating && !agentBusy && name.isNotBlank() && goal.isNotBlank(),
                onClick = {
                    creating = true; message = null
                    vm.createWorkflow(name, goal) { error ->
                        creating = false
                        message = error ?: "تم إنشاء سير العمل. راجعه قبل التفعيل."
                        if (error == null) { name = ""; goal = "" }
                        revision++; onChanged()
                    }
                },
            ) { Text(if (creating) "جارٍ تحليل المهمة…" else "أنشئ سير عمل") }
            message?.let { Text(it, fontSize = 12.sp) }
        }
    }

    Text("سير العمل المحفوظ (${workflows.size})", style = MaterialTheme.typography.titleSmall)
    if (workflows.isEmpty()) Text("لم يتم حفظ أي سير عمل بعد.", fontSize = 12.sp)
    workflows.forEach { workflow ->
        val plan = remember(workflow.id, workflow.currentVersion, tick, revision) {
            vm.db.toolWorkflows.loadPlan(workflow.id, workflow.currentVersion)
        }
        val versions = remember(workflow.id, tick, revision) { vm.db.toolWorkflows.versions(workflow.id) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(workflow.name, style = MaterialTheme.typography.titleSmall)
                Text("الإصدار ${workflow.currentVersion} • ${if (workflow.enabled) "مفعّل" else "معطّل — يحتاج مراجعتك"}", fontSize = 11.sp)
                Text(workflow.description.take(240), fontSize = 11.sp)
                Text("بصمة التعريف: ${workflow.sha256.take(16)}…", fontSize = 10.sp)
                if (plan == null) {
                    Text("تعذّر التحقق من تعريف هذا الإصدار؛ لن يتم تشغيله.", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                } else {
                    plan.steps.forEachIndexed { index, step ->
                        val spec = vm.registry.all.firstOrNull { it.spec.name == step.toolName }?.spec
                        Text(
                            "${index + 1}. ${step.toolName} • ${step.arguments.keys.joinToString().ifBlank { "بدون مدخلات" }}" +
                                (if (spec?.requiresApproval == true) " • موافقة مطلوبة" else ""),
                            fontSize = 11.sp,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        enabled = runningId == null && !creating,
                        onClick = {
                            val next = !workflow.enabled
                            if (vm.db.toolWorkflows.setEnabled(workflow.id, next)) {
                                message = if (next) "تم تفعيل سير العمل بعد مراجعتك." else "تم تعطيل سير العمل."
                                revision++; onChanged()
                            }
                        },
                    ) { Text(if (workflow.enabled) "تعطيل" else "تفعيل بعد المراجعة") }
                    Button(
                        enabled = workflow.enabled && plan != null && !agentBusy && runningId == null,
                        onClick = {
                            runningId = workflow.id; message = null
                            scope.launch {
                                try {
                                    val result = vm.agent.executeSavedWorkflow(workflow.id)
                                    message = "النتيجة: ${result.state} • مؤكد ${result.verifiedCount} • فشل ${result.failedCount} • محجوب ${result.blockedCount} • لم يُنفذ ${result.notRunCount}"
                                } catch (e: Exception) {
                                    message = "توقف التنفيذ: ${e.message?.take(120)}"
                                } finally {
                                    runningId = null; revision++; onChanged()
                                }
                            }
                        },
                    ) { Text(if (runningId == workflow.id) "جارٍ التنفيذ…" else "شغّل") }
                }
                versions.filter { it.version != workflow.currentVersion }.forEach { version ->
                    TextButton(
                        enabled = runningId == null && !agentBusy,
                        onClick = {
                            if (vm.db.toolWorkflows.activateVersion(workflow.id, version.version)) {
                                message = "تم الرجوع إلى الإصدار ${version.version} مع الاحتفاظ ببقية الإصدارات."
                                revision++; onChanged()
                            } else message = "تعذّر تفعيل الإصدار القديم؛ قد يكون تعريفه تالفًا."
                        },
                    ) { Text("استرجاع الإصدار ${version.version}") }
                }
            }
        }
    }

    pending?.let { approval ->
        AlertDialog(
            onDismissRequest = { vm.agent.decide(false) },
            title = { Text("طلب موافقة: ${approval.spec.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("الخطورة: " + when (approval.spec.risk) {
                        Risk.LOW -> "منخفضة"; Risk.MEDIUM -> "متوسطة"; Risk.HIGH -> "عالية"
                    })
                    Text(approval.spec.description, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("المدخلات:", fontSize = 12.sp)
                    Text(approval.args.toString(2), fontSize = 12.sp)
                    if (approval.spec.permissions.isNotEmpty()) Text("الصلاحيات: " + approval.spec.permissions.joinToString(), fontSize = 11.sp)
                }
            },
            confirmButton = { Button(onClick = { vm.agent.decide(true) }) { Text("موافقة") } },
            dismissButton = { TextButton(onClick = { vm.agent.decide(false) }) { Text("رفض") } },
        )
    }
}
