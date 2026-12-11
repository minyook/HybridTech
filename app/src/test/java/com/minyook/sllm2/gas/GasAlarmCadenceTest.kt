package com.minyook.sllm2.gas

import org.junit.Assert.*
import org.junit.Test

class GasAlarmCadenceTest {
    @Test fun duplicateMediaCallbacksCannotStartOverlappingSpeech() {
        val gate = GasAlarmCadence()
        val token = gate.begin(0)
        assertTrue(gate.beginSpeech(token))
        assertFalse(gate.beginSpeech(token))
        gate.clear()
        assertFalse(gate.beginSpeech(token))
    }
    @Test fun completedSpeechGetsOnlyHalfSecondPause() {
        val gate = GasAlarmCadence()
        val token = gate.begin(0)
        assertEquals(500L, gate.finish(token, 4000))
        assertFalse(gate.busy)
    }
    @Test fun aSpeakingCycleCannotBeOverlappedByAnotherStart() {
        val gate = GasAlarmCadence()
        gate.begin(0)
        assertThrows(IllegalStateException::class.java) { gate.begin(8000) }
        assertTrue(gate.busy)
    }
    @Test fun anImmediateAudioFailureStillAllowsTheVibrationCycleToFinish() {
        val gate = GasAlarmCadence()
        val token = gate.begin(1000)
        assertEquals(2100L, gate.finish(token, 1000))
    }
    @Test fun staleSpeechAfterStopOrEscalationCannotScheduleNewAudio() {
        val gate = GasAlarmCadence()
        val old = gate.begin(0)
        gate.clear()
        val next = gate.begin(100)
        assertNull(gate.finish(old, 3000))
        assertTrue(gate.current(next))
        assertEquals(500L, gate.finish(next, 4000))
    }
    @Test fun duplicateCompletionCannotScheduleTwoRepeats() {
        val gate = GasAlarmCadence()
        val token = gate.begin(0)
        assertNotNull(gate.finish(token, 2000))
        assertNull(gate.finish(token, 2200))
    }
}
