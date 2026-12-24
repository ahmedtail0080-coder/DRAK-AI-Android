package com.drak.ai

import com.drak.ai.ai.ToolWorkflowPlanParser
import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import com.drak.ai.tools.objectSchema
import com.drak.ai.tools.WorkflowValue
import org.junit.Assert.*
import org.junit.Test

class ToolWorkflowPlanParserTest {
    private val specs = listOf(
        ToolSpec(
            name = "project.generate",
            description = "Generate a project source description",
            schemaJson = objectSchema(
                Triple("brief", "string", "Project brief"),
                Triple("offline", "boolean", "Offline support"),
                Triple("maxFiles", "integer", "Maximum generated files"),
                required = listOf("brief"),
            ),
            risk = Risk.LOW,
            readOnly = true,
        ),
        ToolSpec(
            name = "project.build",
            description = "Build a project",
            schemaJson = objectSchema(
                Triple("source", "string", "Source returned by the generator"),
                required = listOf("source"),
            ),
            risk = Risk.HIGH,
        ),
    )

    @Test fun parsesTypedArgumentsAndReferencesEarlierStep() {
        val raw = """
            {
              "title":"إنشاء تطبيق",
              "steps":[
                {"id":"generate","tool":"project.generate","arguments":{"brief":"تطبيق ملاحظات","offline":true,"maxFiles":8}},
                {"id":"build","tool":"project.build","arguments":{"source":{"${'},"dependsOn":["generate"]}
              ]
            }
        """.trimIndent()

        val p = ToolWorkflowPlanParser.parse(raw, "createApp", specs)
        assertEquals("إنشاء تطبيق", p.title)
        assertEquals(2, p.steps.size)
        assertEquals(WorkflowValue.Text("تطبيق ملاحظات"), p.steps[0].arguments["brief"])
        assertEquals(WorkflowValue.Flag(true), p.steps[0].arguments["offline"])
        assertEquals(WorkflowValue.Whole(8), p.steps[0].arguments["maxFiles"])
        assertEquals(WorkflowValue.FromStep("generate"), p.steps[1].arguments["source"])
        assertEquals(setOf("generate"), p.steps[1].dependsOn)
    }

    @Test fun unknownOrDisabledToolIsRejected() {
        val raw = """{"title":"x","steps":[{"id":"one","tool":"shell.exec","arguments":{}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs) }.exceptionOrNull()!!.message!!.contains("غير موجودة"))
    }

    @Test fun requiredArgumentsMustBePresent() {
        val raw = """{"title":"x","steps":[{"id":"one","tool":"project.build","arguments":{}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs) }.exceptionOrNull()!!.message!!.contains("ناقصة"))
    }

    @Test fun argumentTypesAndUnknownKeysAreRejected() {
        val wrongType = """{"title":"x","steps":[{"id":"one","tool":"project.generate","arguments":{"brief":42}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(wrongType, "plan", specs) }.isFailure)

        val unknownKey = """{"title":"x","steps":[{"id":"one","tool":"project.generate","arguments":{"brief":"ok","danger":"no"}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(unknownKey, "plan", specs) }.exceptionOrNull()!!.message!!.contains("غير معروفة"))
    }

    @Test fun forwardStepReferenceIsRejected() {
        val raw = """
            {"title":"x","steps":[
              {"id":"build","tool":"project.build","arguments":{"source":{"$fromStep":"generate"}}},
              {"id":"generate","tool":"project.generate","arguments":{"brief":"x"}}
            ]}
        """.trimIndent()
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs) }.exceptionOrNull()!!.message!!.contains("غير سابقة"))
    }

    @Test fun invalidJsonAndTooManyStepsAreRejected() {
        assertTrue(runCatching { ToolWorkflowPlanParser.parse("not json", "plan", specs) }.isFailure)
        val raw = """{"title":"x","steps":[{"id":"a","tool":"project.generate","arguments":{"brief":"a"}},{"id":"b","tool":"project.generate","arguments":{"brief":"b"}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs, maxSteps = 1) }.isFailure)
    }
}
}fromStep":"generate"}},"dependsOn":["generate"]}
              ]
            }
        """.trimIndent()

        val p = ToolWorkflowPlanParser.parse(raw, "createApp", specs)
        assertEquals("إنشاء تطبيق", p.title)
        assertEquals(2, p.steps.size)
        assertEquals(WorkflowValue.Text("تطبيق ملاحظات"), p.steps[0].arguments["brief"])
        assertEquals(WorkflowValue.Flag(true), p.steps[0].arguments["offline"])
        assertEquals(WorkflowValue.Whole(8), p.steps[0].arguments["maxFiles"])
        assertEquals(WorkflowValue.FromStep("generate"), p.steps[1].arguments["source"])
        assertEquals(setOf("generate"), p.steps[1].dependsOn)
    }

    @Test fun unknownOrDisabledToolIsRejected() {
        val raw = """{"title":"x","steps":[{"id":"one","tool":"shell.exec","arguments":{}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs) }.exceptionOrNull()!!.message!!.contains("غير موجودة"))
    }

    @Test fun requiredArgumentsMustBePresent() {
        val raw = """{"title":"x","steps":[{"id":"one","tool":"project.build","arguments":{}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs) }.exceptionOrNull()!!.message!!.contains("ناقصة"))
    }

    @Test fun argumentTypesAndUnknownKeysAreRejected() {
        val wrongType = """{"title":"x","steps":[{"id":"one","tool":"project.generate","arguments":{"brief":42}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(wrongType, "plan", specs) }.isFailure)

        val unknownKey = """{"title":"x","steps":[{"id":"one","tool":"project.generate","arguments":{"brief":"ok","danger":"no"}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(unknownKey, "plan", specs) }.exceptionOrNull()!!.message!!.contains("غير معروفة"))
    }

    @Test fun forwardStepReferenceIsRejected() {
        val raw = """
            {"title":"x","steps":[
              {"id":"build","tool":"project.build","arguments":{"source":{"${'}},
              {"id":"generate","tool":"project.generate","arguments":{"brief":"x"}}
            ]}
        """.trimIndent()
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs) }.exceptionOrNull()!!.message!!.contains("غير سابقة"))
    }

    @Test fun invalidJsonAndTooManyStepsAreRejected() {
        assertTrue(runCatching { ToolWorkflowPlanParser.parse("not json", "plan", specs) }.isFailure)
        val raw = """{"title":"x","steps":[{"id":"a","tool":"project.generate","arguments":{"brief":"a"}},{"id":"b","tool":"project.generate","arguments":{"brief":"b"}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs, maxSteps = 1) }.isFailure)
    }
}
}fromStep":"generate"}}},
              {"id":"generate","tool":"project.generate","arguments":{"brief":"x"}}
            ]}
        """.trimIndent()
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs) }.exceptionOrNull()!!.message!!.contains("غير سابقة"))
    }

    @Test fun invalidJsonAndTooManyStepsAreRejected() {
        assertTrue(runCatching { ToolWorkflowPlanParser.parse("not json", "plan", specs) }.isFailure)
        val raw = """{"title":"x","steps":[{"id":"a","tool":"project.generate","arguments":{"brief":"a"}},{"id":"b","tool":"project.generate","arguments":{"brief":"b"}}]}"""
        assertTrue(runCatching { ToolWorkflowPlanParser.parse(raw, "plan", specs, maxSteps = 1) }.isFailure)
    }
}
