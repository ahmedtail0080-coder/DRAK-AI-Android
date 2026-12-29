package com.drak.ai.tools

import com.drak.ai.tools.impl.*
import com.drak.ai.workspace.tools.*
import com.drak.ai.github.ListGitHubRepositoriesTool
import com.drak.ai.github.ListGitHubWorkflowRunsTool
import com.drak.ai.github.DispatchGitHubWorkflowTool

/** The complete allow-list. Add a new tool by writing a [Tool] class and listing it here (or via an extension). */
fun defaultTools(): List<Tool> = listOf(
    SearchAppsTool(), OpenAppTool(), CreateNoteTool(), SearchNotesTool(), OpenSettingsTool(), DeviceInfoTool(),
    CreateTaskTool(), ListTasksTool(), SetTimerTool(), SetAlarmTool(), PrepareSmsTool(), SaveMemoryTool(), SearchMemoryTool(),
    WebSearchTool(), ReadWebPageTool(), OpenUrlTool(), OpenMapsTool(), PrepareCallTool(), PrepareEmailTool(), ShareTextTool(), CreateCalendarEventTool(),
    ListProjectFilesTool(), ReadProjectFileTool(), CreateProjectFileTool(), WriteProjectFileTool(), ApplyProjectChangeTool(),
    ListProjectCheckpointsTool(), RestoreProjectCheckpointTool(),
    ListGitHubRepositoriesTool(), ListGitHubWorkflowRunsTool(), DispatchGitHubWorkflowTool(),
    com.drak.ai.github.ListGitHubCommitsTool(), com.drak.ai.github.ListGitHubPullRequestsTool(), com.drak.ai.github.ListGitHubFilesTool(), com.drak.ai.github.ReadGitHubFileTool(),
    com.drak.ai.github.GitHubRunDetailsTool(), com.drak.ai.github.DownloadGitHubArtifactTool(),
    com.drak.ai.github.CreateGitHubWorkBranchTool(),
    com.drak.ai.github.WriteGitHubWorkFileTool(),
    com.drak.ai.github.OpenGitHubDraftPullRequestTool(),
)
