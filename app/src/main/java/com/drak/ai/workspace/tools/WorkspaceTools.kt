package com.drak.ai.workspace.tools

import android.net.Uri
import com.drak.ai.tools.Risk
import com.drak.ai.tools.Tool
import com.drak.ai.tools.ToolContext
import com.drak.ai.tools.ToolOutput
import com.drak.ai.tools.ToolSpec
import com.drak.ai.tools.objectSchema
import com.drak.ai.workspace.WorkspaceRepository
import com.drak.ai.workspace.WorkspaceCheckpointStore
import com.drak.ai.workspace.ProposalStore
import com.drak.ai.workspace.StaleProposalException
import org.json.JSONObject

private fun workspace(ctx: ToolContext): WorkspaceRepository? {
    val saved = ctx.settings?.getSetting("workspace.tree_uri") ?: return null
    return runCatching {
        WorkspaceRepository(ctx.context.contentResolver, Uri.parse(saved), WorkspaceCheckpointStore(ctx.context.filesDir))
    }.getOrNull()
}

class ListProjectFilesTool : Tool {
    override val spec = ToolSpec(
        name = "list_project_files",
        description = "List files and folders inside the project folder explicitly selected by the user.",
        schemaJson = objectSchema(
            Triple("parentDocumentId", "string", "Opaque document ID of a folder returned by this tool. Omit to list the selected root."),
        ),
        risk = Risk.LOW,
        readOnly = true,
        verification = "Documents are returned by the selected Android Storage Access Framework folder provider.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val repo = workspace(ctx) ?: return ToolOutput(false, "لم يختر المستخدم مجلد مشروع بعد.")
        return try {
            val parent = args.optString("parentDocumentId").takeIf { it.isNotBlank() } ?: repo.rootDocumentId()
            val entries = repo.list(parent)
            val body = entries.take(100).joinToString("\n") {
                "${if (it.isDirectory) "DIR" else "FILE"} | id=${it.documentId} | ${it.name} | ${it.mimeType}"
            }.ifBlank { "(المجلد فارغ)" }
            val suffix = if (entries.size > 100) "\nتم إظهار أول 100 عنصر من أصل ${entries.size}." else ""
            ToolOutput(true, body + suffix)
        } catch (e: Exception) {
            ToolOutput(false, "تعذّر عرض ملفات المشروع: ${e.message?.take(160)}")
        }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok
}

class ReadProjectFileTool : Tool {
    override val spec = ToolSpec(
        name = "read_project_file",
        description = "Read a supported text file from the user's selected project folder using its opaque document ID.",
        schemaJson = objectSchema(
            Triple("documentId", "string", "Opaque document ID previously returned by list_project_files."),
            required = listOf("documentId"),
        ),
        risk = Risk.LOW,
        readOnly = true,
        verification = "The file is opened through the persisted user-granted document URI.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val repo = workspace(ctx) ?: return ToolOutput(false, "لم يختر المستخدم مجلد مشروع بعد.")
        val id = args.optString("documentId")
        if (id.isBlank()) return ToolOutput(false, "معرف الملف مطلوب.")
        return try {
            val text = repo.readText(id)
            val clipped = text.take(MAX_MODEL_CHARS)
            val suffix = if (text.length > clipped.length) "\n[تم اقتطاع الملف عند حد السياق؛ الملف الأصلي لم يتغير]" else ""
            ToolOutput(true, clipped + suffix)
        } catch (e: Exception) {
            ToolOutput(false, "تعذّرت قراءة الملف: ${e.message?.take(160)}")
        }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok

    companion object { private const val MAX_MODEL_CHARS = 18_000 }
}

class CreateProjectFileTool : Tool {
    override val spec = ToolSpec(
        name = "create_project_file",
        description = "Create a new supported text file inside the selected project folder. User approval is required.",
        schemaJson = objectSchema(
            Triple("parentDocumentId", "string", "Opaque folder document ID returned by list_project_files; omit for the selected root."),
            Triple("fileName", "string", "Safe text filename such as README.md, MainActivity.kt or build.gradle.kts."),
            Triple("content", "string", "Initial text content; maximum 512 KB."),
            required = listOf("fileName"),
        ),
        risk = Risk.MEDIUM,
        requiresApproval = true,
        verification = "The created document is listed in the same granted folder and its content is readable.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val repo = workspace(ctx) ?: return ToolOutput(false, "لم يختر المستخدم مجلد مشروع بعد.")
        return try {
            val parent = args.optString("parentDocumentId").takeIf { it.isNotBlank() } ?: repo.rootDocumentId()
            val id = repo.createTextFile(parent, args.optString("fileName"), args.optString("content"))
            ToolOutput(true, "تم إنشاء الملف. documentId=$id")
        } catch (e: Exception) {
            ToolOutput(false, "تعذّر إنشاء الملف: ${e.message?.take(160)}")
        }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? {
        if (!out.ok) return false
        val repo = workspace(ctx) ?: return false
        val parent = args.optString("parentDocumentId").takeIf { it.isNotBlank() } ?: repo.rootDocumentId()
        val name = args.optString("fileName")
        val expected = args.optString("content")
        return runCatching {
            val item = repo.list(parent).firstOrNull { it.name == name && !it.isDirectory } ?: return@runCatching false
            repo.readText(item.documentId) == expected
        }.getOrDefault(false)
    }
}

class WriteProjectFileTool : Tool {
    override val spec = ToolSpec(
        name = "write_project_file",
        description = "PROPOSE replacing the text of an existing project file. This does NOT change the file: it returns a diff and a proposalId. " +
            "The change is only applied by apply_project_change after the user approves the diff.",
        schemaJson = objectSchema(
            Triple("documentId", "string", "Opaque document ID returned by list_project_files."),
            Triple("content", "string", "Full replacement text; maximum 512 KB."),
            required = listOf("documentId", "content"),
        ),
        risk = Risk.LOW,
        readOnly = true,
        verification = "Nothing is written; the proposal is bound to the file's current SHA-256 version.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val repo = workspace(ctx) ?: return ToolOutput(false, "لم يختر المستخدم مجلد مشروع بعد.")
        val id = args.optString("documentId")
        if (id.isBlank()) return ToolOutput(false, "معرف الملف مطلوب.")
        return try {
            val p = repo.gate().propose(id, args.optString("content"))
            if (!p.changed) return ToolOutput(true, "المحتوى المقترح مطابق للملف الحالي؛ لا حاجة لتغيير.")
            ProposalStore.put(p)
            ToolOutput(true, "لم يتغير الملف. معاينة التغيير (proposalId=${p.id}):\n${p.preview()}\nلتطبيقه استخدم apply_project_change؛ سيطلب موافقة المستخدم.")
        } catch (e: Exception) {
            ToolOutput(false, "تعذّر إنشاء المعاينة: ${e.message?.take(160)}")
        }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok
}

class ApplyProjectChangeTool : Tool {
    override val spec = ToolSpec(
        name = "apply_project_change",
        description = "Apply a previously previewed change (proposalId from write_project_file or restore_project_checkpoint). " +
            "Rejected if the file changed since the preview. A backup is created first. User approval is required.",
        schemaJson = objectSchema(
            Triple("proposalId", "string", "Proposal ID returned by write_project_file / restore_project_checkpoint."),
            required = listOf("proposalId"),
        ),
        risk = Risk.MEDIUM,
        requiresApproval = true,
        verification = "The file is re-read after writing and must equal the previewed content; otherwise the original is restored.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val repo = workspace(ctx) ?: return ToolOutput(false, "لم يختر المستخدم مجلد مشروع بعد.")
        val id = args.optString("proposalId")
        val p = ProposalStore.get(id) ?: return ToolOutput(false, "المعاينة غير موجودة أو انتهت صلاحيتها؛ أنشئ معاينة جديدة.")
        return try {
            val applied = repo.gate().apply(p)
            ToolOutput(true, "تم تطبيق التغيير على ${p.displayName}. نسخة احتياطية قبل الاستبدال: ${applied.checkpoint.id} | SHA-256 قبل=${applied.oldVersion.sha256.take(16)} بعد=${applied.newVersion.sha256.take(16)}")
        } catch (e: StaleProposalException) {
            ProposalStore.remove(id)
            ToolOutput(false, e.message ?: "المعاينة قديمة")
        } catch (e: Exception) {
            ToolOutput(false, "تعذّر تطبيق التغيير: ${e.message?.take(160)}")
        }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? {
        if (!out.ok) return false
        val repo = workspace(ctx) ?: return false
        val p = ProposalStore.get(args.optString("proposalId")) ?: return false
        val ok = runCatching { repo.readText(p.documentId) == p.newContent }.getOrDefault(false)
        if (ok) ProposalStore.remove(p.id)
        return ok
    }
}

class ListProjectCheckpointsTool : Tool {
    override val spec = ToolSpec(
        name = "list_project_checkpoints",
        description = "List recoverable snapshots of a text file in the user's selected project folder.",
        schemaJson = objectSchema(Triple("documentId", "string", "Opaque document ID returned by list_project_files."), required = listOf("documentId")),
        risk = Risk.LOW,
        readOnly = true,
        verification = "Snapshots are read from app-private storage and scoped to the requested document ID.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val repo = workspace(ctx) ?: return ToolOutput(false, "لم يختر المستخدم مجلد مشروع بعد.")
        val id = args.optString("documentId")
        if (id.isBlank()) return ToolOutput(false, "معرف الملف مطلوب.")
        return runCatching {
            val snapshots = repo.listCheckpoints(id)
            ToolOutput(true, snapshots.joinToString("\n") {
                "id=${it.id} | ${it.displayName} | ${it.createdAt} | ${it.sizeBytes} B | SHA-256=${it.sha256} | نسخة محلية قابلة للاستعادة"
            }.ifBlank { "لا توجد نسخ سابقة لهذا الملف." })
        }.getOrElse { ToolOutput(false, "تعذّر عرض النسخ السابقة: ${it.message?.take(160)}") }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok
}

class RestoreProjectCheckpointTool : Tool {
    override val spec = ToolSpec(
        name = "restore_project_checkpoint",
        description = "PROPOSE restoring a previous verified snapshot. Does NOT change the file: returns a diff and proposalId; apply with apply_project_change after user approval.",
        schemaJson = objectSchema(
            Triple("documentId", "string", "Opaque document ID returned by list_project_files."),
            Triple("checkpointId", "string", "Snapshot ID returned by list_project_checkpoints."),
            required = listOf("documentId", "checkpointId"),
        ),
        risk = Risk.LOW,
        readOnly = true,
        verification = "Nothing is written; the snapshot integrity is checked and the proposal is bound to the file's current version.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val repo = workspace(ctx) ?: return ToolOutput(false, "لم يختر المستخدم مجلد مشروع بعد.")
        val documentId = args.optString("documentId")
        val checkpointId = args.optString("checkpointId")
        if (documentId.isBlank() || checkpointId.isBlank()) return ToolOutput(false, "معرف الملف والنسخة مطلوبان.")
        return runCatching {
            val p = repo.gate().proposeRestore(documentId, checkpointId)
            if (!p.changed) return@runCatching ToolOutput(true, "الملف مطابق للنسخة بالفعل.")
            ProposalStore.put(p)
            ToolOutput(true, "لم يتغير الملف. معاينة الاستعادة (proposalId=${p.id}):\n${p.preview()}\nلتطبيقها استخدم apply_project_change.")
        }.getOrElse { ToolOutput(false, "تعذّر إنشاء معاينة الاستعادة: ${it.message?.take(160)}") }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok
}
