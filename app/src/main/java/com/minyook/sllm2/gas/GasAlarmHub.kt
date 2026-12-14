package com.minyook.sllm2.gas

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GasAlarmState(
    val active: Map<String, GasRiskAssessment> = emptyMap(),
    val recovering: Set<String> = emptySet(),
    val outputStatus: String = "경보 대기",
    val cycles: Int = 0,
    val demonstration: Boolean = false,
)

/** Process-local presentation state; services own the alarm and cannot clear a newer owner's state. */
object GasAlarmHub {
    private val mutable = MutableStateFlow(GasAlarmState())
    val state = mutable.asStateFlow()
    private var owner: Any? = null
    @Synchronized internal fun claim(key: Any, demonstration: Boolean) {
        owner = key
        mutable.value = GasAlarmState(demonstration = demonstration)
    }
    @Synchronized internal fun publish(key: Any, transform: (GasAlarmState) -> GasAlarmState) {
        if (owner === key) mutable.value = transform(mutable.value)
    }
    @Synchronized internal fun release(key: Any) {
        if (owner === key) { owner = null; mutable.value = GasAlarmState() }
    }
}
