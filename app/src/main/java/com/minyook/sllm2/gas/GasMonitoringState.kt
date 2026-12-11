package com.minyook.sllm2.gas

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class GasRiskEvent(val id: String, val atMillis: Long, val assessment: GasRiskAssessment, val acknowledged: Boolean = false)
data class GasWorkBinding(val orderId: String, val deviceId: String)
data class GasMonitoringState(
    val current: Map<String, GasRiskAssessment> = emptyMap(),
    val events: List<GasRiskEvent> = emptyList(),
    val binding: GasWorkBinding? = null,
    val delivery: String = "작업과 감지기를 연결하면 이 휴대폰에 센싱 기록을 저장합니다.",
    val voiceStatus: String = "음성 경보 준비 전",
    val policyError: String? = null,
) {
    fun eventFor(deviceId: String?) = events.firstOrNull { it.assessment.deviceId == deviceId }
}

/** Service owns measurements; UI can only bind a work order and acknowledge a displayed event. */
object GasMonitoringHub {
    private val mutable = MutableStateFlow(GasMonitoringState())
    val state = mutable.asStateFlow()
    internal fun update(transform: (GasMonitoringState) -> GasMonitoringState) = mutable.update(transform)
    fun bind(context: Context, orderId: String, deviceId: String) {
        require(orderId.isNotBlank() && deviceId.matches(Regex("[A-Za-z0-9._-]{1,48}")))
        context.getSharedPreferences("gas_work_binding", Context.MODE_PRIVATE).edit {
            putString("order", orderId).putString("device", deviceId)
        }
        update { it.copy(binding = GasWorkBinding(orderId, deviceId), delivery = "작업 연결됨 · 다음 센싱 상태를 기록합니다.") }
    }
    fun binding(context: Context): GasWorkBinding? {
        val p = context.getSharedPreferences("gas_work_binding", Context.MODE_PRIVATE)
        return p.getString("order", null)?.let { order -> p.getString("device", null)?.let { GasWorkBinding(order, it) } }
    }
    fun acknowledge(context: Context, eventId: String) {
        update { state ->
            val target = state.events.firstOrNull { it.id == eventId }
            state.copy(events = state.events.map { event ->
                if (event.id == eventId || (target?.assessment?.urgent == true && event.assessment.urgent &&
                    event.assessment.deviceId == target.assessment.deviceId && event.atMillis <= target.atMillis)) event.copy(acknowledged = true) else event
            })
        }
        persist(context)
    }
    internal fun persist(context: Context) {
        val events = retainGasEvents(state.value.events)
        context.getSharedPreferences("gas_risk_history", Context.MODE_PRIVATE).edit {
            putString("events", JSONArray(events.map { eventJson(it) }).toString())
        }
    }
    internal fun restore(context: Context) {
        val value = context.getSharedPreferences("gas_risk_history", Context.MODE_PRIVATE).getString("events", "[]") ?: "[]"
        val array = runCatching { JSONArray(value) }.getOrElse { JSONArray() }
        val events = List(array.length()) { runCatching { parseEvent(array.getJSONObject(it)) }.getOrNull() }.filterNotNull()
        update { it.copy(events = events, binding = binding(context)) }
    }
}

/** Keep recent history plus one unacknowledged danger per retained device, even after long quiet runs. */
internal fun retainGasEvents(events: List<GasRiskEvent>): List<GasRiskEvent> =
    (events.take(100) + events.filter { it.assessment.urgent && !it.acknowledged }
        .distinctBy { it.assessment.deviceId }.take(64)).distinctBy { it.id }

internal fun eventJson(event: GasRiskEvent): JSONObject {
    val a = event.assessment
    return JSONObject().put("id", event.id).put("at", event.atMillis).put("acknowledged", event.acknowledged)
        .put("device", a.deviceId).put("name", a.deviceName).put("test", a.simulated)
        .put("seq", a.sequence ?: JSONObject.NULL).put("measuredAt", a.measuredAtMillis)
        .put("level", a.level.name).put("issues", JSONArray(a.issues)).put("alarm", a.deviceAlarm).put("policy", a.policyVersion)
        .put("demoPolicy", a.demoPolicyText)
        .put("channels", JSONArray(a.channels.map { c ->
            JSONObject().put("gas", c.criterion.channel.name).put("value", c.value ?: JSONObject.NULL)
                .put("lower", c.criterion.lowerInclusive ?: JSONObject.NULL).put("upper", c.criterion.upperExclusive)
                .put("level", c.level.name).put("note", c.note).put("demoBounds", JSONArray(c.demoBounds))
                .put("document", c.criterion.evidence.documentId).put("title", c.criterion.evidence.title)
                .put("page", c.criterion.evidence.page).put("quote", c.criterion.evidence.quote)
        }))
}

internal fun parseEvent(json: JSONObject): GasRiskEvent {
    val rows = json.getJSONArray("channels")
    val channels = List(rows.length()) { rows.getJSONObject(it) }.map { c ->
        val criterion = GasCriterion(GasChannel.valueOf(c.getString("gas")),
            if (c.isNull("lower")) null else c.getDouble("lower"), c.getDouble("upper"),
            GasEvidence(c.getString("document"), c.getString("title"), c.getInt("page"), c.getString("quote")))
        val bounds = c.optJSONArray("demoBounds")
        GasChannelRisk(criterion, if (c.isNull("value")) null else c.getDouble("value"), GasRiskLevel.valueOf(c.getString("level")), c.getString("note"),
            if (bounds == null) emptyList() else List(bounds.length()) { bounds.getDouble(it) })
    }
    val issues = json.getJSONArray("issues")
    return GasRiskEvent(json.getString("id"), json.getLong("at"), GasRiskAssessment(json.getString("device"), json.getString("name"),
        json.getBoolean("test"), if (json.isNull("seq")) null else json.getLong("seq"), json.getLong("measuredAt"),
        GasRiskLevel.valueOf(json.getString("level")), channels, List(issues.length()) { issues.getString(it) },
        json.getString("alarm"), json.getString("policy"), json.optString("demoPolicy")), json.optBoolean("acknowledged"))
}

/** New AP connections get a new tracker. Repeated packets and stable bands never create duplicate events. */
class GasRiskTracker {
    private val signatures = mutableMapOf<String, String>()
    fun accept(assessment: GasRiskAssessment, atMillis: Long = System.currentTimeMillis()): GasRiskEvent? {
        if (signatures.put(assessment.deviceId, assessment.signature) == assessment.signature) return null
        return GasRiskEvent(UUID.randomUUID().toString(), atMillis, assessment)
    }
}
