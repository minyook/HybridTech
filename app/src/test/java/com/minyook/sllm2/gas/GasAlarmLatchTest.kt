package com.minyook.sllm2.gas

import com.minyook.sllm2.data.SensorTrialInput
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GasAlarmLatchTest {
    private val policy by lazy { GasRiskPolicy.fromDocuments(File("src/main/assets/knowledge/seed_chunks_v1.json").readText(),
        File("src/main/assets/knowledge/gas-monitoring-policy-v1.json").readText()) }
    private fun a(preset: String, time: Long, id: String = "fixture") =
        SensorTrialInput.presets.getValue(preset).assess(policy, 1000).copy(deviceId = id, measuredAtMillis = time)

    @Test fun firstDangerAndDirectCriticalStartWithoutDebounce() {
        for (preset in listOf("위험", "긴급")) {
            val latch = GasAlarmLatch()
            latch.accept(a(preset, 1), 1)
            assertTrue(preset, latch.active.isNotEmpty())
        }
    }

    @Test fun recoveryNeedsFiveSecondsOfCompleteNonUrgentData() {
        val latch = GasAlarmLatch()
        latch.accept(a("위험", 0), 0)
        latch.accept(a("시연 주의", 1000), 1000)
        latch.accept(a("시연 주의", 5999), 5999)
        assertTrue(latch.active.isNotEmpty())
        latch.accept(a("시연 주의", 6000), 6000)
        assertTrue(latch.active.isEmpty())
    }

    @Test fun missingAndStaleDataNeverResolveDangerAndResetTheRecoveryClock() {
        val latch = GasAlarmLatch()
        latch.accept(a("긴급", 0), 0)
        latch.accept(a("기준 이내", 1), 1)
        latch.accept(a("미측정 포함", 4000), 4000)
        latch.accept(a("기준 이내", 5001), 5001)
        assertTrue(latch.active.isNotEmpty())
        latch.missing(setOf("fixture"))
        latch.accept(a("기준 이내", 10_001), 10_001)
        assertTrue(latch.active.isNotEmpty())
        latch.accept(a("기준 이내", 15_001), 15_001)
        assertTrue(latch.active.isEmpty())
    }

    @Test fun repeatedOldPacketCannotFinishRecovery() {
        val latch = GasAlarmLatch()
        latch.accept(a("위험", 0), 0)
        val packet = a("기준 이내", 1)
        latch.accept(packet, 1)
        latch.accept(packet, 20_000)
        assertTrue(latch.active.isNotEmpty())
    }

    @Test fun anotherDeviceRecoveringCannotSilenceTheRemainingDanger() {
        val latch = GasAlarmLatch()
        latch.accept(a("위험", 0, "A"), 0)
        latch.accept(a("긴급", 0, "B"), 0)
        latch.accept(a("기준 이내", 1, "A"), 1)
        latch.accept(a("기준 이내", 5001, "A"), 5001)
        assertEquals(setOf("B"), latch.active.keys)
    }

    @Test fun returningDangerCancelsPendingRecovery() {
        val latch = GasAlarmLatch()
        latch.accept(a("위험", 0), 0)
        latch.accept(a("기준 이내", 1), 1)
        latch.accept(a("긴급", 4000), 4000)
        assertTrue(latch.recoveringDevices.isEmpty())
        assertEquals(GasRiskLevel.CRITICAL, latch.active.getValue("fixture").level)
        latch.accept(a("기준 이내", 5001), 5001)
        assertTrue(latch.active.isNotEmpty())
    }
}
