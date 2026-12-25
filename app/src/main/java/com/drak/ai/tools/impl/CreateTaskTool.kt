package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class CreateTaskTool : Tool {
    override val spec = ToolSpec(
        "create_task", "Add a to-do item. Optional due time in minutes from now.",
        objectSchema(Triple("title", "string", "task title"), Triple("due_in_minutes", "number", "optional minutes until due"), required = listOf("title")),
        Risk.LOW, verification = "Reads the task back from the database.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val title = args.optString("title").trim()
        if (title.isEmpty()) return ToolOutput(false, "عنوان المهمة فارغ")
        val due = if (args.has("due_in_minutes") && !args.isNull("due_in_minutes"))
            System.currentTimeMillis() + args.optLong("due_in_minutes") * 60_000 else null
        return ToolOutput(true, "task_id=${ctx.tasks.addTask(title, due)}")
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean {
        val id = out.text.substringAfter("task_id=").trim().toLongOrNull() ?: return false
        return ctx.tasks.getTask(id)?.title == args.optString("title").trim()
    }
}
