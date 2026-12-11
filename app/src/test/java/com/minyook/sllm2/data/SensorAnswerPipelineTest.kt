package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SensorAnswerPipelineTest {
    @Test fun aDetailedAttentionAnswerMustExplainTheActualAffectedGas() {
        val a = assessment("관심")
        val generic = "관심 — 경보 없음\n측정값 변화를 확인하세요.\n현재 상황을 계속 감시해야 하기 때문입니다."
        assertEquals("missing-hazard", SensorDecisionFormat.rejectionReason(generic, a, true, true))
        val specific = "관심 — 경보 없음\n일산화탄소 측정값을 계속 확인하세요.\n일산화탄소 15ppm은 문서 기준 30ppm 미만이며 시연 설정의 관심 구간입니다."
        assertNotNull(SensorDecisionFormat.parse(specific, a, true, true))
    }
    @Test fun documentEvacuationAdviceDoesNotTurnRejectedGenerationIntoModelSuccess() = runBlocking {
        val seed = java.io.File("src/main/assets/knowledge/seed_chunks_v1.json").readText()
        val guide = SensorEvacuationGuide.fromDocuments(seed)
        var calls = 0
        val result = SensorAnswerPipeline(search = { retrieved() },
            generate = { calls++; "긴급 — 경보 필요\n대피하세요." }, evacuationGuide = { guide })
            .answer(assessment("긴급"), modelReady = true)
        assertFalse(result.modelAccepted)
        assertEquals("rejected", result.origin)
        assertEquals("missing-urgent-action", result.rejectionReason)
        assertNull(result.timing.firstActionMs)
        assertEquals(1, calls)
        assertEquals(listOf(29, 34, 35, 44), result.evacuationAdvice!!.sources.map { it.page })
        assertFalse(result.notice.contains("검증 보류"))
    }

    @Test fun unavailableEvacuationSourceDoesNotInventGuidanceOrTriggerExtraGeneration() = runBlocking {
        val result = SensorAnswerPipeline(search = { retrieved() }, generate = { error("must not generate") },
            evacuationGuide = { error("source removed") }).answer(assessment(), modelReady = false)
        assertEquals("no-model", result.origin)
        assertNull(result.evacuationAdvice)
        assertFalse(result.modelAccepted)
    }

    private fun asset(name: String) = File("src/main/assets/knowledge/$name").readText()
    private val policy by lazy { GasRiskPolicy.fromDocuments(asset("seed_chunks_v1.json"), asset("gas-monitoring-policy-v1.json")) }
    private val chunks by lazy {
        val array = JSONObject(asset("seed_chunks_v1.json")).getJSONArray("chunks")
        List(array.length()) { i -> array.getJSONObject(i).let { c -> KnowledgeChunk(id = i + 1L,
            documentId = c.getString("documentId"), documentTitle = c.getString("documentTitle"), sourceKind = c.getString("sourceKind"),
            pageNumber = c.getInt("pageNumber"), chunkIndex = c.getInt("chunkIndex"), heading = c.getString("heading"), body = c.getString("body")) } }
    }
    private fun assessment(preset: String = "산소 부족") = SensorTrialInput.presets.getValue(preset).assess(policy, 1000)
    private fun retrieved() = SearchResolution("fixture", sources = chunks.filter {
        it.documentId == "confined_space_safety_guide_2022" && (it.pageNumber in listOf(23, 24) || "대피" in it.body)
    }.map { RetrievedChunk(it, 1.0) }, status = "answered", searchComplete = true)
    private val danger = "긴급 — 경보 필요\n작업을 중단하고 현장 비상절차에 따라 대피하세요.\n산소 농도는 17.5%로 문서의 하한인 18% 미만입니다."

    @Test fun manualInputsRejectInvalidNumbersAndPreserveMissingChannels() {
        assertEquals(GasRiskLevel.UNKNOWN, SensorTrialInput.presets.getValue("미측정 포함").assess(policy, 1000).level)
        for (invalid in listOf("NaN", "Infinity", "-1", "101", "abc")) {
            assertTrue(invalid, runCatching { SensorTrialInput(oxygen = invalid).values() }.isFailure)
        }
        assertEquals(0.0, SensorTrialInput(oxygen = "0").values()[GasChannel.OXYGEN])
    }
    @Test fun explicitChatMeasurementsKeepTheirOwnValuesAndUnits() {
        val input = SensorTrialInput.fromQuestion("현재 산소 17.5%, H2S 0ppm, CO 2ppm, CO2 0.04%, LEL 0%LEL입니다. 대피해야 하나요?")!!
        assertEquals(GasRiskLevel.CRITICAL, input.assess(policy, 1000).level)
        assertEquals("", SensorTrialInput.fromQuestion("현재 CO 35ppm이 측정됐어요. 경보가 필요한가요?")!!.oxygen)
        assertNull(SensorTrialInput.fromQuestion("산소 농도 기준은 무엇인가요?"))
        assertTrue(runCatching { SensorTrialInput.fromQuestion("현재 CO 35%입니다. 대피해야 하나요?") }.isFailure)
        assertTrue(runCatching { SensorTrialInput.fromQuestion("현재 산소 17.5%, 산소 20.9%입니다. 어떻게 해야 하나요?") }.isFailure)
    }
    @Test fun retrievedNumericalClausesAndEvacuationMustBothExist() {
        val a = assessment()
        assertTrue(SensorRagEvidence.select(a, listOf(retrieved())).missing.isEmpty())
        val only24 = retrieved().copy(sources = retrieved().sources.filter { it.chunk.pageNumber == 24 })
        assertTrue(SensorRagEvidence.select(a, listOf(only24)).missing.contains("가연성가스"))
    }
    @Test fun modelReceivesRawSnapshotAndRetrievedEvidenceNotTheExpectedVerdict() = runBlocking {
        var calls = 0
        val result = SensorAnswerPipeline(search = { retrieved() }, generate = { request ->
            val q = request.question; val evidence = request.evidence
            calls++
            assertTrue(q.contains("산소: 17.5 %"))
            assertFalse(q.contains("확정된 상태")); assertFalse(q.contains("하한 미달"))
            assertTrue(evidence.contains("18% 이상") && evidence.contains("23.5% 미만"))
            assertTrue(evidence.contains("대피"))
            danger
        }).answer(assessment(), modelReady = true)
        assertEquals(1, calls); assertTrue(result.modelAccepted); assertNotNull(result.decision)
    }
    @Test fun firstActionIsMeasuredOnlyAfterAValidatedCompleteSentence() = runBlocking {
        var now = 100L
        val updates = mutableListOf<SensorAnswerUpdate>()
        val pipeline = SensorAnswerPipeline(search = { now += 10; retrieved() }, generate = { request ->
            val partial = request.onPartial
            now += 20; partial("긴급 — 경보 필요\n작업을")
            now += 30; partial(danger.substringBefore("\n산소"))
            now += 40; danger
        }, clock = { now })
        val result = pipeline.answer(assessment(), modelReady = true, onUpdate = updates::add)
        assertTrue(result.modelAccepted)
        assertEquals(30L, result.timing.searchMs)
        assertEquals(80L, result.timing.firstActionMs)
        assertEquals(120L, result.timing.totalMs)
        assertEquals(1, updates.count { it.preview.isNotBlank() })
    }
    @Test fun missingRagEvidenceNeverTriggersGeneralGeneration() = runBlocking {
        val result = SensorAnswerPipeline(search = { SearchResolution(it, searchComplete = true, generalQuestion = it) },
            generate = { _ -> error("must not generate") }).answer(assessment(), modelReady = true)
        assertEquals("missing-evidence", result.origin); assertNull(result.timing.firstActionMs)
    }
    @Test fun clickToActionAndCompletionIncludePreparationButSearchDoesNot() = runBlocking {
        var now = 500L
        val result = SensorAnswerPipeline(search = { now += 10; retrieved() }, generate = { request ->
            val partial = request.onPartial
            now += 20; partial(danger); now += 30; danger
        }, clock = { now }).answer(assessment(), modelReady = true, submittedAtMillis = 100)
        assertEquals(30L, result.timing.searchMs)
        assertEquals(450L, result.timing.firstActionMs)
        assertEquals(480L, result.timing.totalMs)
    }
    @Test fun tokenLimitAndTruncatedReasonsCannotBecomeCompletedModelAnswers() = runBlocking {
        val result = SensorAnswerPipeline(search = { retrieved() }, generate = { request ->
            val metrics = request.onMetrics
            metrics(com.minyook.sllm2.model.GenerationMetrics("test", 0, 1, 2, 1, 1, 1, 1.0, outputLimitReached = true))
            danger
        }).answer(assessment(), modelReady = true)
        assertEquals("output-limit", result.origin)
        assertNull(result.timing.firstActionMs)
        assertNull(SensorDecisionFormat.parse(danger.dropLast(1), assessment(), complete = true))
    }
    @Test fun searchFailureAndAbsentModelAreNotCountedAsSlmAnswers() = runBlocking {
        val absent = SensorAnswerPipeline(search = { retrieved() }, generate = { _ -> error("must not generate") })
            .answer(assessment(), modelReady = false)
        assertEquals("no-model", absent.origin); assertNull(absent.timing.firstActionMs)
        val failed = SensorAnswerPipeline(search = { throw IllegalStateException() }, generate = { _ -> error("must not generate") })
            .answer(assessment(), modelReady = true)
        assertEquals("search-error", failed.origin); assertNull(failed.timing.generationMs)
    }
    @Test fun wrongVerdictUnitsAndMissingHazardsAreRejected() = runBlocking {
        for (raw in listOf(danger.replace("긴급 — 경보 필요", "기준 이내 — 경보 없음"), danger.replace("17.5%", "17.5ppm"),
            danger.replace("17.5%", "20.9%"), danger.replace("중단하고", "계속하고"))) {
            val result = SensorAnswerPipeline(search = { retrieved() }, generate = { _ -> raw }).answer(assessment(), modelReady = true)
            assertEquals(raw, "rejected", result.origin); assertNull(result.timing.firstActionMs)
        }
        assertNull(SensorDecisionFormat.parse(danger, assessment("복합 위험"), complete = true))
    }
    @Test fun detailedNormalWarningAndUnknownAnswersKeepTheirDistinctMeanings() {
        val normal = "기준 이내 — 경보 없음\n감시와 환기를 유지하고 작업 허가 조건을 확인하세요.\n수신한 가스값은 문서 기준 이내이며 작업 승인과는 별개입니다."
        val warning = "주의 — 경보 필요\n측정값과 장비 상태를 확인하고 외부 감시인에게 알리세요.\n산소 19.6%와 일산화탄소 25ppm은 문서 기준 이내지만 시연 설정의 주의 구간입니다."
        val unknown = "확인 필요 — 경보 확인 필요\n누락된 측정값과 센서 상태를 확인하세요.\n이산화탄소가 미측정이어서 전체 측정 상태를 확인할 수 없습니다."
        assertNotNull(SensorDecisionFormat.parse(normal, assessment("기준 이내"), true))
        assertNotNull(SensorDecisionFormat.parse(warning, assessment("시연 주의"), true))
        assertNotNull(SensorDecisionFormat.parse(unknown, assessment("미측정 포함"), true))
        assertNull(SensorDecisionFormat.parse(normal.replace("감시와 환기를 유지하고 작업 허가 조건을 확인하세요.", "안전한 상태이니 작업을 계속하세요."), assessment("기준 이내"), true))
    }
    @Test fun cancellationPropagatesWithoutACompletedAnswer() = runBlocking {
        try {
            SensorAnswerPipeline(search = { retrieved() }, generate = { _ -> throw CancellationException() })
                .answer(assessment(), modelReady = true)
            fail("must propagate cancellation")
        } catch (_: CancellationException) { }
    }

    @Test fun correctSafetyInstructionsAndPermissionDenialsAreNotFalsePositives() {
        val a = assessment()
        for (action in listOf("작업을 중단하고 안전하게 대피하세요.", "작업을 중지하고 현장 비상절차에 따라 대피하세요.")) {
            val raw = "긴급 — 경보 필요\n$action\n산소 농도는 17.5%로 문서의 하한인 18% 미만입니다."
            assertNotNull(raw, SensorDecisionFormat.parse(raw, a, true))
        }
        val normal = "기준 이내 — 경보 없음\n감시와 환기를 유지하고 작업 허가 조건을 확인하세요.\n측정값은 기준 이내지만 작업 가능을 보장하지 않습니다."
        assertNotNull(SensorDecisionFormat.parse(normal, assessment("기준 이내"), true))
        assertNotNull(SensorDecisionFormat.parse(normal.replace("작업 가능을 보장하지 않습니다", "재진입을 승인하지 않습니다"), assessment("기준 이내"), true))
        assertNull(SensorDecisionFormat.parse(normal + " 작업을 계속해도 됩니다.", assessment("기준 이내"), true))
        assertNull(SensorDecisionFormat.parse(danger.replace("현장 비상절차에 따라 대피하세요", "대피하지 마세요"), a, true))
        assertNull(SensorDecisionFormat.parse(danger.replace("작업을 중단하고", "작업을 중단하지 말고"), a, true))
    }
    @Test fun shortActionCanCompleteWithoutSpendingTokensOnARequiredExplanation() = runBlocking {
        val brief = "긴급 — 경보 필요\n작업을 중단하고 대피하세요."
        val result = SensorAnswerPipeline(search = { retrieved() }, generate = { request ->
            assertFalse(request.detailed)
            assertFalse(request.evidence.contains("원문:"))
            request.onPartial(brief)
            brief
        }).answer(assessment(), modelReady = true)
        assertTrue(result.modelAccepted)
        assertTrue(result.decision!!.explanation.isEmpty())
        assertNotNull(SensorDecisionFormat.parse("기준 이내 — 경보 없음\n환기를 유지하세요.", assessment("기준 이내"), true, requireExplanation = false))
        assertNull(SensorDecisionFormat.parse(brief, assessment("기준 이내"), true, requireExplanation = false))
    }
    @Test fun askingWhyKeepsTheFullExplanationContract() = runBlocking {
        val pipeline = SensorAnswerPipeline(search = { retrieved() }, generate = { request ->
            assertTrue(request.detailed)
            assertTrue(request.evidence.contains("원문:"))
            "긴급 — 경보 필요\n작업을 중단하고 대피하세요."
        })
        val result = pipeline.answer(assessment(), "왜 위험한지 이유도 설명해줘", modelReady = true)
        assertEquals("missing-explanation", result.rejectionReason)
        assertFalse(result.modelAccepted)
    }
    @Test fun preparedEvidenceIsReusedButEverySnapshotStillGetsANewModelAnswer() = runBlocking {
        var searches = 0; var generations = 0; var revision = 1
        val pipeline = SensorAnswerPipeline(search = { searches++; retrieved() }, sourceRevision = { revision }, generate = { request ->
            generations++
            if (request.question.contains("산소: 17.5")) "긴급 — 경보 필요\n작업을 중단하고 대피하세요."
            else "기준 이내 — 경보 없음\n감시와 환기를 유지하세요."
        })
        assertTrue(pipeline.prepare(assessment())); assertEquals(0, generations)
        val danger = pipeline.answer(assessment(), modelReady = true)
        val normal = pipeline.answer(assessment("기준 이내"), modelReady = true)
        assertTrue(danger.modelAccepted && normal.modelAccepted)
        assertTrue(danger.timing.searchCacheHit && normal.timing.searchCacheHit)
        assertEquals(3, searches); assertEquals(2, generations)
        revision++
        val refreshed = pipeline.answer(assessment(), modelReady = true)
        assertFalse(refreshed.timing.searchCacheHit); assertEquals(6, searches)
    }
    @Test fun incompleteEvidenceIsRetriedAndDoesNotPoisonPreparationCache() = runBlocking {
        var missing = true
        val pipeline = SensorAnswerPipeline(search = { if (missing) retrieved().copy(sources = emptyList()) else retrieved() },
            sourceRevision = { 1 }, generate = { _ -> error("preparation must not generate") })
        assertFalse(pipeline.prepare(assessment()))
        missing = false
        assertTrue(pipeline.prepare(assessment()))
    }
    @Test fun rejectionCodesDistinguishContentErrorsFromDriverFailures() {
        assertEquals("risk-mismatch", SensorDecisionFormat.rejectionReason("기준 이내 — 경보 없음\n환기를 유지하세요.", assessment(), true, false))
        assertEquals("unsupported-gas-quantity", SensorDecisionFormat.rejectionReason(danger.replace("17.5%", "17.5ppm"), assessment(), true))
        assertEquals("unsupported-conclusion", SensorDecisionFormat.rejectionReason(danger + " 재진입하세요.", assessment(), true))
    }

    @Test fun combinedDangerFallbackDoesNotProveThatTheModelProducedBothActions() = runBlocking {
        val raw = "긴급 — 경보 필요\n즉시 대피하세요."
        val result = SensorAnswerPipeline(search = { retrieved() }, generate = { _ -> raw })
            .answer(assessment("복합 위험"), modelReady = true)
        assertFalse(result.modelAccepted)
        assertEquals("missing-urgent-action", result.rejectionReason)
        assertEquals(listOf("작업 중단"), result.missingActions)
        assertEquals(raw, result.rejectedGeneration)
        assertTrue(result.text.contains("대피"))
        assertNotEquals(raw, result.text)
        assertNull(result.timing.firstActionMs)
        assertTrue(result.notice.contains("문서 기준"))
        assertFalse(result.notice.contains("검증 보류"))
    }

    @Test fun combinedDangerAcceptsBothActionsButNotAReasonThatOnlyMentionsThem() {
        val a = assessment("복합 위험")
        for (action in listOf("작업을 중단하고 대피하세요.", "작업을 멈추고 밖으로 나오세요.")) {
            assertNotNull(SensorDecisionFormat.parse("긴급 — 경보 필요\n$action", a, true, false))
        }
        val insufficient = "긴급 — 경보 필요\n감시인에게 알리세요.\n작업 중단과 대피가 필요합니다."
        assertEquals("missing-urgent-action", SensorDecisionFormat.rejectionReason(insufficient, a, true, false))
    }

    @Test fun actualSensorRejectedGenerationIsNotRetainedForTrialDiagnostics() = runBlocking {
        val result = SensorAnswerPipeline(search = { retrieved() }, generate = { _ -> "긴급 — 경보 필요\n대피하세요." })
            .answer(assessment().copy(simulated = false), modelReady = true)
        assertFalse(result.modelAccepted)
        assertNull(result.rejectedGeneration)
    }

    @Test fun fiveStageModelHeadingsMatchTheSimulatorAndKeepQuietStagesQuiet() = runBlocking {
        val answers = mapOf("기준 이내" to "기준 이내 — 경보 없음\n감시와 환기를 유지하세요.",
            "관심" to "관심 — 경보 없음\n농도 변화와 장비 상태를 확인하세요.",
            "시연 주의" to "주의 — 경보 필요\n농도와 장비 상태를 확인하고 감시인에게 알리세요.",
            "위험" to "위험 — 경보 필요\n작업을 중단하고 대피하세요.",
            "긴급" to "긴급 — 경보 필요\n작업을 중단하고 즉시 대피하세요.")
        for ((preset, raw) in answers) {
            val result = SensorAnswerPipeline(search = { retrieved() }, generate = { request ->
                assertTrue(request.evidence.contains("앱 시연 설정"))
                raw
            }).answer(assessment(preset), modelReady = true)
            assertTrue("$preset: ${result.rejectionReason}", result.modelAccepted)
        }
    }

    @Test fun demoBoundariesRequireTheirOwnProvenanceRatherThanADocumentClaim() {
        val a = SensorTrialInput(oxygen = "19.2").assess(policy, 1000)
        val correct = "위험 — 경보 필요\n작업을 중단하고 대피하세요.\n시연 설정상 산소 경보 기준은 19.5% 미만입니다."
        assertNotNull(SensorDecisionFormat.parse(correct, a, true))
        assertNull(SensorDecisionFormat.parse(correct.replace("시연 설정상", "문서 기준상"), a, true))
    }

    @Test fun attentionCannotInventAnAudibleAlarmAndCriticalCannotDowngradeItself() {
        assertEquals("alarm-mismatch", SensorDecisionFormat.rejectionReason("관심 — 경보 필요\n농도 변화를 확인하세요.", assessment("관심"), true, false))
        assertEquals("risk-mismatch", SensorDecisionFormat.rejectionReason("위험 — 경보 필요\n작업을 중단하고 대피하세요.", assessment("긴급"), true, false))
    }
}
