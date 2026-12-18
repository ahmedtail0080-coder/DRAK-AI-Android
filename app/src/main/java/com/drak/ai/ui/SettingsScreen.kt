package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.drak.ai.core.AppContainer
import com.drak.ai.tools.SettingsShortcuts

@Composable
fun SettingsScreen(c: AppContainer, onLiteChanged: (Boolean) -> Unit, onDone: () -> Unit) {
    val keys = c.keys
    var openai by remember { mutableStateOf(keys.openAiKey) }
    var anth by remember { mutableStateOf(keys.anthropicKey) }
    var gem by remember { mutableStateOf(keys.geminiKey) }
    var lite by remember { mutableStateOf(c.liteMode()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("إعدادات DRAK AI", style = MaterialTheme.typography.headlineSmall)
        Text("المفاتيح تُحفظ مشفّرة بمفتاح Android Keystore على هذا الجهاز فقط. اشتراك ChatGPT/Claude العادي لا يعمل كمفتاح API، والاستخدام مدفوع من حساب API.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(openai, { openai = it }, label = { Text("OpenAI API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(anth, { anth = it }, label = { Text("Anthropic API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(gem, { gem = it }, label = { Text("Google Gemini API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Text("معرّفات النماذج تُضبط من تبويب «النماذج».", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("الوضع الخفيف (بدون حركة مستمرة، أنسب لـ 2GB RAM)", Modifier.weight(1f))
            Switch(lite, { lite = it; c.setLiteMode(it); onLiteChanged(it) })
        }
        Button(onClick = {
            keys.openAiKey = openai; keys.anthropicKey = anth; keys.geminiKey = gem
            c.db.log("INFO", "settings", "settings saved")
            onDone()
        }, modifier = Modifier.fillMaxWidth()) { Text("حفظ") }

        Text("الواجهة الرئيسية للهاتف", style = MaterialTheme.typography.titleMedium)
        Text("DRAK يمكن أن يكون واجهة الهاتف الرئيسية، ويمكنك الرجوع لواجهة الهاتف الأصلية في أي وقت.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { SettingsShortcuts.open(c.app, "home") }) { Text("تغيير الواجهة الافتراضية") }
    }
}
