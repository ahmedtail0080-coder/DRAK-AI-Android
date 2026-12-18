package com.drak.ai.tools

import com.drak.ai.tools.impl.*
import com.drak.ai.workspace.tools.*
import com.drak.ai.github.ListGitHubRepositoriesTool
import com.drak.ai.github.ListGitHubWorkflowRunsTool
import com.drak.ai.github.DispatchGitHubWorkflowTool

/** The complete allow-list. Add a new tool by writing a [Tool] class and listing it here (or via an extension). */
fun defaultTools(): List<Tool> = listOf(
    SearchAppsTool(), OpenAppTool(), CreateNoteTool(), SearchNotesTool(), OpenSettingsTool(), DeviceInfoTool(),
    CreateTaskTool(), ListTasksTool(), SetTimerTool(), PrepareSmsTool(), SaveMemoryTool(), SearchMemoryTool(),
    ListProjectFilesTool(), ReadProjectFileTool(), CreateProjectFileTool(), WriteProjectFileTool(),
    ListProjectCheckpointsTool(), RestoreProjectCheckpointTool(),
    ListGitHubRepositoriesTool(), ListGitHubWorkflowRunsTool(), DispatchGitHubWorkflowTool(),
)
