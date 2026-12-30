package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.usage.*
import com.drak.ai.usage.CostCalculator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Period(val label: String) { DAY("اليوم"), WEEK("الأسبوع"), MONTH("الشهر"), ALL("الكل") }

@Composable
fun UsageScreen(vm: MeetingViewModel) {
    val db = vm.db
    val acc = vm.accountant
    val tick by vm.tick.collectAsState()
    var local by remember { mutableStateOf(0) }
    var period by remember { mutableStateOf(Period.DAY) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }
    val since = when (period) {
        Period.DAY -> acc.windowStart(BudgetScope.DAILY); Period.WEEK -> acc.windowStart(BudgetScope.WEEKLY)
        Period.MONTH -> acc.windowStart(BudgetScope.MONTHLY); Period.ALL -> 0L
    }
    val rows = remember(tick, local, period) { db.recentUsage(5000, since) }
    val budgets = remember(tick, local) { db.budgets() }
    val prices = remember(tick, local) { db.prices() }
    val policy = remember(tick, local) { db.getSetting("budget.unknown_policy") ?: "BLOCK" }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("الاستهلاك والميزانية", style = MaterialTheme.typography.titleLarge)
        Text("الأرقام من استجابات المزودين نفسها. إن لم يذكر المزود الاستهلاك تُكتب «غير متاح» ولا يُخترع رقم. التكلفة المحسوبة = استهلاك فعلي × سعر أدخلتَه أنت، وليست فاتورة.", fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Period.values().forEach { FilterChip(period == it, { period = it }, label = { Text(it.label) }) }
        }

        val ok = rows.count { it.status == "OK" }; val failed = rows.count { it.status != "OK" }
        val unmeasured = rows.count { it.costBasis == CostBasis.UNAVAILABLE }
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(10.dp)) {
            Text("طلبات: ${rows.size} (ناجحة $ok • فاشلة/ملغاة $failed)", fontSize = 14.sp)
            Text("Tokens: دخل ${rows.sumOf { it.inputTokens ?: 0 }} • خرج ${rows.sumOf { it.outputTokens ?: 0 }} • مخزّنة مؤقتًا ${rows.sumOf { it.cachedTokens ?: 0 }}", fontSize = 13.sp)
            val byCur = rows.filter { it.costMicro != null && it.costBasis == CostBasis.COMPUTED && it.currency != null }.groupBy { it.currency!! }
            if (byCur.isEmpty()) Text("التكلفة المحسوبة: غير متاحة (لا أسعار مُدخَلة أو لا استهلاك مُبلَّغ)", fontSize = 13.sp)
            byCur.forEach { (cur, l) -> Text("التكلفة المحسوبة: ${CostCalculator.format(l.sumOf { it.costMicro!! }, cur)}", fontSize = 14.sp) }
            Text("طلبات بلا قياس: $unmeasured" + if (rows.any { it.status != "OK" && it.costBasis == CostBasis.UNAVAILABLE }) " (بعضها فشل بعد الإرسال وقد يكون المزود احتسبه)" else "", fontSize = 12.sp)
            Text("آخر نشاط: " + (rows.firstOrNull()?.let { fmt.format(Date(it.startedAt)) } ?: "—"), fontSize = 12.sp)
        } }

        Text("حسب المزود والنموذج", style = MaterialTheme.typography.titleMedium)
        rows.groupBy { it.providerName to it.model }.forEach { (k, l) ->
            val cost = l.filter { it.costBasis == CostBasis.COMPUTED && it.costMicro != null }.groupBy { it.currency!! }
                .entries.joinToString(" + ") { CostCalculator.format(it.value.sumOf { r -> r.costMicro!! }, it.key) }.ifBlank { "غير متاحة" }
            Text("${k.first} / ${k.second}: ${l.size} طلب • دخل ${l.sumOf { it.inputTokens ?: 0 }} خرج ${l.sumOf { it.outputTokens ?: 0 }} • $cost", fontSize = 12.sp)
        }
        Text("الاجتماعات والمهام", style = MaterialTheme.typography.titleMedium)
        rows.filter { it.meetingId != null }.groupBy { it.meetingId!! }.forEach { (m, l) ->
            Text("اجتماع #$m: ${l.size} طلب • خرج/دخل ${l.sumOf { (it.inputTokens ?: 0) + (it.outputTokens ?: 0) }} Tokens", fontSize = 12.sp)
        }
        rows.filter { it.taskId != null }.groupBy { it.taskId!! }.entries.take(10).forEach { (t, l) ->
            Text("مهمة #$t: ${l.size} طلب • ${l.sumOf { (it.inputTokens ?: 0) + (it.outputTokens ?: 0) }} Tokens", fontSize = 12.sp)
        }

        Text("آخر الطلبات", style = MaterialTheme.typography.titleMedium)
        rows.take(15).forEach {
            Text("${fmt.format(Date(it.startedAt))} ${it.providerName}/${it.model} ${it.status} — " +
                (if (it.inputTokens != null || it.outputTokens != null) "${it.inputTokens ?: "?"}/${it.outputTokens ?: "?"} tok" else "USAGE_UNAVAILABLE") +
                " — " + (it.costMicro?.let { c -> CostCalculator.format(c, it.currency ?: "") } ?: "التكلفة غير متاحة") + " [${it.costBasis.name}]", fontSize = 11.sp)
        }

        HorizontalDivider()
        Text("الميزانيات", style = MaterialTheme.typography.titleMedium)
        Text("عند وجود ميزانية وكان سعر النموذج غير مُدخَل، تُطبَّق السياسة المحافظة:", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("BLOCK" to "منع", "ASK" to "اسأل", "ALLOW" to "اسمح").forEach { (v, l) ->
                FilterChip(policy == v, { db.setSetting("budget.unknown_policy", v); local++ }, label = { Text(l) })
            }
        }
        budgets.forEach { b ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("${b.scope.label}${if (b.scopeKey.isNotBlank()) " (${b.scopeKey})" else ""}: ${CostCalculator.format(b.limitMicro, b.currency)} • تنبيه ${b.warnPercent}%", fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { db.deleteBudget(b.id); local++ }) { Text("حذف") }
            }
        }
        var scope by remember { mutableStateOf(BudgetScope.DAILY) }
        var key by remember { mutableStateOf("") }
        var cur by remember { mutableStateOf("USD") }
        var lim by remember { mutableStateOf("") }
        var warn by remember { mutableStateOf("80") }
        var err by remember { mutableStateOf<String?>(null) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BudgetScope.values().take(3).forEach { FilterChip(scope == it, { scope = it }, label = { Text(it.label, fontSize = 11.sp) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BudgetScope.values().drop(3).forEach { FilterChip(scope == it, { scope = it }, label = { Text(it.label, fontSize = 11.sp) }) }
        }
        if (scope == BudgetScope.PROVIDER) OutlinedTextField(key, { key = it }, label = { Text("معرّف المزود (فارغ = كل مزود)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(cur, { cur = it.uppercase().take(5) }, label = { Text("العملة") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(lim, { lim = it }, label = { Text("الحد (0 = منع كل طلب مدفوع)") }, singleLine = true, modifier = Modifier.weight(2f))
            OutlinedTextField(warn, { warn = it.filter(Char::isDigit).take(3) }, label = { Text("تنبيه %") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Button(onClick = {
            val m = parseMicro(lim); val w = warn.toIntOrNull()
            if (m == null || cur.isBlank() || w == null || w !in 1..100) err = "قيم غير صالحة"
            else { db.upsertBudget(Budget(scope = scope, scopeKey = if (scope == BudgetScope.PROVIDER) key.trim() else "", currency = cur.trim(), limitMicro = m, warnPercent = w)); err = null; lim = ""; local++ }
        }) { Text("إضافة ميزانية") }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        Text("قد يتجاوز المزود التقدير (خطوات الأدوات بعد الأولى لا تُفحص منفردة). الحدود تقلّل الإنفاق ولا تضمن منع كل زيادة. صوت OpenAI (TTS/STT) في غرفة الاجتماع غير مقيس بعد.", fontSize = 11.sp)

        HorizontalDivider()
        Text("كتالوج الأسعار (فارغ افتراضيًا)", style = MaterialTheme.typography.titleMedium)
        Text("أدخل الأسعار من صفحة المزود الرسمية مع المصدر. لا أسعار مضمّنة في التطبيق.", fontSize = 12.sp)
        prices.forEach { p ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                val priceLabel = if (p.unit == "AUDIO_SECOND") {
                    "${p.providerKind}/${p.model}: ${CostCalculator.format(p.mediaMicroPerUnit ?: 0L, p.currency)} لكل ثانية صوتية"
                } else {
                    "${p.providerKind}/${p.model}: دخل ${CostCalculator.format(p.inputMicroPerMTok, p.currency)} • خرج ${CostCalculator.format(p.outputMicroPerMTok, p.currency)} لكل مليون"
                }
                Text("$priceLabel • من ${fmt.format(Date(p.effectiveFrom))} • المصدر: ${p.source}", fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { db.deletePrice(p.id); local++ }) { Text("حذف") }
            }
        }
        var kind by remember { mutableStateOf("OPENAI") }
        var model by remember { mutableStateOf("") }
        var pcur by remember { mutableStateOf("USD") }
        var pin by remember { mutableStateOf("") }
        var pout by remember { mutableStateOf("") }
        var src by remember { mutableStateOf("") }
        var pcache by remember { mutableStateOf("") }
        var pdate by remember { mutableStateOf("") }
        var perr by remember { mutableStateOf<String?>(null) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("OPENAI", "ANTHROPIC", "GEMINI", "OPENAI_COMPATIBLE").forEach { FilterChip(kind == it, { kind = it }, label = { Text(it.take(9), fontSize = 10.sp) }) }
        }
        OutlinedTextField(model, { model = it }, label = { Text("معرّف النموذج (كما في الإعدادات)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(pcur, { pcur = it.uppercase().take(5) }, label = { Text("العملة") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(pin, { pin = it }, label = { Text("دخل/مليون") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(pout, { pout = it }, label = { Text("خرج/مليون") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(pcache, { pcache = it }, label = { Text("مخزّن/مليون (اختياري)") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(pdate, { pdate = it }, label = { Text("يسري من yyyy-MM-dd (فارغ=الآن)") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(src, { src = it }, label = { Text("مصدر السعر (رابط/اسم الصفحة)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            val i = parseMicro(pin); val o = parseMicro(pout)
            val c = if (pcache.isBlank()) null else parseMicro(pcache)
            val from = if (pdate.isBlank()) System.currentTimeMillis() else runCatching { java.time.LocalDate.parse(pdate.trim()).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
            if (model.isBlank() || i == null || o == null || src.isBlank()) perr = "النموذج والأسعار والمصدر مطلوبة"
            else if (pcache.isNotBlank() && c == null) perr = "سعر المخزّن غير صالح"
            else if (from == null) perr = "التاريخ غير صالح (yyyy-MM-dd)"
            else { val now = System.currentTimeMillis(); db.upsertPrice(PriceEntry(providerKind = kind, model = model.trim(), currency = pcur.trim(), inputMicroPerMTok = i, outputMicroPerMTok = o, cachedMicroPerMTok = c, effectiveFrom = from, source = src.trim(), verifiedAt = now)); perr = null; local++ }
        }) { Text("حفظ السعر") }
        Text("الوحدة: لكل مليون توكن. تاريخ السريان يحفظ حساب الطلبات القديمة بسعرها وقتها.", fontSize = 11.sp)
        perr?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

        HorizontalDivider()
        Text("سعر تفريغ الصوت — OpenAI gpt-transcribe", style = MaterialTheme.typography.titleSmall)
        Text("أدخل السعر لكل ثانية من صفحة التسعير الرسمية. السعر المرجعي المعروض (0.000075 USD/ثانية) = 0.0045 USD/دقيقة؛ لا يُضاف تلقائيًا إلى ميزانيتك ولا يُعتبر فاتورة.", fontSize = 11.sp)
        var audioRate by remember { mutableStateOf("") }
        var audioSource by remember { mutableStateOf("") }
        var audioPriceError by remember { mutableStateOf<String?>(null) }
        OutlinedTextField(audioRate, { audioRate = it }, label = { Text("USD لكل ثانية صوتية (مثال 0.000075)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(audioSource, { audioSource = it }, label = { Text("مصدر السعر الرسمي") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            val rate = parseMicro(audioRate)
            if (rate == null || rate <= 0L || audioSource.isBlank()) {
                audioPriceError = "أدخل سعرًا أكبر من صفر ومصدره؛ لم يتم حفظ أي سعر."
            } else {
                db.upsertPrice(
                    PriceEntry(
                        providerKind = "OPENAI", model = "gpt-transcribe", currency = "USD",
                        inputMicroPerMTok = 0L, outputMicroPerMTok = 0L, cachedMicroPerMTok = null,
                        effectiveFrom = System.currentTimeMillis(), source = audioSource.trim(),
                        verifiedAt = System.currentTimeMillis(), unit = "AUDIO_SECOND", mediaMicroPerUnit = rate,
                    )
                )
                audioPriceError = null
                local++
            }
        }) { Text("حفظ سعر الثانية الصوتية") }
        audioPriceError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
    }
}
