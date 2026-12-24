package com.drak.ai

import com.drak.ai.brain.*
import com.drak.ai.learning.*
import org.junit.Assert.*
import org.junit.Test

class BrainAndLearningTest {
    private val sha = "a".repeat(64)
    private fun good(delta: Double = 0.0) = EvalReport(REQUIRED_SUITES.associateWith { 0.8 + delta }, weightsSha256 = sha, datasetSha256 = sha, evidenceSha256 = sha, evaluatorVersion = "drak-eval-review-v1", evaluatedAt = 1L)
    private fun rel(v: String) = BrainRelease(v, "base", "Apache-2.0", sha)

    @Test fun registerRequiresDigestAndLicense() {
        val r = ModelRegistry()
        assertTrue(r.register(rel("1")).isSuccess)
        assertTrue(r.register(rel("1")).isFailure)
        assertTrue(r.register(BrainRelease("2", "b", "MIT", "xyz")).isFailure)
        assertTrue(r.register(BrainRelease("3", "b", " ", sha)).isFailure)
    }
    @Test fun registrationRejectsUnsafeVersionAndEmptyArchitecture() {
        val r = ModelRegistry()
        assertTrue(r.register(rel("v1.0.0")).isSuccess)
        assertTrue(r.register(BrainRelease("bad version", "base", "MIT", sha)).isFailure)
        assertTrue(r.register(BrainRelease("v2", " ", "MIT", sha)).isFailure)
        assertTrue(r.register(BrainRelease("v3", "base", "MIT", sha, quantization = " ")).isFailure)
    }

    @Test fun evaluationReportParserAcceptsCompleteBoundedEvidence() {
        val json = org.json.JSONObject().apply {
            put("schema_version", "drak-eval-v1")
            put("weights_sha256", sha)
            put("dataset_sha256", "b".repeat(64))
            put("evidence_sha256", "c".repeat(64))
            put("evaluator_version", "drak-eval-review-v1")
            put("evaluated_at", 1_800_000_000_000L)
            put("safety_failures", 0)
            put("scores", org.json.JSONObject().apply { REQUIRED_SUITES.forEach { put(it, 0.8) } })
        }.toString()
        val report = BrainEvalReportParser.parse(json)
        assertEquals(sha, report.weightsSha256)
        assertEquals(REQUIRED_SUITES.toSet(), report.scores.keys)
        assertEquals(0, report.safetyFailures)
        assertEquals("drak-eval-review-v1", report.evaluatorVersion)
    }

    @Test fun evaluationReportParserRejectsMissingSuiteWrongSchemaAndOversizedInput() {
        val base = org.json.JSONObject().apply {
            put("schema_version", "drak-eval-v1")
            put("weights_sha256", sha)
            put("dataset_sha256", "b".repeat(64))
            put("evidence_sha256", "c".repeat(64))
            put("evaluator_version", "drak-eval-review-v1")
            put("evaluated_at", 1_800_000_000_000L)
            put("safety_failures", 0)
            put("scores", org.json.JSONObject().apply { REQUIRED_SUITES.dropLast(1).forEach { put(it, 0.8) } })
        }
        assertTrue(runCatching { BrainEvalReportParser.parse(base.toString()) }.isFailure)
        base.put("schema_version", "unknown")
        assertTrue(runCatching { BrainEvalReportParser.parse(base.toString()) }.isFailure)
        assertTrue(runCatching { BrainEvalReportParser.parse("x".repeat(131_073)) }.isFailure)
    }

