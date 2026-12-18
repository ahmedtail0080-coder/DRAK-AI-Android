package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class SearchMemoryTool : Tool {
    override val spec = ToolSpec(
        "search_memory", "Search what DRAK remembers about the user.",
        objectSchema(Triple("query", "string", "text to look for"), required = listOf("query")), Risk.LOW, readOnly = true, verification = "Read-only.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val r = ctx.memory.searchMemories(args.optString("query"), 10)
        return ToolOutput(true, if (r.isEmpty()) "لا توجد ذاكرة مطابقة" else r.joinToString("\n") { "#${it.id} [${it.kind}] ${it.content}" })
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext) = true
}
