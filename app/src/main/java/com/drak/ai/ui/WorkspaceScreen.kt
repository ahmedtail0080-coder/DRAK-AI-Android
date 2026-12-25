package com.drak.ai.ui

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drak.ai.workspace.WorkspaceEntry
import com.drak.ai.workspace.WorkspaceRepository
import com.drak.ai.workspace.WorkspaceCheckpoint
import com.drak.ai.workspace.WorkspaceCheckpointStore
import com.drak.ai.workspace.WriteProposal
import com.drak.ai.workspace.StaleProposalException
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(vm: MeetingViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var treeUri by remember {
        mutableStateOf(vm.db.getSetting("workspace.tree_uri")?.let { Uri.parse(it) })
    }
    var currentId by remember(treeUri) {
        mutableStateOf(treeUri?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() })
    }
    var entries by remember { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var createDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selectedName by remember { mutableStateOf("") }
    var editorText by remember { mutableStateOf("") }
    var editorBusy by remember { mutableStateOf(false) }
    var editorDirty by remember { mutableStateOf(false) }
    var checkpoints by remember { mutableStateOf<List<WorkspaceCheckpoint>>(emptyList()) }
    var showCheckpoints by remember { mutableStateOf(false) }
    var proposal by remember { mutableStateOf<WriteProposal?>(null) }
    var restoreCandidate by remember { mutableStateOf<WorkspaceCheckpoint?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                vm.db.setSetting("workspace.tree_uri", uri.toString())
                treeUri = uri
                currentId = DocumentsContract.getTreeDocumentId(uri)
                entries = emptyList()
                error = null
                notice = "تم ربط مجلد المشروع. الملفات تظل داخل المجلد الذي اخترته."
                refresh++
            }.onFailure { error = "تعذّر حفظ إذن المجلد: ${it.message?.take(120)}" }
        }
    }

    LaunchedEffect(treeUri, currentId, refresh) {
        val uri = treeUri
        val parent = currentId
        if (uri != null && parent != null) {
            loading = true
            error = null
            try {
                entries = withContext(Dispatchers.IO) {
                    WorkspaceRepository(context.contentResolver, uri, WorkspaceCheckpointStore(context.filesDir)).list(parent)
                }
            } catch (e: Exception) {
                error = "تعذّر قراءة المجلد: ${e.message?.take(160)}"
                entries = emptyList()
            } finally {
                loading = false
            }
        } else {
            entries = emptyList()
        }
    }

    Column(
        Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("مساحة المشاريع", style = MaterialTheme.typography.titleLarge)
        Text(
            "اختر مجلدًا بنفسك. DRAK لا يصل إلى ملفات خارج هذا الإذن ولا ينفّذ أكوادًا عشوائية.",
            fontSize = 12.sp,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = { folderPicker.launch(treeUri) }) {
                Text(if (treeUri == null) "اختيار مجلد" else "تغيير المجلد")
            }
            OutlinedButton(enabled = treeUri != null, onClick = {
                val uri = treeUri
                val current = currentId
                if (uri != null && current != null) {
                    val parent = WorkspaceRepository(context.contentResolver, uri).parentDocumentId(current)
                    if (parent != null) currentId = parent
                }
            }) { Text("رجوع") }
            OutlinedButton(
                enabled = treeUri != null && currentId != null,
                onClick = { createDialog = true },
            ) { Text("ملف جديد") }
        }
        notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

        when {
            treeUri == null -> Text("لم يتم اختيار مجلد بعد. اضغط اختيار مجلد للبدء.")
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            entries.isEmpty() -> Text("المجلد فارغ أو لا يحتوي ملفات يمكن عرضها.")
        }

        LazyColumn(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(entries, key = { it.documentId }) { item ->
                ListItem(
                    headlineContent = { Text(item.name) },
                    supportingContent = {
                        Text(
                            if (item.isDirectory) "مجلد"
                            else item.mimeType + (item.sizeBytes?.let { " • ${it} B" } ?: ""),
                            fontSize = 11.sp,
                        )
                    },
                    leadingContent = { Text(if (item.isDirectory) "📁" else "📄") },
                    modifier = Modifier.fillMaxWidth().clickable(enabled = treeUri != null) {
                        if (item.isDirectory) {
                            currentId = item.documentId
                        } else {
                            selectedId = item.documentId
                            selectedName = item.name
                            editorBusy = true
                            error = null
                            scope.launch {
                                try {
                                    val uri = treeUri ?: return@launch
                                    editorText = withContext(Dispatchers.IO) {
                                        WorkspaceRepository(context.contentResolver, uri).readText(item.documentId)
                                    }
                                    editorDirty = false
                                } catch (e: Exception) {
                                    error = "لا يمكن فتح الملف: ${e.message?.take(160)}"
                                    selectedId = null
                                } finally {
                                    editorBusy = false
                                }
                            }
                        }
                    },
                )
                HorizontalDivider()
            }
        }
    }

    if (createDialog) {
        AlertDialog(
            onDismissRequest = { createDialog = false },
            title = { Text("إنشاء ملف نصي") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("مثال: notes.md أو MainActivity.kt") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = treeUri
                    val parent = currentId
                    if (uri != null && parent != null) scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                WorkspaceRepository(context.contentResolver, uri).createTextFile(parent, newName)
                            }
                            notice = "تم إنشاء الملف داخل مجلد المشروع."
                            newName = ""
                            createDialog = false
                            refresh++
                        } catch (e: Exception) {
                            error = "فشل إنشاء الملف: ${e.message?.take(160)}"
                        }
                    }
                }) { Text("إنشاء") }
            },
            dismissButton = {
                TextButton(onClick = { createDialog = false }) { Text("إلغاء") }
            },
        )
    }

    if (selectedId != null) {
        AlertDialog(
            onDismissRequest = { selectedId = null },
            title = { Text(selectedName) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (editorBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("محرر نصي محدود بملفات لا تتجاوز 512 KB. تُحفظ نسخة داخلية قبل استبدال محتوى ملف موجود.", fontSize = 11.sp)
                    TextButton(onClick = {
                        val uri = treeUri
                        val id = selectedId
                        if (uri != null && id != null) scope.launch {
                            checkpoints = withContext(Dispatchers.IO) {
                                WorkspaceRepository(context.contentResolver, uri, WorkspaceCheckpointStore(context.filesDir)).listCheckpoints(id)
                            }
                            showCheckpoints = true
                        }
                    }) { Text("النسخ السابقة (${checkpoints.size})") }
                    OutlinedTextField(
                        value = editorText,
                        onValueChange = { editorText = it; editorDirty = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 420.dp),
                        maxLines = 20,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !editorBusy && editorDirty, onClick = {
                    val uri = treeUri
                    val id = selectedId
                    val text = editorText
                    if (uri != null && id != null) scope.launch {
                        editorBusy = true
                        try {
                            val p = withContext(Dispatchers.IO) {
                                WorkspaceRepository(context.contentResolver, uri, WorkspaceCheckpointStore(context.filesDir)).gate().propose(id, text)
                            }
                            if (p.changed) proposal = p else notice = "لا يوجد تغيير لحفظه."
                        } catch (e: Exception) {
                            error = "تعذّر إنشاء المعاينة: ${e.message?.take(160)}"
                        } finally {
                            editorBusy = false
                        }
                    }
                }) { Text("معاينة التغيير") }
            },
            dismissButton = {
                TextButton(onClick = { selectedId = null }) { Text("إغلاق") }
            },
        )
    }
    if (showCheckpoints) AlertDialog(
        onDismissRequest = { showCheckpoints = false },
        title = { Text("النسخ السابقة: $selectedName") },
        text = {
            Column {
                if (checkpoints.isEmpty()) Text("لا توجد نسخة سابقة لهذا الملف بعد.")
                checkpoints.take(10).forEach { cp ->
                    TextButton(onClick = { restoreCandidate = cp; showCheckpoints = false }) {
                        Text("${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(cp.createdAt))} • ${cp.sizeBytes} بايت • ${cp.sha256.take(10)}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showCheckpoints = false }) { Text("إغلاق") } },
    )

    proposal?.let { p ->
        AlertDialog(
            onDismissRequest = { if (!editorBusy) proposal = null },
            title = { Text("معاينة قبل الاستبدال: ${p.displayName}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (editorBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("لم يتغير الملف بعد. + إضافة، - حذف. سيُنشأ backup قبل الكتابة، وإذا تغيّر الملف بعد هذه المعاينة سيُرفض التطبيق.", fontSize = 11.sp)
                    Text(p.preview(), fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(enabled = !editorBusy, onClick = {
                    val uri = treeUri
                    if (uri != null) scope.launch {
                        editorBusy = true
                        try {
                            withContext(Dispatchers.IO) {
                                WorkspaceRepository(context.contentResolver, uri, WorkspaceCheckpointStore(context.filesDir)).gate().apply(p)
                            }
                            if (selectedId == p.documentId) { editorText = p.newContent; editorDirty = false }
                            notice = "تم تطبيق التغيير بعد حفظ نسخة احتياطية قابلة للاستعادة."
                            refresh++
                        } catch (e: StaleProposalException) {
                            error = e.message
                        } catch (e: Exception) {
                            error = "فشل التطبيق: ${e.message?.take(160)}"
                        } finally {
                            editorBusy = false
                            proposal = null
                        }
                    }
                }) { Text("موافقة وتطبيق") }
            },
            dismissButton = { TextButton(enabled = !editorBusy, onClick = { proposal = null; notice = "أُلغي التغيير ولم يتغير الملف." }) { Text("إلغاء") } },
        )
    }

    restoreCandidate?.let { cp ->
        AlertDialog(
            onDismissRequest = { restoreCandidate = null },
            title = { Text("معاينة استعادة نسخة سابقة") },
            text = { Text("سيُعرض الفرق أولًا ولن يتغير الملف قبل موافقتك. وسيُحفظ المحتوى الحالي كنسخة قبل الاستبدال.") },
            confirmButton = { TextButton(onClick = {
                val uri = treeUri
                val id = selectedId
                if (uri != null && id != null) scope.launch {
                    editorBusy = true
                    try {
                        val p = withContext(Dispatchers.IO) {
                            WorkspaceRepository(context.contentResolver, uri, WorkspaceCheckpointStore(context.filesDir)).gate().proposeRestore(id, cp.id)
                        }
                        if (p.changed) proposal = p else notice = "الملف مطابق لهذه النسخة بالفعل."
                    } catch (e: Exception) {
                        error = "تعذّر إنشاء معاينة الاستعادة: ${e.message?.take(160)}"
                    } finally {
                        editorBusy = false
                        restoreCandidate = null
                    }
                }
            }) { Text("عرض الفرق") } },
            dismissButton = { TextButton(onClick = { restoreCandidate = null }) { Text("إلغاء") } },
        )
    }
}
