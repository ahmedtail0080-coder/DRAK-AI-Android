package com.drak.ai.github

import com.drak.ai.data.KeyStore
import com.drak.ai.tools.Risk
import com.drak.ai.tools.Tool
import com.drak.ai.tools.ToolContext
import com.drak.ai.tools.ToolOutput
import com.drak.ai.tools.ToolSpec
import com.drak.ai.tools.objectSchema
import org.json.JSONObject

private fun github(ctx: ToolContext) = GitHubApi(tokenProvider = { KeyStore(ctx.context).providerKey("github") })

class ListGitHubRepositoriesTool : Tool {
    override val spec = ToolSpec(
        name = "github_list_repositories",
        description = "List repositories visible to the connected GitHub account.",
        schemaJson = objectSchema(), risk = Risk.LOW, readOnly = true,
        verification = "The repository list was returned by the GitHub REST API.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput = runCatching {
        val repos = github(ctx).repositories().take(30)
        ToolOutput(true, repos.joinToString("\n") { "${it.fullName} | default=${it.defaultBranch} | ${if (it.isPrivate) "private" else "public"} | ${it.description.orEmpty()}" }.ifBlank { "لا توجد مستودعات متاحة لهذا الرمز." })
    }.getOrElse { ToolOutput(false, "تعذّر جلب مستودعات GitHub: ${it.message?.take(180)}") }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok
}

class ListGitHubWorkflowRunsTool : Tool {
    override val spec = ToolSpec(
        name = "github_list_workflow_runs",
        description = "List recent GitHub Actions workflow runs for a repository in owner/repo format.",
        schemaJson = objectSchema(Triple("repository", "string", "Repository full name in owner/repo format."), required = listOf("repository")),
        risk = Risk.LOW, readOnly = true,
        verification = "Run status and conclusion are read from the GitHub Actions API.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput = runCatching {
        val runs = github(ctx).runs(args.optString("repository"), 15)
        ToolOutput(true, runs.joinToString("\n") { "${it.name} | ${it.status}/${it.conclusion ?: "pending"} | branch=${it.branch} | ${it.htmlUrl}" }.ifBlank { "لا توجد تشغيلات Workflow حديثة." })
    }.getOrElse { ToolOutput(false, "تعذّر جلب نتائج GitHub Actions: ${it.message?.take(180)}") }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok
}

class DispatchGitHubWorkflowTool : Tool {
    override val spec = ToolSpec(
        name = "github_dispatch_workflow",
        description = "Request a GitHub Actions workflow run on a selected repository branch. User approval is mandatory.",
        schemaJson = objectSchema(
            Triple("repository", "string", "Repository full name in owner/repo format."),
            Triple("workflowId", "string", "Workflow numeric ID or workflow file name, such as android.yml."),
            Triple("ref", "string", "Existing branch or tag name to run against."),
            required = listOf("repository", "workflowId", "ref"),
        ),
        risk = Risk.MEDIUM, requiresApproval = true,
        verification = "GitHub accepted the dispatch request; refresh workflow runs to confirm a run appeared.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput = try {
        github(ctx).dispatchWorkflow(args.optString("repository"), args.optString("workflowId"), args.optString("ref"))
        ToolOutput(true, "قبل GitHub طلب تشغيل Workflow. حدّث قائمة التشغيلات للتأكد من ظهور عملية البناء.")
    } catch (e: Exception) {
        ToolOutput(false, "لم يتم تشغيل Workflow: ${e.message?.take(180)}")
    }
}