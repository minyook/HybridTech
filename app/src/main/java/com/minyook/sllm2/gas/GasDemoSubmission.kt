package com.minyook.sllm2.gas

import com.minyook.sllm2.data.SensorTrialInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

/** Wait for this submission, never the previous frame. The returned immutable snapshot is
 * shared by alarm playback and the one model request, even if the service keeps receiving. */
internal suspend fun applyGasDemoInput(
    input: SensorTrialInput,
    requestId: String,
    states: Flow<GasAlarmDemoState>,
    timeoutMillis: Long = 10_000L,
    send: () -> Unit,
): GasAlarmDemoState {
    val values = input.values()
    send()
    val applied = withTimeoutOrNull(timeoutMillis) { states.firstOrNull { it.requestId == requestId } }
        ?: error("시연값 적용을 확인하지 못했어요. 경보 상태를 확인하고 다시 실행해 주세요.")
    check(applied.running && applied.current != null) { applied.status }
    val assessment = requireNotNull(applied.current)
    check(assessment.simulated && assessment.channels.associate { it.criterion.channel to it.value } == values) {
        "시연값과 판단 대상이 일치하지 않아 답변 생성을 시작하지 않았어요. 다시 실행해 주세요."
    }
    return applied
}
