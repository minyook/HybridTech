package com.minyook.sllm2.gas

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GasFiveStageTest {
    private fun asset(name: String) = File("src/main/assets/knowledge/$name").readText()
    private val policy by lazy { GasRiskPolicy.fromDocuments(asset("seed_chunks_v1.json"), asset("gas-monitoring-policy-v1.json")) }
    private fun assess(channel: GasChannel, value: Double?, test: Boolean = true, alarm: String = "none"): GasRiskAssessment {
        fun v(c: GasChannel, normal: Double) = if (c == channel) value else normal
        return policy.evaluate(WifiMeterView("fixture", "fixture", test, 1000, MeterLink.RECEIVING,
            MeterSample(1, 0, v(GasChannel.OXYGEN, 20.9), v(GasChannel.H2S, 0.0), v(GasChannel.CO, 2.0),
                v(GasChannel.LEL, 0.0), true, alarm, v(GasChannel.CO2, 0.04)), 1000))
    }

    @Test fun toxicAndCombustibleBoundariesAreLowerInclusiveAndHaveNoGaps() {
        val limits = mapOf(GasChannel.H2S to listOf(1.0, 5.0, 10.0, 15.0), GasChannel.CO to listOf(10.0, 20.0, 30.0, 200.0),
            GasChannel.CO2 to listOf(0.1, 0.5, 1.5, 4.0), GasChannel.LEL to listOf(1.0, 5.0, 10.0, 20.0))
        for ((gas, bounds) in limits) for ((i, bound) in bounds.withIndex()) {
            assertEquals("$gas below $bound", i + 1, assess(gas, bound - 0.00001).level.stage)
            assertEquals("$gas at $bound", i + 2, assess(gas, bound).level.stage)
        }
    }

    @Test fun oxygenHandlesDeficiencyAndEnrichmentIndependently() {
        val cases = mapOf(17.999 to 5, 18.0 to 4, 19.499 to 4, 19.5 to 3, 19.799 to 3, 19.8 to 2,
            20.0 to 1, 21.999 to 1, 22.0 to 2, 23.0 to 3, 23.5 to 4, 24.999 to 4, 25.0 to 5)
        cases.forEach { (value, stage) -> assertEquals("oxygen $value", stage, assess(GasChannel.OXYGEN, value).level.stage) }
    }

    @Test fun actualMetersDoNotInheritUnvalidatedSimulatorBands() {
        assertEquals(GasRiskLevel.WITHIN, assess(GasChannel.OXYGEN, 19.2, test = false).level)
        assertEquals(GasRiskLevel.WITHIN, assess(GasChannel.CO, 15.0, test = false).level)
        assertEquals(GasRiskLevel.DANGER, assess(GasChannel.CO, 220.0, test = false).level)
        assertEquals("", assess(GasChannel.CO, 220.0, test = false).demoPolicyText)
        assertTrue(assess(GasChannel.CO, 220.0).demoPolicyText.contains("문서의 법정 등급표가 아닙니다"))
    }

    @Test fun oxygenPrealarmDoesNotFalselyClaimADocumentViolation() {
        val a = assess(GasChannel.OXYGEN, 19.2)
        assertTrue(a.urgent)
        assertTrue(a.summary.contains("문서 기준 이탈 아님"))
        assertEquals(18.0, a.channels.first { it.criterion.channel == GasChannel.OXYGEN }.criterion.lowerInclusive)
    }

    @Test fun missingIsSeparateAndDeviceDangerOverridesAnOtherwiseQuietReading() {
        assertEquals(GasRiskLevel.UNKNOWN, assess(GasChannel.CO2, null).level)
        assertEquals(GasRiskLevel.DANGER, assess(GasChannel.CO, 2.0, alarm = "danger").level)
        assertTrue(assess(GasChannel.CO, 30.0).urgent)
        assertTrue(assess(GasChannel.CO, 200.0).urgent)
        assertFalse(assess(GasChannel.CO, 25.0).urgent)
    }

    @Test fun newHistoryRoundTripsPolicyWithoutBreakingOldHistory() {
        val event = GasRiskEvent("fixture", 1, assess(GasChannel.CO, 220.0))
        assertEquals(event, parseEvent(eventJson(event)))
        val old = eventJson(event).apply { remove("demoPolicy"); getJSONArray("channels").let { rows ->
            repeat(rows.length()) { rows.getJSONObject(it).remove("demoBounds") }
        } }
        assertEquals("", parseEvent(old).assessment.demoPolicyText)
    }

    @Test fun malformedOrConflictingDemoRangesFailClosed() {
        val config = JSONObject(asset("gas-monitoring-policy-v1.json"))
        config.getJSONObject("fiveStageDemo").getJSONArray("CO").put(2, 10.0)
        assertThrows(IllegalArgumentException::class.java) { GasRiskPolicy.fromDocuments(asset("seed_chunks_v1.json"), config.toString()) }
    }

    @Test fun outputPolicyMatchesTheAgreedInterruptions() {
        assertEquals(GasAlertOutput.SILENT, GasAlertPolicy.output(GasRiskLevel.WITHIN))
        assertEquals(GasAlertOutput.SILENT, GasAlertPolicy.output(GasRiskLevel.ATTENTION))
        assertEquals(GasAlertOutput.CAUTION, GasAlertPolicy.output(GasRiskLevel.WARNING))
        assertEquals(GasAlertOutput.URGENT, GasAlertPolicy.output(GasRiskLevel.DANGER))
        assertEquals(GasAlertOutput.URGENT, GasAlertPolicy.output(GasRiskLevel.CRITICAL))
        assertEquals(GasAlertOutput.MEASUREMENT, GasAlertPolicy.output(GasRiskLevel.UNKNOWN))
    }

    @Test fun simulatorCannotWeakenTheDocumentDangerBoundary() {
        val config = JSONObject(asset("gas-monitoring-policy-v1.json"))
        config.getJSONObject("fiveStageDemo").getJSONArray("CO").put(2, 40.0)
        assertThrows(IllegalArgumentException::class.java) { GasRiskPolicy.fromDocuments(asset("seed_chunks_v1.json"), config.toString()) }
    }

    @Test fun pcDemoSequenceReallyTraversesAllFiveStages() {
        val stages = JSONObject(File("../datasets/gas-demo/five-stage.json").readText()).getJSONArray("stages")
        repeat(5) { i -> assertEquals(i + 1, assess(GasChannel.CO, stages.getJSONObject(i).getDouble("coPpm")).level.stage) }
    }
}
