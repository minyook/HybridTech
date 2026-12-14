package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Contract tests use a model double. They are not EXAONE quality or latency measurements. */
class SensorGroundedContextTest {
    private fun asset(name: String) = File("src/main/assets/knowledge/$name").readText()
    private val policy by lazy { GasRiskPolicy.fromDocuments(asset("seed_chunks_v1.json"), asset("gas-monitoring-policy-v1.json")) }
    private fun assessment(name: String) = SensorTrialInput.presets.getValue(name).assess(policy, 1000)
    private fun retrieved(): SearchResolution {
        val rows = JSONObject(asset("seed_chunks_v1.json")).getJSONArray("chunks")
        val chunks = (0 until rows.length()).map { rows.getJSONObject(it) }.filter {
            it.getString("documentId") == "confined_space_safety_guide_2022" &&
                (it.getInt("pageNumber") in listOf(23, 24) || "대피" in it.getString("body"))
        }.mapIndexed { i, c -> RetrievedChunk(KnowledgeChunk(i + 1L, c.getString("documentId"), c.getString("documentTitle"),
            c.getString("sourceKind"), c.getInt("pageNumber"), c.getInt("chunkIndex"), c.getString("heading"), c.getString("body")), 1.0) }
        return SearchResolution("fixture", sources = chunks, status = "answered", searchComplete = true)
    }
    private fun pipeline(generate: suspend (SensorGenerationRequest) -> String) = SensorAnswerPipeline(
        search = { retrieved() }, generate = generate, defaultMode = SensorAnswerMode.GROUNDED)

    @Test fun compositeFactsKeepAllFiveValuesCriteriaAndCausalGases() {
        val a = assessment("복합 위험")
        val facts = SensorGroundedContext.facts(a)
        assertEquals("긴급", facts.getString("confirmedVerdict"))
        assertEquals(5, facts.getJSONArray("causeGases").length())
        assertEquals(listOf(17.5, 12.0, 35.0, 1.6, 12.0), (0..4).map { facts.getJSONArray("measurements").getJSONObject(it).getDouble("value") })
        val oxygen = facts.getJSONArray("measurements").getJSONObject(0)
        assertEquals("below_lower", oxygen.getString("documentRelation"))
        assertEquals(18.0, oxygen.getDouble("documentLowerInclusive"), 0.0)
        assertEquals("confined_space_safety_guide_2022", oxygen.getJSONObject("source").getString("documentId"))
        assertEquals(24, oxygen.getJSONObject("source").getInt("page"))
        assertTrue(facts.getJSONArray("requiredActions").toString().contains("대피"))
    }

    @Test fun missingMeasurementStaysNullInsteadOfBecomingANormalDefault() {
        val facts = SensorGroundedContext.facts(assessment("미측정 포함"))
        assertEquals("확인 필요", facts.getString("confirmedVerdict"))
        val co2 = (0..4).map { facts.getJSONArray("measurements").getJSONObject(it) }.single { it.getString("gas") == "이산화탄소" }
        assertTrue(co2.isNull("value"))
        assertEquals("unmeasured", co2.getString("documentRelation"))
    }

    @Test fun earlyDemoAlarmDoesNotBecomeADocumentLimitViolation() {
        val a = SensorTrialInput.presets.getValue("기준 이내").change(GasChannel.OXYGEN, "19.2").assess(policy, 1000)
        val facts = SensorGroundedContext.facts(a)
        assertEquals("위험", facts.getString("confirmedVerdict"))
        assertEquals("within_document_bounds", facts.getJSONArray("measurements").getJSONObject(0).getString("documentRelation"))
        assertTrue(facts.getBoolean("simulated"))
    }

    @Test fun groundedAndIndependentInputsRemainDistinct() = runBlocking {
        val inputs = mutableListOf<SensorGenerationRequest>()
        val p = pipeline { inputs += it; "위험 — 경보 필요\n작업을 중단하고 대피하세요." }
        for (mode in SensorAnswerMode.entries) {
            val r = p.answer(assessment("위험"), modelReady = true, mode = mode)
            assertTrue(r.modelAccepted)
            assertEquals(mode, r.mode)
        }
        assertFalse(inputs.first().question.contains("confirmedVerdict"))
        assertTrue(inputs.last().question.contains("confirmedVerdict"))
        assertEquals(SensorAnswerMode.INDEPENDENT, inputs.first().mode)
        assertEquals(SensorAnswerMode.GROUNDED, inputs.last().mode)
    }

