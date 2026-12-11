package com.minyook.sllm2.model

/** Admission needs more headroom than retention, so loading does not cause a reload loop.
 * The grace deadline uses elapsed realtime; wall-clock changes cannot prolong retention. */
object ModelStandbyPolicy {
    const val BACKGROUND_GRACE_MS = 60_000L
    const val MEMORY_CHECK_MS = 5_000L

    fun releaseReason(
        foreground: Boolean,
        monitoring: Boolean,
        backgroundSince: Long?,
        now: Long,
        availableBytes: Long,
        lowMemory: Boolean,
    ): String? = when {
        lowMemory || availableBytes < 2L * 1024 * 1024 * 1024 -> "메모리 여유 부족 · 모델 대기 해제"
        !foreground && !monitoring && backgroundSince != null && now - backgroundSince >= BACKGROUND_GRACE_MS ->
            "백그라운드 대기 60초 경과 · 모델 메모리 해제"
        else -> null
    }
}
