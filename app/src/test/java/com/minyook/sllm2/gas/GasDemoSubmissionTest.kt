package com.minyook.sllm2.gas

import com.minyook.sllm2.data.SensorTrialInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GasDemoSubmissionTest {
    private val policy by lazy { GasRiskPolicy.fromDocuments(
        File("src/main/assets/knowledge/seed_chunks_v1.json").readText(),
        File("src/main/assets/knowledge/gas-monitoring-policy-v1.json").readText()) }
    private fun state(preset: String, request: String) = GasAlarmDemoState(running = true,
        current = SensorTrialInput.presets.getValue(preset).assess(policy, 1000), requestId = request)

    @Test fun submissionIgnoresPreviousReadingAndUsesTheAcknowledgedValues() = runBlocking {
        val target = state("긴급", "new")
        var sends = 0
        val applied = applyGasDemoInput(SensorTrialInput.presets.getValue("긴급"), "new",
            flowOf(state("기준 이내", "old"), target)) { sends++ }
        assertSame(target, applied)
        assertEquals(1, sends)
        assertEquals(GasRiskLevel.CRITICAL, applied.current!!.level)
    }

    @Test fun unchangedValuesStillNeedTheNewSubmissionAcknowledgement() = runBlocking {
        val applied = applyGasDemoInput(SensorTrialInput(), "new",
            flowOf(state("기준 이내", "old"), state("기준 이내", "new"))) { }
        assertEquals("new", applied.requestId)
    }

    @Test fun absentAcknowledgementFailsInsteadOfAnsweringAboutOldValues() {
        assertThrows(IllegalStateException::class.java) { runBlocking {
            applyGasDemoInput(SensorTrialInput(), "new", flowOf(state("기준 이내", "old")), timeoutMillis = 20) { }
        } }
    }

    @Test fun mismatchedAcknowledgedValuesAreRejected() {
        assertThrows(IllegalStateException::class.java) { runBlocking {
            applyGasDemoInput(SensorTrialInput(), "new", flowOf(state("긴급", "new"))) { }
        } }
    }

    @Test fun serviceFailureIsReportedWithoutContinuingToGeneration() {
        val failure = assertThrows(IllegalStateException::class.java) { runBlocking {
            applyGasDemoInput(SensorTrialInput(), "new",
                flowOf(GasAlarmDemoState(status = "AP 수신 중에는 실제 경보를 우선합니다.", requestId = "new"))) { }
        } }
        assertTrue(failure.message!!.contains("AP 수신"))
    }

    @Test fun invalidInputHasNoPlaybackSideEffect() {
        var sent = false
        assertThrows(IllegalArgumentException::class.java) { runBlocking {
            applyGasDemoInput(SensorTrialInput(co = "invalid"), "new", flowOf(state("기준 이내", "new"))) { sent = true }
        } }
        assertFalse(sent)
    }

    @Test fun cancellationIsNotConvertedToAnAppliedReading() {
        assertThrows(CancellationException::class.java) { runBlocking {
            applyGasDemoInput(SensorTrialInput(), "new", flow { throw CancellationException("cancelled") }) { }
        } }
    }
}
