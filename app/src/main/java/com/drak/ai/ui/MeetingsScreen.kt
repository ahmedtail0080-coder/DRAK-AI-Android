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
import com.drak.ai.core.AppContainer
import com.drak.ai.data.*
import com.drak.ai.meeting.*
import com.drak.ai.model.Ids
import com.drak.ai.usage.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
private fun fmtMicro(m: Map<String, Long>) = if (m.isEmpty()) "غير معروفة" else m.entries.joinToString(" + ") { CostCalculator.format(it.value, it.key) }

private fun costLabel(rows: List<UsageRecord>, meetingId: Long): String {
    val t = MeetingCostReport.build(rows, meetingId.toString()).total
    if (t.requests == 0) return "لا طلبات"
    return if (t.unknownCost > 0 || t.costByCurrency.isEmpty()) "UNKNOWN" else fmtMicro(t.costByCurrency)
}

/** Main entry: list → form → run/detail. All heavy work runs in [MeetingRunner]'s own scope, never on the UI thread. */
@Composable
fun MeetingsScreen(vm: MeetingViewModel, c: AppContainer) {
    var mode by remember { mutableStateOf("list") }   // list | form | detail
    var current by remember { mutableStateOf<Long?>(null) }
    var learningForm by remember { mutableStateOf(false) }
    when (mode) {
        "form" -> MeetingForm(c, current, learningSession = learningForm, onDone = { id -> current = id; mode = if (id != null) "detail" else "list" })
        "detail" -> MeetingDetail(c, current!!, onBack = { mode = "list" }, onEdit = {
            learningForm = LearningMeetingContext.isLearning(c.db.getMeeting(current!!)?.context.orEmpty())
            mode = "form"
        })
        else -> MeetingList(
            c,
            onNew = { current = null; learningForm = false; mode = "form" },
            onNewLearning = { current = null; learningForm = true; mode = "form" },
            onOpen = { current = it; mode = "detail" },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeetingList(c: AppContainer, onNew: () -> Unit, onNewLearning: () -> Unit, onOpen: (Long) -> Unit) {
    val run by c.meetingRunner.state.collectAsState()
    var filter by remember { mutableStateOf<MeetingStatus?>(null) }
    val list = remember(run.running, run.phase, filter) { c.db.listStructured(100).filter { filter == null || it.status == filter } }
    val usage = remember(run.running, run.phase) { c.db.recentUsage(5000, 0L) }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("الاجتماعات", style = MaterialTheme.typography.titleLarge)
        if (!c.isOnline()) Text("لا يوجد اتصال بالإنترنت: لن تعمل طلبات المزودين حتى يعود.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        val auditHealth by c.db.auditHealth.collectAsState()   // lint fix: observe the flow, do not read .value in composition
        if (auditHealth.degraded) Text("سجل التدقيق متعطّل (AUDIT_DEGRADED): لا يمكن بدء اجتماعات. راجع تبويب الأمان.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        Button(onClick = onNew, modifier = Modifier.fillMaxWidth()) { Text("اجتماع جديد") }
        OutlinedButton(onClick = onNewLearning, modifier = Modifier.fillMaxWidth()) { Text("جلسة تعلّم دحروجة مع نموذج آخر") }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(filter == null, { filter = null }, label = { Text("الكل") })
            MeetingStatus.values().forEach { s -> FilterChip(filter == s, { filter = s }, label = { Text(s.label) }) }
        }
        if (list.isEmpty()) Text("لا توجد اجتماعات بعد.", fontSize = 13.sp)
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEach { m ->
                val n = remember(m.id, run.running) { c.db.members(m.id).size }
                Card(onClick = { onOpen(m.id) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text(m.name, style = MaterialTheme.typography.titleMedium)
                        Text("${m.status.label} • ${dateFmt.format(Date(m.createdAt))}", fontSize = 12.sp)
                        Text("المشاركون: $n • الجولات: ${m.roundsDone}/${m.maxRounds} • التكلفة: ${costLabel(usage, m.id)}", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingForm(c: AppContainer, editId: Long?, learningSession: Boolean, onDone: (Long?) -> Unit) {
    val views = remember { c.meetingProviderViews().values.toList() }
    val existing = remember(editId) { editId?.let { c.db.getMeeting(it) } }
    val exMembers = remember(editId) { editId?.let { c.db.members(it) } ?: emptyList() }
    val defaultLearner = views.firstOrNull { it.id == Ids.GEMINI && it.usable }?.id
        ?: views.firstOrNull { it.usable }?.id.orEmpty()
    val defaultTeacher = views.firstOrNull { it.usable && it.id != defaultLearner }?.id.orEmpty()
    var learner by remember(editId, learningSession) {
        mutableStateOf(exMembers.firstOrNull { it.role == MeetingRole.STUDENT.name }?.providerId ?: defaultLearner)
    }
    var teacher by remember(editId, learningSession) { mutableStateOf(existing?.managerId?.takeIf { learningSession } ?: defaultTeacher) }
    var name by remember(editId, learningSession) { mutableStateOf(existing?.name ?: if (learningSession) "جلسة تعلّم دحروجة" else "") }
    var goal by remember(editId) { mutableStateOf(existing?.goal ?: "") }
    var ctx by remember(editId, learningSession) {
        mutableStateOf(
            existing?.context?.let { LearningMeetingContext.visible(it) }
                ?: if (learningSession) "المعلّم يشرح الموضوع خطوة بخطوة، ثم يطلب من دحروجة إعادة الشرح وحل مثال جديد، ويصحح الأخطاء ويحدد ما بقي غير مفهوم." else ""
        )
    }
    val picked = remember { mutableStateMapOf<String, MeetingRole?>().also { m -> exMembers.forEach { r -> m[r.providerId] = r.role?.let { n -> MeetingRole.values().firstOrNull { it.name == n } } } } }
    var manager by remember { mutableStateOf(existing?.managerId ?: "") }
    var rounds by remember { mutableStateOf((existing?.maxRounds ?: 2).toString()) }
    var minutes by remember { mutableStateOf((existing?.maxMinutes ?: 15).toString()) }
    var budget by remember { mutableStateOf(existing?.budgetMicro?.let { java.math.BigDecimal(it).movePointLeft(6).stripTrailingZeros().toPlainString() } ?: "") }
    var currency by remember { mutableStateOf(existing?.budgetCurrency ?: "USD") }
    var objections by remember { mutableStateOf(existing?.objections ?: true) }
    var summary by remember { mutableStateOf(existing?.summaryEnabled ?: true) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (learningSession) "جلسة تعلّم دحروجة" else if (editId == null) "اجتماع جديد" else "تعديل الاجتماع", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(name, { name = it }, label = { Text("الاسم") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(goal, { goal = it }, label = { Text(if (learningSession) "الموضوع الذي تريد تعليم دحروجة إياه (مطلوب)" else "الهدف / السؤال الرئيسي (مطلوب)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        OutlinedTextField(ctx, { ctx = it }, label = { Text("السياق (اختياري)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        if (learningSession) {
            Text("اختر نموذج دحروجة المتعلّم", style = MaterialTheme.typography.titleMedium)
            Text("الافتراضي هو Gemini عندما يكون مضبوطًا، لأنه مسار دحروجة العربي الحالي. يمكنك اختيار أي مزود آخر جاهز.", fontSize = 11.sp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                views.filter { it.usable && it.id != teacher }.forEach { v ->
                    FilterChip(learner == v.id, { learner = v.id }, label = { Text(v.displayName.substringBefore(" (")) })
                }
            }
            Text("اختر النموذج المعلّم (مختلف عن دحروجة)", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                views.filter { it.usable && it.id != learner }.forEach { v ->
                    FilterChip(teacher == v.id, { teacher = v.id }, label = { Text(v.displayName.substringBefore(" (")) })
                }
            }
            val learnerName = views.firstOrNull { it.id == learner }?.displayName ?: "غير محدد"
            val teacherName = views.firstOrNull { it.id == teacher }?.displayName ?: "غير محدد"
            Text("المتعلّم: $learnerName • المعلّم: $teacherName", fontSize = 12.sp)
            if (views.count { it.usable } < 2) Text("يجب إعداد نموذجين مختلفين وتفعيلهما أولًا من تبويب النماذج.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        } else {
            Text("المشاركون (اختر مشاركَين على الأقل)", style = MaterialTheme.typography.titleMedium)
            views.forEach { v ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(8.dp)) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(picked.containsKey(v.id), { on -> if (on) picked[v.id] = null else { picked.remove(v.id); if (manager == v.id) manager = "" } }, enabled = v.usable)
                            Column(Modifier.weight(1f)) {
                                Text("${v.displayName} • ${v.model}")
                                Text(v.statusLabel, fontSize = 11.sp, color = if (v.usable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                            }
                            if (picked.containsKey(v.id)) FilterChip(manager == v.id, { manager = v.id }, label = { Text("المدير") })
                        }
                        if (picked.containsKey(v.id) && manager != v.id) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                MeetingRole.values().filter { it != MeetingRole.COORDINATOR }.forEach { r ->
                                    FilterChip(picked[v.id] == r, { picked[v.id] = r }, label = { Text(r.label, fontSize = 11.sp) })
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(rounds, { rounds = it.filter(Char::isDigit) }, label = { Text("أقصى جولات") }, modifier = Modifier.weight(1f), singleLine = true)
            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit) }, label = { Text("أقصى دقائق") }, modifier = Modifier.weight(1f), singleLine = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(budget, { budget = it }, label = { Text(if (learningSession) "سقف ميزانية الجلسة (مطلوب)" else "ميزانية الاجتماع (اختياري)") }, modifier = Modifier.weight(2f), singleLine = true)
            OutlinedTextField(currency, { currency = it.uppercase().take(5) }, label = { Text("العملة") }, modifier = Modifier.weight(1f), singleLine = true)
        }
        Text(if (learningSession) "الجلسة تستدعي النموذجين وقد تترتب رسوم API. الميزانية القصوى مطلوبة وتُطبّق عبر سجل الاستخدام؛ لم تُرسل أي طلبات بعد." else "عند غياب سعر في كتالوج الأسعار تكون التكلفة غير معروفة؛ وفق سياسة الميزانية قد يُحظر الطلب أو يُطلب تأكيدك.", fontSize = 11.sp)
        if (learningSession) Text("الخصوصية: الموضوع والسياق ورسائل الجلسة ستُرسل إلى مزوّدي النماذج اللذين اخترتهما لمعالجتها. لا تضع كلمات مرور أو مفاتيح أو بيانات خاصة في الجلسة.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Switch(objections, { objections = it }); Spacer(Modifier.width(8.dp)); Text("جولات الاعتراض عند الخلاف") }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Switch(summary, { summary = it }); Spacer(Modifier.width(8.dp)); Text("خلاصة نهائية") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val bm = if (budget.isBlank()) null else parseMicro(budget)
                if (budget.isNotBlank() && bm == null) { error = "الميزانية غير صالحة"; return@Button }
                if (learningSession && bm == null) { error = "حدد سقف ميزانية واضحًا قبل بدء جلسة التعلّم"; return@Button }
                if (learningSession && (learner.isBlank() || teacher.isBlank() || learner == teacher)) { error = "اختر نموذجين مختلفين ومتاحين"; return@Button }
                val selectedMembers = if (learningSession) {
                    listOf(SetupMember(teacher, null), SetupMember(learner, MeetingRole.STUDENT))
                } else picked.map { SetupMember(it.key, it.value) }
                val selectedManager = if (learningSession) teacher else manager
                val s = MeetingSetup(name, goal, ctx, selectedManager, selectedMembers, rounds.toIntOrNull() ?: 0, minutes.toIntOrNull() ?: 0,
                    bm, if (bm != null) currency else null, objections, summary, learningSession)
                val r = if (editId == null) c.meetingRunner.create(s) else c.meetingRunner.update(editId, s).map { editId }
                r.onSuccess { onDone(it) }.onFailure { error = it.message }
            }) { Text("حفظ") }
            OutlinedButton(onClick = { onDone(editId) }) { Text("إلغاء") }
        }
    }
}

@Composable
private fun MeetingDetail(c: AppContainer, id: Long, onBack: () -> Unit, onEdit: () -> Unit) {
    val run by c.meetingRunner.state.collectAsState()
    val mine = run.meetingId == id
    val rec = remember(run.running, run.phase, run.stopReason) { c.db.getMeeting(id) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var pages by remember { mutableStateOf(1) }
    if (rec == null) { Text("الاجتماع غير موجود"); Button(onClick = onBack) { Text("رجوع") }; return }
    val members = remember(run.members, run.running) { c.db.members(id) }
    val calls = remember(run.members, run.running, run.phase) { c.db.calls(id) }
    val unknown = calls.filter { it.status == CallStatus.OUTCOME_UNKNOWN || it.status == CallStatus.PENDING }
    val views = remember { c.meetingProviderViews() }
    val nameOf = { p: String -> views[p]?.displayName ?: p }
    val usage = remember(run.members, run.running, run.phase) { c.db.recentUsage(5000, 0L) }
    val cost = remember(usage) { MeetingCostReport.build(usage, id.toString(), nameOf) }
    val total = remember(run.messages.size) { c.db.countMeetingMessages(id) }
    val texts = remember(run.messages.size, pages, rec.status) { c.db.loadMeetingMessages(id, pages * 20, 0) }
    val summary = remember(rec.summaryJson) { rec.summaryJson?.let { summaryFromJson(it) } }
    val acc = c.accountant

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row { TextButton(onClick = onBack) { Text("‹ القائمة") } }
        Text(rec.name, style = MaterialTheme.typography.titleLarge)
        Text("الحالة: ${rec.status.label}${rec.stopReason?.let { " • السبب: $it" } ?: ""}", fontSize = 13.sp)
        Text("الهدف: ${rec.goal}", fontSize = 13.sp)
        if (LearningMeetingContext.isLearning(rec.context)) {
            Text("جلسة تعلّم دحروجة: المعلّم يشرح، ودحروجة تعيد الشرح وتحل مثالًا. بعد اكتمال الجلسة ستظهر الدروس المقترحة للمراجعة في قسم الذاكرة.", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
        }
        msg?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        rec.error?.let { Text("خطأ: $it", color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

        // controls
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            if (rec.status == MeetingStatus.CREATED) {
                Button(onClick = { c.meetingRunner.start(id).onFailure { msg = it.message } }) { Text("ابدأ") }
                OutlinedButton(onClick = onEdit) { Text("تعديل") }
            }
            if (rec.status in listOf(MeetingStatus.INTERRUPTED, MeetingStatus.STOPPED, MeetingStatus.FAILED) && !run.running)
                Button(onClick = { c.meetingRunner.resume(id).onFailure { msg = it.message } }) { Text("استعادة (الأجزاء غير المنفّذة فقط)") }
            if (mine && run.running) Button(onClick = { confirm = "stop" }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("إيقاف") }
            if (!run.running) OutlinedButton(onClick = { confirm = "delete" }) { Text("حذف") }
        }

        // live progress
        if (mine) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("المرحلة: ${run.phase.label} • جولة ${run.round}", fontSize = 13.sp)
                    val cur = run.members.entries.firstOrNull { it.value.status == MemberStatus.THINKING }?.key
                    Text("المشارك الحالي: ${cur?.let(nameOf) ?: "—"}", fontSize = 13.sp)
                    Text("الزمن: ${run.elapsedMs / 1000} ث / ${rec.maxMinutes} د", fontSize = 13.sp)
                    if (run.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val done = members.count { it.status == "DONE" }; val failed = members.count { it.status == "FAILED" }; val unk = members.count { it.status == "UNKNOWN" }
                Text("المشاركون: انتهى $done • فشل $failed • غير معروف $unk • من ${members.size}", fontSize = 13.sp)
                Text("الجولات المنفّذة: ${rec.roundsDone}/${rec.maxRounds}", fontSize = 13.sp)
                members.forEach { m -> Text("• ${nameOf(m.providerId)} (${m.role?.let { r -> MeetingRole.values().firstOrNull { it.name == r }?.label } ?: "—"}) — ${m.status}${m.error?.let { " : $it" } ?: ""}", fontSize = 12.sp) }
            }
        }

        // budget & cost
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("التكلفة والاستهلاك", style = MaterialTheme.typography.titleMedium)
                val consumed = acc.remaining(id.toString()).filter { it.first.scope == BudgetScope.MEETING }.joinToString { CostCalculator.format(it.second.coerceAtLeast(0), it.first.currency) }
                if (rec.budgetMicro != null) {
                    Text("الميزانية: ${CostCalculator.format(rec.budgetMicro, rec.budgetCurrency ?: "")} • المتبقي: ${consumed.ifBlank { "—" }}", fontSize = 12.sp)
                    val reserved = acc.reservedFor(id.toString())
                    Text("المحجوز الآن: ${if (reserved.isEmpty() || reserved.values.all { it == 0L }) "لا شيء" else reserved.entries.joinToString { CostCalculator.format(it.value, it.key) }}", fontSize = 12.sp)
                } else Text("لا ميزانية محددة لهذا الاجتماع", fontSize = 12.sp)
                CostRow(cost.total)
                if (cost.perParticipant.isNotEmpty()) { Text("لكل مشارك:", fontSize = 12.sp); cost.perParticipant.forEach { CostRow(it) } }
                if (cost.perRound.isNotEmpty()) { Text("لكل جولة:", fontSize = 12.sp); cost.perRound.forEach { CostRow(it) } }
                Text("الصوت (TTS/STT) غير مُقاس ولا يظهر هنا. التكلفة «غير معروفة» تعني عدم وجود سعر/استهلاك — وليست صفرًا.", fontSize = 10.sp)
            }
        }

        // unknown-outcome calls
        if (unknown.isNotEmpty() && !run.running) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("طلبات نتيجتها غير معروفة (OUTCOME_UNKNOWN)", style = MaterialTheme.typography.titleMedium)
                    Text("انقطع الاتصال بعد إرسال الطلب ولا نعرف إن نفّذه المزود. لا يُعاد إرسالها تلقائيًا. إعادة الإرسال اليدوي قد تكرّر تكلفة مدفوعة.", fontSize = 12.sp)
                    unknown.forEach { u ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("${u.key} • ${nameOf(u.participantId)}", Modifier.weight(1f), fontSize = 12.sp)
                            TextButton(onClick = { confirm = "retry:${u.key}" }) { Text("إعادة يدوية") }
                        }
                    }
                }
            }
        }

        // summary
        summary?.let { s ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(10.dp)) {
                Text("الخلاصة", style = MaterialTheme.typography.titleMedium)
                Text(s.render(nameOf), fontSize = 12.sp)
            } }
        }

        // transcript (paged)
        Text("السجل (${minOf(texts.size, total)} من $total)", style = MaterialTheme.typography.titleMedium)
        texts.forEach { m -> Text("${m.speakerName}: ${m.text}", fontSize = 12.sp) }
        if (texts.size < total) TextButton(onClick = { pages++ }) { Text("عرض المزيد") }
    }

    // dialogs
    run.pendingOverride?.takeIf { mine }?.let { reason ->
        AlertDialog(onDismissRequest = {}, title = { Text("موافقة على تجاوز الميزانية") },
            text = { Text("$reason\nالموافقة تُسجَّل في سجل التدقيق.") },
            confirmButton = { TextButton(onClick = { c.meetingRunner.decideOverride(true) }) { Text("أوافق على هذا الطلب") } },
            dismissButton = { TextButton(onClick = { c.meetingRunner.decideOverride(false) }) { Text("ارفض") } })
    }
    confirm?.let { what ->
        val (title, body) = when {
            what == "stop" -> "إيقاف الاجتماع؟" to "يُحفظ ما أُنجز ويمكن استعادة الباقي لاحقًا."
            what == "delete" -> "حذف الاجتماع؟" to "يُحذف الاجتماع وسجله نهائيًا."
            else -> "إعادة إرسال طلب غير معروف النتيجة؟" to "تحذير: قد يكون المزود نفّذ الطلب فعلًا؛ الإعادة قد تكرّر التكلفة."
        }
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(title) }, text = { Text(body) },
            confirmButton = { TextButton(onClick = {
                when {
                    what == "stop" -> c.meetingRunner.stop()
                    what == "delete" -> c.meetingRunner.delete(id).onSuccess { onBack() }.onFailure { msg = it.message }
                    else -> c.meetingRunner.retryUnknown(id, what.removePrefix("retry:")).onSuccess { msg = "تمت التهيئة: اضغط «استعادة» لإرسال الطلب." }.onFailure { msg = it.message }
                }
                confirm = null
            }) { Text("تأكيد") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("تراجع") } })
    }
}

@Composable
private fun CostRow(l: CostLine) {
    Text("${l.label}: طلبات ${l.requests} (نجح ${l.ok} • فشل ${l.failed} • أُلغي ${l.cancelled}) • tokens ${l.inputTokens}/${l.outputTokens}" +
        (if (l.usageNotProvided > 0) " • استهلاك لم يقدّمه المزود: ${l.usageNotProvided}" else "") +
        " • التكلفة: ${fmtMicro(l.costByCurrency)}" + (if (l.unknownCost > 0) " (+${l.unknownCost} غير معروف)" else ""), fontSize = 11.sp)
}
