package com.minyook.sllm2.gas

import com.minyook.sllm2.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GasSituationTest {
    @Test fun hardwareAlarmDoesNotInventAnOutOfRangeGas() {
        val alarm = preset("기준 이내").copy(level = GasRiskLevel.DANGER, deviceAlarm = "danger")
        assertTrue(GasSituation.reason(alarm).contains("측정기 자체에서 위험 경보"))
        assertTrue(alarm.action.contains("측정기 자체 경보"))
        assertFalse(alarm.action.contains("일산화탄소"))
    }
    private val policy by lazy { GasRiskPolicy.fromDocuments(File("src/main/assets/knowledge/seed_chunks_v1.json").readText(),
        File("src/main/assets/knowledge/gas-monitoring-policy-v1.json").readText()) }
    private fun a(input: SensorTrialInput) = input.assess(policy, 1000)
    private fun preset(name: String) = a(SensorTrialInput.presets.getValue(name))

    @Test fun namesDescribeActionsWithoutChangingPersistedCodesOrModelTokens() {
        val levels = GasRiskLevel.entries.filter { it.stage != null }
        assertEquals(listOf("기준 이내", "변화 감시", "주의·상태 점검", "위험·즉시 대피", "고위험·비상 대응"), levels.map { it.label })
        assertEquals(listOf("기준 이내", "관심", "주의", "위험", "긴급"), levels.map { it.modelLabel })
        assertEquals("CRITICAL", levels.last().name)
    }

    @Test fun allFiveStagesProduceDistinctPlans() {
        val cases = listOf("기준 이내", "관심", "시연 주의", "위험", "긴급").map(::preset)
        assertEquals(5, cases.map { it.action }.distinct().size)
        assertFalse(cases[0].action.contains("대피"))
        assertTrue(cases[1].action.contains("다음 측정값"))
        assertTrue(cases[2].action.contains("점검"))
        assertTrue(SensorUrgentActions.missing(cases[3].action).isEmpty())
        assertTrue(cases[4].action.contains("추가 출입 통제"))
    }

    @Test fun oxygenDeficiencyAndEnrichmentHaveDifferentDirections() {
        val low = GasSituation.reason(preset("산소 부족"))
        val high = GasSituation.reason(preset("상한 경계"))
        assertTrue(low.contains("17.5%") && low.contains("하한 18% 미만"))
        assertTrue(high.contains("23.5%") && high.contains("상한 23.5% 이상"))
    }

    @Test fun equalStageDifferentGasDoesNotReuseCoReasonOrAction() {
        val co = preset("위험")
        val h2s = a(SensorTrialInput(h2s = "12"))
        assertEquals(co.level, h2s.level)
        assertTrue(GasSituation.reason(co).contains("일산화탄소 35ppm"))
        assertTrue(GasSituation.reason(h2s).contains("황화수소 12ppm"))
        assertTrue(h2s.action.contains("황화수소"))
        assertFalse(h2s.action.contains("일산화탄소"))
    }

    @Test fun compositeDangerIncludesEveryOffendingChannel() {
        val reason = GasSituation.reason(preset("복합 위험"))
        for (name in listOf("산소", "황화수소", "일산화탄소", "이산화탄소", "가연성가스")) assertTrue(name, reason.contains(name))
    }

    @Test fun proactiveOxygenAlarmDoesNotInventDocumentViolation() {
        val reason = GasSituation.reason(a(SensorTrialInput(oxygen = "19.2")))
        assertTrue(reason.contains("문서 기준") && reason.contains("이내이지만") && reason.contains("4 단계"))
        assertFalse(reason.contains("하한 18% 미만"))
    }

    @Test fun criticalReasonExplainsTheSimulatorUpperBandAndUnknownStaysSeparate() {
        assertTrue(GasSituation.reason(preset("긴급")).contains("200ppm 이상"))
        val unknown = preset("미측정 포함")
        assertEquals(null, unknown.level.stage)
        assertTrue(GasSituation.reason(unknown).contains("이산화탄소 값은 확인되지 않아"))
        assertTrue(unknown.action.contains("연결·센서 상태"))
    }
}
