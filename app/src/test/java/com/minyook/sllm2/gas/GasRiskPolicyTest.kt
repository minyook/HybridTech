package com.minyook.sllm2.gas

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.io.File
import com.minyook.sllm2.data.SensorExplanation

class GasRiskPolicyTest {
    private fun asset(name: String) = File("src/main/assets/knowledge/$name").readText(Charsets.UTF_8)
    private fun policy(seed: String = asset("seed_chunks_v1.json")) = GasRiskPolicy.fromDocuments(seed, asset("gas-monitoring-policy-v1.json"))
    private fun meter(o2: Double? = 20.9, h2s: Double? = 0.0, co: Double? = 2.0, co2: Double? = 0.04,
                      lel: Double? = 0.0, test: Boolean = false, alarm: String = "none", link: MeterLink = MeterLink.RECEIVING) =
        WifiMeterView("test-01", "시험 감지기", test, 1000, link, MeterSample(1, 0, o2, h2s, co, lel, true, alarm, co2), 1000)

    @Test fun extractsBoundsAndActualPdfSourcesFromBundledDocuments() {
        val rules = policy().criteria.associateBy { it.channel }
        assertEquals(18.0, rules.getValue(GasChannel.OXYGEN).lowerInclusive)
        assertEquals(23.5, rules.getValue(GasChannel.OXYGEN).upperExclusive, 0.0)
        assertEquals(30.0, rules.getValue(GasChannel.CO).upperExclusive, 0.0)
        assertEquals(10.0, rules.getValue(GasChannel.H2S).upperExclusive, 0.0)
        assertEquals(1.5, rules.getValue(GasChannel.CO2).upperExclusive, 0.0)
        assertEquals(10.0, rules.getValue(GasChannel.LEL).upperExclusive, 0.0)
        assertEquals(24, rules.getValue(GasChannel.OXYGEN).evidence.page)
        assertEquals(23, rules.getValue(GasChannel.LEL).evidence.page)
    }
    @Test fun exactBoundariesAndCombinedGasHazards() {
        val p = policy()
        for (m in listOf(meter(o2=17.999),meter(o2=23.5),meter(h2s=10.0),meter(co=30.0),meter(co2=1.5),meter(lel=10.0)))
            assertEquals(m.toString(), GasRiskLevel.DANGER, p.evaluate(m).level)
        assertEquals(GasRiskLevel.WITHIN, p.evaluate(meter(o2=18.0,h2s=9.999,co=29.999,co2=1.499,lel=9.999)).level)
        assertEquals(5, p.evaluate(meter(o2=17.0,h2s=12.0,co=40.0,co2=2.0,lel=15.0)).channels.count { it.level==GasRiskLevel.DANGER })
    }
    @Test fun demoWarningsAreExplicitAndDoNotChangeRealMeterDocumentLimits() {
        val p=policy()
        assertEquals(GasRiskLevel.WARNING,p.evaluate(meter(o2=19.2,test=true)).level)
        assertEquals(GasRiskLevel.WITHIN,p.evaluate(meter(o2=19.2,test=false)).level)
        assertTrue(p.evaluate(meter(o2=19.2,test=true)).summary.contains("시연 사전주의"))
    }
    @Test fun missingAndStaleReadingsAreNeverWithinButDangerIsRetainedOverMissingChannels() {
        val p=policy()
        assertEquals(GasRiskLevel.UNKNOWN,p.evaluate(meter(co2=null)).level)
        assertEquals(GasRiskLevel.DANGER,p.evaluate(meter(o2=17.0,co2=null)).level)
        assertEquals(GasRiskLevel.UNKNOWN,p.evaluate(meter(o2=17.0,link=MeterLink.STALE)).level)
        assertEquals(GasRiskLevel.DANGER,p.evaluate(meter(alarm="danger",co2=null)).level)
    }
    @Test fun missingDocumentRuleFailsRatherThanUsingHardCodedFallback() {
        assertThrows(IllegalArgumentException::class.java) { policy(asset("seed_chunks_v1.json").replace("산소농도의 범위가 18% 이상 23.5% 미만", "산소 기준 변경")) }
    }
    @Test fun repeatedValuesWithinBandDoNotRepeatEventsAndRecoveryKeepsPriorEventImmutable() {
        val p=policy();val tracker=GasRiskTracker()
        val first=tracker.accept(p.evaluate(meter()))!!
        assertNull(tracker.accept(p.evaluate(meter(co=3.0))))
        val danger=tracker.accept(p.evaluate(meter(o2=17.0)))!!
        val recovery=tracker.accept(p.evaluate(meter()))!!
        assertEquals(GasRiskLevel.WITHIN,first.assessment.level)
        assertEquals(GasRiskLevel.DANGER,danger.assessment.level)
        assertEquals(GasRiskLevel.WITHIN,recovery.assessment.level)
        assertNotEquals(danger.id,recovery.id)
        assertEquals(danger,parseEvent(eventJson(danger)))
        val lowWarning=tracker.accept(p.evaluate(meter(o2=19.2,test=true)))!!
        val highWarning=tracker.accept(p.evaluate(meter(o2=23.1,test=true)))!!
        assertNotEquals(lowWarning.assessment.signature,highWarning.assessment.signature)
        assertTrue(p.evaluate(meter(o2=17.9999)).summary.contains("17.9999%"))
    }
    @Test fun explanationCannotChangeNumericValuesOrIssueWorkClearance() {
        val a=policy().evaluate(meter(o2=17.0))
        assertNull(SensorExplanation.accept("산소는 19.5% 미만이므로 대피하고 작업을 중단하세요.",a))
        assertNull(SensorExplanation.accept("안전합니다. 작업을 계속해도 됩니다.",a))
        assertNull(SensorExplanation.accept("잠시 후 위험을 예측할 수 있습니다.",a))
        assertNotNull(SensorExplanation.accept("산소가 문서 기준을 벗어났습니다. 작업을 중단하고 현장 비상절차에 따라 대피하세요.",a))
    }
    @Test fun optionalCo2IsValidatedWithoutBreakingExistingFourChannelFrames() {
        val json=JSONObject().put("type","reading").put("seq",1).put("sampleAgeMs",0).put("status","ok").put("alarm","none").put("o2Percent",20.9)
        assertNull(WifiMeterProtocol.sample(json).co2)
        assertEquals(0.04,WifiMeterProtocol.sample(json.put("co2Percent",0.04)).co2)
        assertThrows(MeterProtocolException::class.java) { WifiMeterProtocol.sample(json.put("co2Percent",101)) }
    }
    @Test fun liveSituationQuestionsUseTheMeasuredSnapshotAndDoNotInventMissingMeasurements() {
        assertTrue(SensorExplanation.isCurrentSituationQuestion("지금 이 농도면 대피해야 해?"))
        assertTrue(SensorExplanation.isCurrentSituationQuestion("대피해야 하나요?"))
        assertFalse(SensorExplanation.isCurrentSituationQuestion("산소 농도 기준을 알려줘"))
        assertFalse(SensorExplanation.isCurrentSituationQuestion("현재 스마트교차로 평가 항목을 알려줘"))
        val answer=SensorExplanation.snapshotAnswer(policy().evaluate(meter(o2=17.5,test=true)))
        assertTrue(answer,answer.contains("시연 데이터"))
        assertTrue(answer,answer.contains("17.5%"))
        assertTrue(answer,answer.contains("중단")&&answer.contains("대피"))
        assertTrue(SensorExplanation.snapshotAnswer(null).contains("센싱 데이터가 없습니다"))
    }
    @Test fun boundedHistoryDoesNotEvictTheLastUnacknowledgedDangerForADevice() {
        val p=policy()
        val danger=GasRiskEvent("danger",1,p.evaluate(meter(o2=17.0)))
        val ordinary=(2L..150L).map { GasRiskEvent("event-$it",it,p.evaluate(meter())) }.reversed()
        val retained=retainGasEvents(ordinary+danger)
        assertEquals(101,retained.size)
        assertTrue(retained.any { it.id=="danger" })
        assertEquals(100,retainGasEvents(ordinary+danger.copy(acknowledged=true)).size)
    }
    @Test fun groundedNumericExplanationIsVisibleButSwappedGasValuesAndChangedComparatorsAreRejected() {
        val a=policy().evaluate(meter(o2=17.5,h2s=12.0,co=35.0,co2=1.6,lel=12.0,test=true))
        val correct="산소 농도는 17.5%로 문서 기준인 18% 이상에 미달합니다. 황화수소는 12ppm으로 10ppm 이상이고, 일산화탄소는 35ppm으로 30ppm 이상입니다. 이산화탄소는 1.6%로 1.5% 이상이며, 가연성가스는 12%LEL로 10%LEL 이상입니다. 작업을 중단하고 대피하세요."
        assertNotNull(SensorExplanation.accept(correct,a))
        assertNull(SensorExplanation.accept(correct.replace("황화수소는 12ppm","황화수소는 35ppm"),a))
        assertNull(SensorExplanation.accept(correct.replace("황화수소는 12ppm","황화수소는 12%"),a))
        assertNull(SensorExplanation.accept(correct.replace("30ppm 이상","30ppm 이하"),a))
        assertNull(SensorExplanation.accept("산소 농도는 18%입니다. 작업을 중단하고 대피하세요.",a))
        assertNull(SensorExplanation.accept(correct.replace("17.5%","-17.5%"),a))
        assertNull(SensorExplanation.accept(correct+" 2분 후에는 괜찮습니다.",a))
        assertNotNull(SensorExplanation.accept("1. 산소 부족과 유해가스 농도 초과로 위험합니다.\n2. 작업을 중단하고 대피하세요.",a))
        assertNull(SensorExplanation.accept("산소가 높아 위험합니다. 작업을 중단하고 대피하세요.",a))
    }
    @Test fun explicitLelLabelCanCarryTheRelativePercentUnitButPlainGasPercentCannot() {
        val a=policy().evaluate(meter(o2=17.5,h2s=12.0,co=35.0,co2=1.6,lel=12.0,test=true))
        assertNotNull(SensorExplanation.accept("가연성가스(LEL) 농도: 12% (기준: 10% 미만). 작업을 중단하고 대피하세요.",a))
        assertNotNull(SensorExplanation.accept("폭발하한 값의 12%로 기준인 10% 미만을 벗어났습니다. 작업을 중단하고 대피하세요.",a))
        assertNull(SensorExplanation.accept("가연성가스 농도는 12%입니다. 작업을 중단하고 대피하세요.",a))
    }
}
