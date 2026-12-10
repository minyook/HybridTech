package com.minyook.sllm2.gas

import android.content.Context
import android.util.Log
import com.minyook.sllm2.ui.SensorWorkRelay
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** Single consumer keeps evaluation/history ordered. Local work persistence has its own coroutine.
 * No model inference or disk access runs on the service's 250 ms main-thread tick. */
internal class GasMonitorController(context: Context, private val onSnapshot: (Collection<GasRiskAssessment>) -> Unit) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val inputs = Channel<List<WifiMeterView>>(64)
    private val relay = SensorWorkRelay(app)
    private val tracker = GasRiskTracker()
    private var previousBinding: GasWorkBinding? = null

    init {
        scope.launch {
            GasMonitoringHub.restore(app)
            val policy = runCatching {
                withContext(Dispatchers.IO) {
                    GasRiskPolicy.fromDocuments(app.assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() },
                        app.assets.open("knowledge/gas-monitoring-policy-v1.json").bufferedReader().use { it.readText() })
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                GasMonitoringHub.update { state -> state.copy(policyError = "문서 농도 기준을 확인하지 못했어요. 감지기 자체 경보와 현장 절차를 확인해 주세요.") }
                inputs.close()
                return@launch
            }
            GasMonitoringHub.update { it.copy(policyError = null, current = emptyMap()) }
            val latest = mutableMapOf<String, WifiMeterView>()
            for (meters in inputs) {
                val changed = meters.filter { meter ->
                    val old = latest[meter.deviceId]
                    old == null || meter.receivedAtMillis > old.receivedAtMillis ||
                        (meter.receivedAtMillis == old.receivedAtMillis && (meter.sample?.sequence ?: -1) >= (old.sample?.sequence ?: -1))
                }
                changed.forEach { latest[it.deviceId] = it }
                val current = latest.mapValues { policy.evaluate(it.value) }
                val events = changed.mapNotNull { tracker.accept(current.getValue(it.deviceId)) }
                val binding = GasMonitoringHub.binding(app)
                GasMonitoringHub.update { it.copy(current = current, binding = binding,
                    events = retainGasEvents(events.asReversed() + it.events)) }
                onSnapshot(current.values)
                if (events.isNotEmpty()) {
                    withContext(Dispatchers.IO) { GasMonitoringHub.persist(app) }
                    events.forEach { event ->
                        enqueue(event)
                        Log.i("FieldGuardGas", "risk=${event.assessment.level} simulated=${event.assessment.simulated} sensorToDecisionMs=${System.currentTimeMillis() - event.assessment.measuredAtMillis}")
                    }
                }
                if (binding != previousBinding) {
                    binding?.let { b -> GasMonitoringHub.state.value.eventFor(b.deviceId)?.let {
                        enqueue(it)
                    } }
                    previousBinding = binding
                }
            }
        }.invokeOnCompletion { cause ->
            inputs.close()
            if (cause != null && cause !is CancellationException) GasMonitoringHub.update {
                it.copy(current = emptyMap(), policyError = "센싱 판정 처리가 중단됐어요. 감지기 경보와 현장 절차를 확인하고 AP를 다시 시작해 주세요.")
            }
        }
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(2000)
                relay.flush()
            }
        }
    }
    private fun enqueue(event: GasRiskEvent) {
        runCatching { relay.enqueue(event) }.onFailure {
            GasMonitoringHub.update { it.copy(delivery = "기기 내 작업 기록 저장 실패 · 로컬 경보 유지 · 저장공간 확인 필요") }
        }
    }
    fun update(meters: List<WifiMeterView>) { inputs.trySend(meters) }
    /** Called only by TCP receiver workers. Bounded backpressure preserves even a one-frame danger. */
    fun accepted(meter: WifiMeterView) {
        if (!inputs.trySend(listOf(meter)).isSuccess) runBlocking {
            runCatching { inputs.send(listOf(meter)) }
        }
    }
    fun close() {
        inputs.close()
        scope.cancel()
        GasMonitoringHub.update { it.copy(current = emptyMap()) }
    }
}
