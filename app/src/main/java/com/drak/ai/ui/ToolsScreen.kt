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
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("مركز الأدوات", style = MaterialTheme.typography.titleLarge)
            Text("قائمة مسموحة ومحددة. لا يوجد تنفيذ أوامر Shell أو كود عشوائي. الأدوات متوسطة/عالية الخطورة تطلب موافقتك دائمًا.", fontSize = 12.sp)
        }
        items(vm.registry.all.map { it.spec }) { spec ->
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
                }
            }
        }
        item {
            Text("إضافة أداة جديدة: اكتب صنفًا ينفّذ Tool وأضفه إلى defaultTools().", fontSize = 11.sp)
        }
    }
}
