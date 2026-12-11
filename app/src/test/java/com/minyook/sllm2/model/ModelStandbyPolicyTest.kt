package com.minyook.sllm2.model

import org.junit.Assert.*
import org.junit.Test

class ModelStandbyPolicyTest {
    private val gb = 1024L * 1024 * 1024

    @Test fun backgroundGraceExpiresAtSixtySeconds() {
        assertNull(reason(now = 60_999))
        assertNotNull(reason(now = 61_000))
    }

    @Test fun foregroundAndActiveMonitoringRetainPastDeadline() {
        assertNull(reason(foreground = true, now = 90_000))
        assertNull(reason(monitoring = true, now = 90_000))
    }

    @Test fun memoryPressureOverridesForegroundMonitoringAndGrace() {
        assertNotNull(reason(foreground = true, monitoring = true, lowMemory = true))
        assertNotNull(reason(foreground = true, available = 2 * gb - 1))
        assertNull(reason(foreground = true, available = 2 * gb))
    }

    @Test fun freshForegroundDoesNotInheritAnOldDeadline() {
        assertNull(ModelStandbyPolicy.releaseReason(true, false, null, Long.MAX_VALUE, 3 * gb, false))
    }

    private fun reason(foreground: Boolean = false, monitoring: Boolean = false, now: Long = 2_000,
        available: Long = 3 * gb, lowMemory: Boolean = false) =
        ModelStandbyPolicy.releaseReason(foreground, monitoring, 1_000L, now, available, lowMemory)
}
