package com.drak.ai.ui

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.ai.PendingApproval
import com.drak.ai.tools.Risk

/**
 * Shared approval sheet. HIGH-risk operations require Android's device-credential challenge.
 * A typed owner name is never accepted as proof. If the device has no secure lock, the action stays denied.
 */
@Composable
fun OwnerApprovalDialog(
    pending: PendingApproval?,
    onDecision: (Boolean) -> Unit,
) {
    if (pending == null) return
    val context = LocalContext.current
    var authMessage by remember(pending.spec.name) { mutableStateOf<String?>(null) }
    val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            onDecision(true)
        } else {
            authMessage = "لم يتم تأكيد هوية صاحب الجهاز؛ لم تتم الموافقة على الإجراء."
        }
    }

    AlertDialog(
        onDismissRequest = { onDecision(false) },
        title = { Text("طلب موافقة: ${pending.spec.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "الخطورة: " + when (pending.spec.risk) {
                        Risk.LOW -> "منخفضة"
                        Risk.MEDIUM -> "متوسطة"
                        Risk.HIGH -> "عالية — تتطلب تأكيد قفل الجهاز"
                    },
                    fontSize = 13.sp,
                )
                Text(pending.spec.description, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Text("المدخلات:", fontSize = 12.sp)
                Text(pending.args.toString(2), fontSize = 12.sp)
                if (pending.spec.permissions.isNotEmpty()) {
                    Text("الصلاحيات: " + pending.spec.permissions.joinToString(), fontSize = 11.sp)
                }
                if (pending.spec.risk == Risk.HIGH) {
                    Spacer(Modifier.height(8.dp))
                    Text("هذا الإجراء يحتاج تأكيد هوية صاحب الهاتف باستخدام قفل الشاشة أو البصمة المسجلة في Android.", fontSize = 11.sp)
                }
                authMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (pending.spec.risk != Risk.HIGH) {
                    onDecision(true)
                } else {
                    val keyguard = context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as KeyguardManager
                    if (!keyguard.isDeviceSecure) {
                        authMessage = "لا يمكن الموافقة على إجراء عالي الخطورة دون قفل شاشة آمن. فعّل PIN أو كلمة مرور أو بصمة من إعدادات الهاتف أولًا."
                    } else {
                        val intent = runCatching {
                            keyguard.createConfirmDeviceCredentialIntent(
                                "تأكيد هوية مالك DRAK AI",
                                "أكّد هويتك للموافقة على: ${pending.spec.name}",
                            )
                        }.getOrNull()
                        if (intent == null) {
                            authMessage = "تعذّر فتح شاشة تأكيد هوية Android؛ لم تتم الموافقة."
                        } else {
                            runCatching { authLauncher.launch(intent) }.onFailure {
                                authMessage = "تعذّر بدء تأكيد هوية Android؛ لم تتم الموافقة."
                            }
                        }
                    }
                }
            }) { Text(if (pending.spec.risk == Risk.HIGH) "تأكيد الهوية والموافقة" else "موافقة") }
        },
        dismissButton = { TextButton(onClick = { onDecision(false) }) { Text("رفض") } },
    )
}
