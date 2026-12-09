package com.minyook.sllm2.ui

import android.content.Context
import android.annotation.SuppressLint
import com.minyook.sllm2.gas.GasMonitoringHub
import com.minyook.sllm2.gas.GasRiskEvent
import org.json.JSONArray
import org.json.JSONObject

/** Durable delivery into this phone's worker store. The signed supervisor app reads that same store.
 * Obsolete server-order entries are archived so they cannot block a new local demonstration. */
internal class SensorWorkRelay(private val context: Context) {
    private val preferences = context.getSharedPreferences("gas_work_outbox", Context.MODE_PRIVATE)
    private val lock = Any()
    private val store = LocalWorkScenario(context)

    fun enqueue(event: GasRiskEvent) { synchronized(lock) {
        val binding = GasMonitoringHub.binding(context) ?: return
        if (binding.deviceId != event.assessment.deviceId) return
        if (store.read().none { it.id == binding.orderId }) {
            GasMonitoringHub.update { it.copy(delivery = "이 휴대폰에서 작업을 요청한 뒤 감지기를 다시 연결해 주세요.") }
            return
        }
        val queue = read()
        val marker = "${binding.orderId}/${event.id}"
        if (queue.any { it.getString("key") == marker }) return
        val a = event.assessment
        val summary = "${if (a.simulated) "시연 데이터" else "수신 데이터"} · ${a.deviceName} · ${a.level.label}\n" +
            "측정 ${a.measuredAtMillis} · seq ${a.sequence}\n" + a.channels.joinToString(" / ") { it.text } +
            "\n${a.issues.joinToString()}\n기준 ${a.policyVersion} · " +
            a.channels.map { "${it.criterion.evidence.title} ${it.criterion.evidence.page}쪽" }.distinct().joinToString()
        save(queue + JSONObject().put("key", marker).put("order", binding.orderId)
            .put("eventId", event.id).put("deviceId", a.deviceId).put("level", a.level.name)
            .put("summary", summary.take(1600)))
        GasMonitoringHub.update { it.copy(delivery = "기기 내 작업 기록 저장 대기") }
    } }

    fun flush() {
        try {
            val orders = store.read().associateBy { it.id }
            val queue = synchronized(lock) {
                val (local, unmatched) = partitionLocalSensorQueue(read(), orders.keys)
                if (unmatched.isNotEmpty()) {
                    val archived = JSONArray(preferences.getString("previous_order_archive", "[]") ?: "[]")
                    val previous = List(archived.length()) { archived.getJSONObject(it) }
                    val retained = (previous + unmatched).distinctBy { it.optString("key") }
                    save(local, retained)
                    GasMonitoringHub.update { it.copy(delivery = "이전 작업의 대기 기록은 별도 보관했어요. 현재 작업에 감지기를 연결해 주세요.") }
                }
                local
            }
            if (queue.isEmpty()) return
            val pending = queue.first()
            val order = orders.getValue(pending.getString("order"))
            val marker = "[센싱:${pending.getString("eventId")}]"
            if (order.events.none { it.first == "sensor-event" && it.second.startsWith(marker) }) {
                if (!order.fieldActive && order.status !in setOf(WorkStatus.ALARM, WorkStatus.EVACUATED, WorkStatus.EXITED, WorkStatus.CLOSED)) {
                    GasMonitoringHub.update { it.copy(delivery = "작업 단계 확인 필요 · 센싱 기록은 기기에 보관 중") }
                    return
                }
                store.advance(order, "sensor-event", JSONObject(pending.toString()))
            }
            val remaining = synchronized(lock) {
                val latest = read().filterNot { it.getString("key") == pending.getString("key") }
                save(latest)
                latest.size
            }
            GasMonitoringHub.update { it.copy(delivery = if (remaining == 0)
                "기기 내 기록 저장 완료 · 같은 폰의 감독관 앱에서 확인할 수 있어요." else "기기 내 기록 ${remaining}건 저장 대기") }
        } catch (_: Exception) {
            GasMonitoringHub.update { it.copy(delivery = "기기 내 기록 저장 대기 · 저장공간과 작업 상태를 확인해 주세요. 로컬 경보는 유지합니다.") }
        }
    }

    private fun read(): List<JSONObject> {
        val array = JSONArray(preferences.getString("queue", "[]") ?: "[]")
        return List(array.length()) { array.getJSONObject(it) }
    }
    @SuppressLint("UseKtx") // commit() success must be checked before treating a delivery as durable.
    private fun save(queue: List<JSONObject>, archived: List<JSONObject>? = null) {
        val editor = preferences.edit().putString("queue", JSONArray(queue).toString())
        if (archived != null) editor.putString("previous_order_archive", JSONArray(archived).toString())
        check(editor.commit())
    }
}

/** Partition by the actual local order IDs, preserving each original JSON record for archival. */
internal fun partitionLocalSensorQueue(queue: List<JSONObject>, orderIds: Set<String>): Pair<List<JSONObject>, List<JSONObject>> =
    queue.partition { it.optString("order") in orderIds }