    @Test fun wrongVerdictIsRejectedEvenWhenConfirmedFactsWereSupplied() = runBlocking {
        val r = pipeline { "기준 이내 — 경보 없음\n측정을 유지하세요." }.answer(assessment("위험"), modelReady = true)
        assertEquals("risk-mismatch", r.rejectionReason)
        assertEquals(SensorAnswerMode.GROUNDED, r.mode)
        assertFalse(r.modelAccepted)
    }

    @Test fun inventedGasQuantityStillRejectsTheWholeModelAnswer() = runBlocking {
        val r = pipeline { "위험 — 경보 필요\n작업을 중단하고 대피하세요.\n일산화탄소는 99ppm으로 확인됐습니다." }
            .answer(assessment("위험"), "이유를 설명해 주세요.", modelReady = true)
        assertEquals("unsupported-gas-quantity", r.rejectionReason)
        assertFalse(r.modelAccepted)
        assertNull(r.timing.firstActionMs)
    }

    @Test fun supplyingRequiredActionsDoesNotExcuseTheirOmission() = runBlocking {
        val r = pipeline { "위험 — 경보 필요\n대피하세요." }.answer(assessment("위험"), modelReady = true)
        assertEquals("missing-urgent-action", r.rejectionReason)
        assertFalse(r.modelAccepted)
    }

    @Test fun absentModelIsNotCountedAsGroundedModelSuccess() = runBlocking {
        val r = pipeline { error("No generation without a model") }.answer(assessment("기준 이내"), modelReady = false)
        assertEquals("no-model", r.origin)
        assertEquals(SensorAnswerMode.GROUNDED, r.mode)
        assertFalse(r.modelAccepted)
    }

    @Test fun boundaryFactsKeepInclusiveLowerAndExclusiveUpperForEveryGas() {
        val cases = listOf(
            Triple(GasChannel.OXYGEN, "17.99", "below_lower"),
            Triple(GasChannel.OXYGEN, "18", "within_document_bounds"),
            Triple(GasChannel.OXYGEN, "23.49", "within_document_bounds"),
            Triple(GasChannel.OXYGEN, "23.5", "at_or_above_upper"),
            Triple(GasChannel.H2S, "9.99", "within_document_bounds"),
            Triple(GasChannel.H2S, "10", "at_or_above_upper"),
            Triple(GasChannel.CO, "29.99", "within_document_bounds"),
            Triple(GasChannel.CO, "30", "at_or_above_upper"),
            Triple(GasChannel.CO2, "1.49", "within_document_bounds"),
            Triple(GasChannel.CO2, "1.5", "at_or_above_upper"),
            Triple(GasChannel.LEL, "9.99", "within_document_bounds"),
            Triple(GasChannel.LEL, "10", "at_or_above_upper"),
        )
        for ((channel, input, expected) in cases) {
            val a = SensorTrialInput.presets.getValue("기준 이내").change(channel, input).assess(policy, 1000)
            val rows = SensorGroundedContext.facts(a).getJSONArray("measurements")
            val row = (0 until rows.length()).map { rows.getJSONObject(it) }.single { it.getString("gas") == channel.label }
            assertEquals("${channel.label}:$input", expected, row.getString("documentRelation"))
            assertEquals(channel.unit, row.getString("unit"))
        }
    }

    @Test fun confirmedFactsDoNotBypassMissingRagEvidence() = runBlocking {
        val r = SensorAnswerPipeline(search = { SearchResolution("fixture", status = "not-found") },
            generate = { error("Missing retrieved evidence must not start a model") }, defaultMode = SensorAnswerMode.GROUNDED)
            .answer(assessment("위험"), modelReady = true)
        assertEquals("missing-evidence", r.origin)
        assertFalse(r.modelAccepted)
    }
}
