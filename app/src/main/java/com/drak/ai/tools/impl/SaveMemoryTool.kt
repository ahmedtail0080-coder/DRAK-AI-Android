package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class SaveMemoryTool : Tool {
    override val spec = ToolSpec(
        "save_memory", "Save a fact or preference about the user to long-term memory. The user must approve the exact text. Never store passwords, card numbers or other secrets.",
        objectSchema(Triple("content", "string", "the fact to remember"), Triple("kind", "string", "preference | fact | task_note"), required = listOf("content")),
        Risk.MEDIUM, requiresApproval = true,
        verification = "Reads the memory back from the database.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val c = args.optString("content").trim()
        if (c.isEmpty()) return ToolOutput(false, "النص فارغ")
        val id = ctx.memory.addMemory(args.optString("kind", "fact").ifBlank { "fact" }, c)
        if (id <= 0) return ToolOutput(false, "لم تُحفظ: ${com.drak.ai.data.MemoryRepo.reason(id)}")
        return ToolOutput(true, "memory_id=$id")
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean {
        val id = out.text.substringAfter("memory_id=").trim().toLongOrNull() ?: return false
        return ctx.memory.getMemory(id)?.content == args.optString("content").trim()
    }
}
