package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class ListTasksTool : Tool {
    override val spec = ToolSpec("list_tasks", "List the user's open tasks.", objectSchema(), Risk.LOW, readOnly = true, verification = "Read-only.")
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val t = ctx.tasks.listTasks(false, 20)
        return ToolOutput(true, if (t.isEmpty()) "لا توجد مهام مفتوحة" else t.joinToString("\n") { "#${it.id} ${it.title}" })
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext) = true
}