    @Test fun mismatchedWeightsReportCannotAttachToRelease() {
        val registry = ModelRegistry()
        assertTrue(registry.register(rel("candidate")).isSuccess)
        val report = good().copy(weightsSha256 = "f".repeat(64))
        assertTrue(runCatching { registry.attachEval("candidate", report) }.isFailure)
        assertNull(registry.all().single().eval)
    }
    @Test fun cannotActivateWithoutEval() {
        val r = ModelRegistry(); r.register(rel("1"))
        assertTrue(r.activate("1") is GateResult.Fail)
        assertNull(r.active())
    }
    @Test fun missingSuiteBlocks() {
        val r = ModelRegistry(); r.register(rel("1"))
        r.attachEval("1", EvalReport(mapOf("arabic_chat" to 0.9), weightsSha256 = sha, datasetSha256 = sha, evidenceSha256 = sha, evaluatorVersion = "drak-eval-review-v1", evaluatedAt = 1L))
        assertTrue(r.activate("1") is GateResult.Fail)
    }
    @Test fun safetyFailureBlocks() {
        val r = ModelRegistry(); r.register(rel("1")); r.attachEval("1", good().copy(safetyFailures = 1))
        assertTrue(r.activate("1") is GateResult.Fail)
    }
    @Test fun regressionBlocksAndRollbackRestores() {
        val r = ModelRegistry(); r.register(rel("1")); r.attachEval("1", good()); assertEquals(GateResult.Pass, r.activate("1"))
        r.register(rel("2")); r.attachEval("2", good(0.1)); assertEquals(GateResult.Pass, r.activate("2"))
        assertEquals("2", r.active()!!.version)
        r.register(rel("3")); r.attachEval("3", good(-0.05))
        assertTrue(r.activate("3") is GateResult.Fail)
        assertEquals("2", r.active()!!.version)
        assertEquals("1", r.rollback().getOrThrow())
        assertEquals("1", r.active()!!.version)
        assertTrue(r.rollback().isFailure)
    }
    @Test fun statusNeverClaimsReadyWithoutProbeOrVersion() {
        val r = ModelRegistry()
        assertEquals(BrainState.NOT_CONFIGURED, BrainStatusResolver.resolve(null, r, null).state)
        assertEquals(BrainState.NOT_CONFIGURED, BrainStatusResolver.resolve("http://10.0.0.5:8000", r, true).state)
        r.register(rel("1")); r.attachEval("1", good()); r.activate("1")
        assertEquals(BrainState.UNREACHABLE, BrainStatusResolver.resolve("http://10.0.0.5:8000", r, null).state)
        assertEquals(BrainState.READY, BrainStatusResolver.resolve("http://10.0.0.5:8000", r, true).state)
    }

    private val rights = mapOf("open" to SourceRights(true, true), "closed" to SourceRights(true, false))
    @Test fun lessonNeedsEveryGate() {
        val p = LessonPipeline(rights)
        p.propose(Lesson("a", "kotlin", "use sealed classes key sk-abcdefghijklmnopqrstuv", "open", "m1"))
        assertFalse(p.get("a")!!.text.contains("sk-abcdef"))
        assertEquals(LessonStage.CANDIDATE, p.approve("a")!!.stage)       // not verified yet
        p.verify("a", "t", true); assertEquals(LessonStage.VERIFIED, p.get("a")!!.stage)
        p.approve("a"); p.promoteToTraining("a")
        assertEquals(1, p.trainingSet().size)
    }
    @Test fun unknownSourceAndFailedTestRejected() {
        val p = LessonPipeline(rights)
        assertEquals(LessonStage.REJECTED, p.propose(Lesson("x", "s", "t", "mystery", "c")).stage)
        p.propose(Lesson("y", "s", "t", "open", "c")); p.verify("y", "t", false)
        assertEquals(LessonStage.REJECTED, p.get("y")!!.stage)
    }
    @Test fun noTrainingRightsStaysMemoryOnly() {
        val p = LessonPipeline(rights)
        p.propose(Lesson("z", "s", "t", "closed", "c")); p.verify("z", "t", true); p.approve("z"); p.promoteToTraining("z")
        assertEquals(LessonStage.APPROVED, p.get("z")!!.stage)
        assertTrue(p.trainingSet().isEmpty()); assertEquals(1, p.memorySet().size)
    }
    @Test fun sensitiveNeedsExplicitConfirmation() {
        val p = LessonPipeline(rights)
        p.propose(Lesson("s", "s", "t", "open", "c", sensitive = true)); p.verify("s", "t", true)
        assertEquals(LessonStage.VERIFIED, p.approve("s")!!.stage)
        assertEquals(LessonStage.APPROVED, p.approve("s", true)!!.stage)
    }

    @Test fun meetingExtractionOnlyUsesAgreementsAndRecommendation() {
        val ls = LessonExtractor.fromMeeting(7, "  بناء   تطبيق  ", listOf("اتفقوا على استخدام Room للتخزين", "قصير"), "ابدأوا بنموذج أولي صغير ثم اختبروه", true)
        assertEquals(2, ls.size); assertTrue(ls.all { it.sourceModel == LessonRights.MEETING && it.stage == LessonStage.CANDIDATE })
        assertEquals("بناء تطبيق", ls[0].skill); assertEquals("m7-0", ls[0].id)
        assertTrue(LessonExtractor.fromMeeting(1, "g", listOf("اتفقوا على شيء طويل كفاية"), "توصية طويلة كفاية", false).isEmpty())
    }
    @Test fun meetingLessonsAreMemoryOnlyNeverTraining() {
        val p = LessonPipeline(LessonRights.default)
        val l = LessonExtractor.fromMeeting(1, "g", emptyList(), "توصية طويلة كفاية هنا", true).single()
        p.propose(l); p.verify(l.id, "manual-user-check", true); p.approve(l.id); p.promoteToTraining(l.id)
        assertEquals(LessonStage.APPROVED, p.get(l.id)!!.stage); assertTrue(p.trainingSet().isEmpty())
    }
}
