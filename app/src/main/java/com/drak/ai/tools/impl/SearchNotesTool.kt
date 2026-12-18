package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class SearchNotesTool : Tool {
    override val spec = ToolSpec(
        "search_notes", "Search the user's local notes.",
        objectSchema(Triple("query", "string", "text to look for"), required = listOf("query")),
        Risk.LOW, readOnly = true, verification = "Read-only.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val r = ctx.notes.searchNotes(args.optString("query"), 10)
        return ToolOutput(true, if (r.isEmpty()) "لا توجد ملاحظات مطابقة" else r.joinToString("\n---\n") { "#${it.id} ${it.title}\n${it.body.take(300)}" })
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext) = true
}
