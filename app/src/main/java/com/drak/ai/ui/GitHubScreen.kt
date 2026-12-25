package com.drak.ai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.github.GitHubApi
import com.drak.ai.github.GitHubRepo
import com.drak.ai.github.GitHubWorkflow
import com.drak.ai.github.GitHubRun
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubScreen(vm: MeetingViewModel) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val api = remember(vm) { GitHubApi(tokenProvider = { vm.keys.providerKey("github") }) }
    var token by remember { mutableStateOf(vm.keys.providerKey("github")) }
    var account by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("أدخل Fine-grained Personal Access Token بصلاحيات Metadata read وActions read/write للمستودعات المطلوبة.") }
    var busy by remember { mutableStateOf(false) }
    var repositories by remember { mutableStateOf<List<GitHubRepo>>(emptyList()) }
    var selectedRepo by remember { mutableStateOf<GitHubRepo?>(null) }
    var branches by remember { mutableStateOf<List<com.drak.ai.github.GitHubBranch>>(emptyList()) }
    var selectedBranch by remember { mutableStateOf("") }
    var workflows by remember { mutableStateOf<List<GitHubWorkflow>>(emptyList()) }
    var runs by remember { mutableStateOf<List<GitHubRun>>(emptyList()) }
    var repoMenu by remember { mutableStateOf(false) }
    var branchMenu by remember { mutableStateOf(false) }
    var pendingWorkflow by remember { mutableStateOf<GitHubWorkflow?>(null) }

    fun run(action: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { action() } catch (e: Exception) { message = e.message ?: "حدث خطأ أثناء الاتصال بـ GitHub" }
            finally { busy = false }
        }
    }
    fun loadRepo(repo: GitHubRepo) {
        selectedRepo = repo
        selectedBranch = repo.defaultBranch
        branches = emptyList(); workflows = emptyList(); runs = emptyList()
        run {
            branches = api.branches(repo.fullName)
            if (branches.none { it.name == selectedBranch } && branches.isNotEmpty()) selectedBranch = branches.first().name
            workflows = api.workflows(repo.fullName)
            runs = api.runs(repo.fullName)
            message = "تم تحميل الفروع وملفات Workflow وسجل التشغيلات من ${repo.fullName}."
        }
    }

    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("GitHub وعمليات البناء", style = MaterialTheme.typography.titleLarge)
            Text("اربط رمزًا محدود الصلاحيات. DRAK يعرض المستودعات والفروع وملفات Workflow ونتائج التشغيل. لا يرفع commits ولا يعدّل ملفات GitHub من هذه الشاشة.", fontSize = 12.sp)
            OutlinedTextField(token, { token = it }, label = { Text("GitHub Personal Access Token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && token.isNotBlank(), onClick = {
                    vm.keys.setProviderKey("github", token.trim())
                    run {
                        val who = api.account()
                        account = who.login
                        repositories = api.repositories()
                        message = "تم الاتصال باسم ${who.login}. تم تحميل ${repositories.size} مستودعًا."
                    }
                }) { Text(if (busy) "جارٍ الاتصال…" else "حفظ الرمز والاتصال") }
                OutlinedButton(enabled = !busy, onClick = {
                    vm.keys.setProviderKey("github", "")
                    token = ""; account = null; repositories = emptyList(); selectedRepo = null
                    branches = emptyList(); workflows = emptyList(); runs = emptyList()
                    message = "تم حذف رمز GitHub من تخزين DRAK."
                }) { Text("فصل") }
            }
            account?.let { Text("متصل: @$it", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
            Text(message, fontSize = 12.sp)
        }
        if (repositories.isNotEmpty()) item {
            ExposedDropdownMenuBox(expanded = repoMenu, onExpandedChange = { repoMenu = !repoMenu }) {
                OutlinedTextField(value = selectedRepo?.fullName.orEmpty(), onValueChange = {}, readOnly = true,
                    label = { Text("المستودع") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(repoMenu) },
                    modifier = Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(expanded = repoMenu, onDismissRequest = { repoMenu = false }) {
                    repositories.forEach { repo -> DropdownMenuItem(
                        text = { Text(repo.fullName + if (repo.isPrivate) " • خاص" else " • عام") },
                        onClick = { repoMenu = false; loadRepo(repo) },
                    ) }
                }
            }
        }
        selectedRepo?.let { repo ->
            item {
                Card(shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(repo.fullName, style = MaterialTheme.typography.titleMedium)
                        Text(repo.description ?: "لا يوجد وصف للمستودع.", fontSize = 12.sp)
                        Text("الفرع الافتراضي: ${repo.defaultBranch}", fontSize = 11.sp)
                        TextButton(onClick = { uriHandler.openUri("https://github.com/${repo.fullName}") }) { Text("فتح المستودع على GitHub") }
                    }
                }
            }
            item {
                ExposedDropdownMenuBox(expanded = branchMenu, onExpandedChange = { branchMenu = !branchMenu }) {
                    OutlinedTextField(value = selectedBranch, onValueChange = {}, readOnly = true,
                        label = { Text("فرع التشغيل") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(branchMenu) },
                        modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = branchMenu, onDismissRequest = { branchMenu = false }) {
                        branches.forEach { branch -> DropdownMenuItem(
                            text = { Text(branch.name + if (branch.protected) " • محمي" else "") },
                            onClick = { selectedBranch = branch.name; branchMenu = false },
                        ) }
                    }
                }
            }
            item { Text("ملفات Workflow المتاحة", style = MaterialTheme.typography.titleMedium) }
            if (workflows.isEmpty()) item { Text("لم يتم العثور على Workflows أو أن الرمز لا يملك صلاحية القراءة.", fontSize = 12.sp) }
            items(workflows) { workflow ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(workflow.name, style = MaterialTheme.typography.titleSmall); Text("${workflow.path} • ${workflow.state}", fontSize = 11.sp) }
                        Button(enabled = !busy && selectedBranch.isNotBlank() && workflow.state == "active", onClick = { pendingWorkflow = workflow }) { Text("تشغيل") }
                    }
                }
            }
            item { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("آخر عمليات البناء", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { run { runs = api.runs(repo.fullName); message = "تم تحديث سجل التشغيلات." } }) { Text("تحديث") }
            } }
            if (runs.isEmpty()) item { Text("لا توجد تشغيلات مسجلة.", fontSize = 12.sp) }
            items(runs) { entry ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(entry.name, style = MaterialTheme.typography.titleSmall)
                        Text("${entry.status} / ${entry.conclusion ?: "لم تنتهِ"} • ${entry.branch}", fontSize = 12.sp)
                        Text(entry.headSha.take(12), fontSize = 10.sp)
                        TextButton(onClick = { if (entry.htmlUrl.isNotBlank()) uriHandler.openUri(entry.htmlUrl) }) { Text("فتح تفاصيل التشغيل والـ Artifacts") }
                    }
                }
            }
        }
        item { Text("الرمز يُحفظ مشفرًا بواسطة Android Keystore. لا يُكتب في سجلات التطبيق أو مستودع الكود. تشغيل Workflow عملية خارجية تحتاج تأكيدًا منك.", fontSize = 11.sp) }
    }

    pendingWorkflow?.let { workflow ->
        AlertDialog(
            onDismissRequest = { pendingWorkflow = null },
            title = { Text("تأكيد تشغيل Workflow") },
            text = { Text("تشغيل «${workflow.name}» في المستودع ${selectedRepo?.fullName} على الفرع $selectedBranch؟ قد يستهلك هذا دقائق GitHub Actions.") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val repo = selectedRepo
                val branchName = selectedBranch
                pendingWorkflow = null
                if (repo != null) run {
                    api.dispatchWorkflow(repo.fullName, workflow.id.toString(), branchName)
                    message = "قبل GitHub طلب التشغيل. اضغط تحديث بعد قليل للتحقق من ظهوره في السجل."
                    runs = api.runs(repo.fullName)
                }
            }) { Text("تشغيل") } },
            dismissButton = { TextButton(onClick = { pendingWorkflow = null }) { Text("إلغاء") } },
        )
    }
}