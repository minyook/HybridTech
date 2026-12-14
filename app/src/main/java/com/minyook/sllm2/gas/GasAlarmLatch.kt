package com.minyook.sllm2.gas

/** An acknowledgement never clears danger. Only complete, fresh, non-urgent observations
 * sustained over recoveryMs do so. Missing/disconnected data cancels a recovery attempt. */
class GasAlarmLatch(private val recoveryMs: Long = RECOVERY_MS) {
    private val dangers = linkedMapOf<String, GasRiskAssessment>()
    private val recovering = mutableMapOf<String, Long>()
    private val recoverySamples = mutableMapOf<String, Long>()
    val active: Map<String, GasRiskAssessment> get() = dangers.toMap()
    val recoveringDevices: Set<String> get() = recovering.keys.toSet()

    fun accept(a: GasRiskAssessment, elapsedMillis: Long) {
        val id = a.deviceId
        if (a.urgent) {
            dangers[id] = a
            recovering.remove(id)
            recoverySamples.remove(id)
            return
        }
        if (id !in dangers) return
        val complete = a.level != GasRiskLevel.UNKNOWN && a.deviceAlarm != "unknown" && a.channels.size == GasChannel.entries.size &&
            a.channels.all { it.value != null && it.level != GasRiskLevel.UNKNOWN && !it.level.urgent }
        if (!complete) { recovering.remove(id); recoverySamples.remove(id); return }
        // Replaying one old packet cannot count as five seconds of fresh recovery.
        if (a.measuredAtMillis <= (recoverySamples[id] ?: Long.MIN_VALUE)) return
        recoverySamples[id] = a.measuredAtMillis
        val since = recovering.getOrPut(id) { elapsedMillis }
        if (elapsedMillis - since >= recoveryMs) {
            dangers.remove(id)
            recovering.remove(id)
            recoverySamples.remove(id)
        }
    }

    fun missing(ids: Set<String>) { ids.forEach { recovering.remove(it); recoverySamples.remove(it) } }
    fun clear() { dangers.clear(); recovering.clear(); recoverySamples.clear() }

    companion object { const val RECOVERY_MS = 5_000L }
}
