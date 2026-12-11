package com.minyook.sllm2.gas

/** Completion-driven cycles. Tokens fence callbacks arriving after stop/escalation.
 * Keep only a short pause after speech; never restart a speaking cycle on a fixed timer. */
internal class GasAlarmCadence {
    private var generation = 0L
    private var startedAt = 0L
    private var speechStarted = false
    var busy = false
        private set

    fun begin(now: Long): Long {
        check(!busy)
        busy = true
        speechStarted = false
        startedAt = now
        return ++generation
    }

    fun current(token: Long) = busy && token == generation

    fun beginSpeech(token: Long): Boolean {
        if (!current(token) || speechStarted) return false
        speechStarted = true
        return true
    }

    fun finish(token: Long, now: Long): Long? {
        if (!current(token)) return null
        busy = false
        return maxOf(PAUSE_MS, startedAt + MIN_CYCLE_MS + PAUSE_MS - now)
    }

    fun clear() { ++generation; busy = false; speechStarted = false }

    companion object {
        const val PAUSE_MS = 500L
        const val MIN_CYCLE_MS = 1_600L
        const val WATCHDOG_MS = 12_000L
    }
}
