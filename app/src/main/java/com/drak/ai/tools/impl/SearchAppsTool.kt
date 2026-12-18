package com.drak.ai.tools.impl

import com.drak.ai.tools.*
import org.json.JSONObject

class SearchAppsTool : Tool {
    override val spec = ToolSpec(
        "search_apps", "Search installed launchable apps by name. Returns label and package name.",
        objectSchema(Triple("query", "string", "part of the app name"), required = listOf("query")),
        Risk.LOW, readOnly = true, verification = "Read-only: the returned list is the observation.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val r = ctx.apps.search(args.optString("query")).take(10)
        return ToolOutput(true, if (r.isEmpty()) "لا توجد نتائج" else r.joinToString("\n") { "${it.label} (${it.packageName})" })
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext) = true
}
