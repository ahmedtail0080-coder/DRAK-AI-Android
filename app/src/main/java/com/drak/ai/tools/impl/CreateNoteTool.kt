package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class CreateNoteTool : Tool {
    override val spec = ToolSpec(
        "create_note", "Create a note stored locally on the phone.",
        objectSchema(Triple("title", "string", "note title"), Triple("body", "string", "note text"), required = listOf("title", "body")),
        Risk.LOW, verification = "Reads the note back from the database.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val title = args.optString("title").trim(); val body = args.optString("body").trim()
        if (title.isEmpty() && body.isEmpty()) return ToolOutput(false, "العنوان والنص فارغان")
        val id = ctx.notes.addNote(title.ifEmpty { body.take(30) }, body)
        return ToolOutput(true, "note_id=$id")
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean {
        val id = out.text.substringAfter("note_id=").trim().toLongOrNull() ?: return false
        val n = ctx.notes.getNote(id) ?: return false
        return n.body == args.optString("body").trim()
    }
}
