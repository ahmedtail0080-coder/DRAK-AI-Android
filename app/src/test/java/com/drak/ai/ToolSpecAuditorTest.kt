package com.drak.ai

import com.drak.ai.brain.ToolSpecAuditor
import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import com.drak.ai.tools.defaultTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSpecAuditorTest {
    @Test fun allFortyDefaultToolsPassSchemaAndApprovalGovernance() {
        val tools = defaultTools()
        val report = ToolSpecAuditor.inspect(tools.map { it.spec })
        assertEquals(40, report.totalTools)
        assertEquals(40, report.validSchemas)
        assertEquals(40, report.toolsWithVerification)
        assertEquals(report.elevatedRiskTools, report.elevatedRiskWithApproval)
        assertTrue("default tool specs must have no audit errors: ${report.findings}", report.passed)
    }

    @Test fun mediumAndHighRiskToolsMustRequireApproval() {
        val tool = ToolSpec(
            name = "unsafe_write",
            description = "test",
            schemaJson = """{"type":"object","properties":{},"required":[]}""",
            risk = Risk.HIGH,
            requiresApproval = false,
            verification = "checked",
        )
        val report = ToolSpecAuditor.inspect(listOf(tool))
        assertEquals(1, report.errors)
        assertEquals("ELEVATED_RISK_WITHOUT_APPROVAL", report.findings.single().code)
    }

    @Test fun requiredFieldsMustExistInProperties() {
        val tool = ToolSpec(
            name = "bad_schema",
            description = "test",
            schemaJson = """{"type":"object","properties":{"path":{"type":"string"}},"required":["content"]}""",
            risk = Risk.LOW,
            readOnly = true,
        )
        val finding = ToolSpecAuditor.inspect(listOf(tool)).findings.single()
        assertEquals("INVALID_SCHEMA", finding.code)
        assertTrue(finding.detail.contains("content"))
    }

    @Test fun malformedAndUnsupportedPropertySchemasAreRejected() {
        val invalid = listOf(
            """{"type":"array","items":{"type":"string"}}""",
            """{"type":"object","properties":[],"required":[]}""",
            """{"type":"object","properties":{"x":{"type":"widget"}}}""",
            """{"type":"object","properties":{},"required":"x"}""",
            """{invalid""",
        )
        invalid.forEachIndexed { index, json ->
            val spec = ToolSpec("bad_$index", "test", json, Risk.LOW, readOnly = true)
            assertTrue("schema $index should fail", ToolSpecAuditor.inspect(listOf(spec)).findings.any { it.code == "INVALID_SCHEMA" })
        }
    }

    @Test fun duplicateNamesAndMissingVerificationAreSurfaced() {
        val first = ToolSpec("same", "one", """{"type":"object","properties":{}}""", Risk.LOW)
        val second = ToolSpec("same", "two", """{"type":"object","properties":{}}""", Risk.LOW)
        val report = ToolSpecAuditor.inspect(listOf(first, second))
        assertTrue(report.findings.any { it.code == "DUPLICATE_OR_EMPTY_NAME" })
        assertEquals(2, report.warnings)
        assertFalse(report.passed)
    }

    @Test fun jsonSchemaUnionTypesAndOptionalTypesRemainValid() {
        val nullable = ToolSpec(
            "nullable",
            "test",
            """{"type":"object","properties":{"value":{"type":["string","null"]},"freeForm":{"description":"no fixed type"}}}""",
            Risk.LOW,
            readOnly = true,
        )
        assertTrue(ToolSpecAuditor.inspect(listOf(nullable)).passed)
    }

    @Test fun readOnlyToolsDoNotNeedSideEffectVerification() {
        val spec = ToolSpec("read", "read", """{"type":"object","properties":{}}""", Risk.LOW, readOnly = true)
        val report = ToolSpecAuditor.inspect(listOf(spec))
        assertTrue(report.passed)
        assertEquals(0, report.errors)
    }
}
