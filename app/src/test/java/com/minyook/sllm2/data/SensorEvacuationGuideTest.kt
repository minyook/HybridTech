package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SensorEvacuationGuideTest {
    private val seed by lazy { File("src/main/assets/knowledge/seed_chunks_v1.json").readText() }
    private val policy by lazy { GasRiskPolicy.fromDocuments(seed, File("src/main/assets/knowledge/gas-monitoring-policy-v1.json").readText()) }
    private val guide by lazy { SensorEvacuationGuide.fromDocuments(seed) }
    private fun assessment(preset: String) = SensorTrialInput.presets.getValue(preset).assess(policy, 1000)

    @Test fun everyStageIncludesAllFiveExactConcentrationsAndUnits() {
        for ((preset, co) in listOf("기준 이내" to "2", "관심" to "15", "시연 주의" to "25", "위험" to "35", "긴급" to "220")) {
            val a = assessment(preset)
            val text = SensorResponseText.concentrations(a)
            assertTrue(preset, text.contains("O₂ ${number(a.channels.first().value!!)}%"))
            assertTrue(preset, text.contains("H₂S 0ppm"))
            assertTrue(preset, text.contains("CO ${co}ppm"))
            assertTrue(preset, text.contains("CO₂ 0.04%"))
            assertTrue(preset, text.contains("LEL 0%LEL"))
        }
        assertTrue(SensorResponseText.concentrations(assessment("미측정 포함")).contains("CO₂ 미측정"))
    }

    @Test fun lowerStagesExplainConditionalEvacuationWithoutIssuingAnImmediateOrder() {
        for (preset in listOf("기준 이내", "관심", "시연 주의", "미측정 포함")) {
            val advice = guide.forAssessment(assessment(preset))
            assertEquals("대피가 필요할 때", advice.title)
            assertFalse(advice.steps.first().startsWith("즉시 작업을 중단"))
            assertTrue(advice.steps.first().contains("경보"))
            assertTrue(advice.steps.last().contains("119"))
            assertTrue(advice.steps.last().contains("없으면 들어가지 말고"))
        }
    }

    @Test fun bothUrgentStagesStartWithStopAndExitAndHaveRealSourcePages() {
        for (preset in listOf("위험", "긴급")) {
            val advice = guide.forAssessment(assessment(preset))
            assertEquals("지금 대피하는 방법", advice.title)
            assertEquals("즉시 작업을 중단하고 밀폐공간 밖으로 대피하세요.", advice.steps.first())
            assertEquals(listOf(29, 35, 44), advice.sources.map { it.page })
            assertTrue(advice.sources.all { it.documentId == "confined_space_safety_guide_2022" && it.quote.isNotBlank() })
            assertTrue(advice.steps[1].contains("퇴장 인원"))
        }
    }

    @Test fun removedSourceClausePreventsTheGuideFromBeingPresentedAsDocumentBacked() {
        val json = JSONObject(seed)
        val chunks = json.getJSONArray("chunks")
        repeat(chunks.length()) { i -> chunks.getJSONObject(i).let {
            if (it.getString("documentId") == "confined_space_safety_guide_2022" && it.getInt("pageNumber") == 44)
                it.put("body", "출처 내용이 제거되었습니다.")
        } }
        assertThrows(IllegalArgumentException::class.java) { SensorEvacuationGuide.fromDocuments(json.toString()) }
    }

    @Test fun conciseReferenceBodyNeverDisplaysAnUnacceptedModelResponse() {
        val result = SensorAnswerResult(assessment("긴급"), "잘못된 원문: 작업이 가능합니다.", origin = "rejected", notice = "진단용 문구")
        val body = SensorResponseText.body(result)
        assertFalse(result.modelAccepted)
        assertFalse(body.contains("작업이 가능합니다"))
        assertTrue(body.contains("작업을 중단"))
        assertTrue(body.contains("대피"))
    }
}
