package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.learning.Lesson
import com.drak.ai.learning.LessonStage

private fun stageLabel(s: LessonStage) = when (s) {
    LessonStage.CANDIDATE -> "مرشّح"; LessonStage.VERIFIED -> "تم التحقق"; LessonStage.APPROVED -> "معتمد (ذاكرة)"
    LessonStage.TRAINING_READY -> "جاهز للتدريب"; LessonStage.REJECTED -> "مرفوض"
}

/**
 * Lessons proposed from finished meetings. Nothing is learned automatically: the user verifies (manual check),
 * approves (which stores it as a memory entry) or rejects. Meeting lessons are memory-only, never weight-training data.
 */
@Composable
fun LessonsCard(vm: MeetingViewModel) {
    val db = vm.db
    val tick by vm.tick.collectAsState()
    var local by remember { mutableStateOf(0) }
    val items = remember(tick, local) { db.lessons.list().filter { it.stage != LessonStage.REJECTED }.take(20) }
    var msg by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("دروس مقترحة من الاجتماعات (${items.size})", style = MaterialTheme.typography.titleMedium)
            Text("لا يتعلم DRAK شيئًا تلقائيًا: تحقّق بنفسك ثم اعتمد. الدرس المعتمد يصير معلومة في الذاكرة فقط، ولا يُستخدم لتدريب الأوزان.", fontSize = 11.sp)
            msg?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            if (items.isEmpty()) Text("لا توجد دروس بعد. تظهر بعد اجتماع مكتمل له ملخص منظم.", fontSize = 12.sp)
            items.forEach { l -> LessonRow(l, onVerify = { db.lessons.verify(l.id, "manual-user-check", true); local++ },
                onApprove = {
                    val r = db.lessons.approve(l.id)
                    if (r?.stage == LessonStage.APPROVED) {
                        val id = db.memory.add("fact", "[درس: ${l.skill}] ${l.text}", null, "lesson", null, null)
                        msg = if (id > 0) null else "حُفظ الدرس كمعتمد لكن لم يُضف للذاكرة: ${com.drak.ai.data.MemoryRepo.reason(id)}"
                    }
                    local++; vm.bump()
                }, onReject = { db.lessons.reject(l.id); local++ }) }
        }
    }
}

@Composable
private fun LessonRow(l: Lesson, onVerify: () -> Unit, onApprove: () -> Unit, onReject: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text("${stageLabel(l.stage)} • ${l.skill}", fontSize = 11.sp)
        Text(l.text, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (l.stage == LessonStage.CANDIDATE) OutlinedButton(onVerify) { Text("تحققت يدويًا") }
            if (l.stage == LessonStage.VERIFIED) Button(onApprove) { Text("اعتمد") }
            if (l.stage != LessonStage.APPROVED && l.stage != LessonStage.TRAINING_READY) TextButton(onReject) { Text("ارفض") }
        }
    }
}
