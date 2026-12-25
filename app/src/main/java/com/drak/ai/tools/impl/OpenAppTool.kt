package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class OpenAppTool : Tool {
    override val spec = ToolSpec(
        "open_app", "Open an installed app by package name or by (part of) its name.",
        objectSchema(Triple("app", "string", "package name or app name"), required = listOf("app")),
        Risk.LOW, requiresApproval = false,
        preconditions = "App has a launcher activity.",
        verification = "Android does not confirm foreground state to other apps, so result is UNVERIFIED.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val q = args.optString("app").trim()
        val match = ctx.apps.all().firstOrNull { it.packageName == q }
            ?: ctx.apps.search(q).firstOrNull()
            ?: return ToolOutput(false, "لم أجد تطبيقًا مطابقًا لـ \"$q\"")
        return if (ctx.apps.launch(match.packageName)) ToolOutput(true, "أُرسل طلب فتح ${match.label}")
        else ToolOutput(false, "تعذّر فتح ${match.label}")
    }
}
