package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class OpenSettingsTool : Tool {
    override val spec = ToolSpec(
        "open_settings", "Open a system settings page so the user can change it. Pages: " +
            SettingsShortcuts.pages.joinToString { it.id },
        objectSchema(Triple("page", "string", "one of: " + SettingsShortcuts.pages.joinToString { it.id }), required = listOf("page")),
        Risk.LOW, requiresApproval = false,
        verification = "Android confirms only that the intent was dispatched; the setting itself is changed by the user.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val page = args.optString("page")
        return if (SettingsShortcuts.open(ctx.context, page)) ToolOutput(true, "فُتحت صفحة $page")
        else ToolOutput(false, "صفحة غير مدعومة أو غير متاحة على هذا الجهاز: $page")
    }
}
