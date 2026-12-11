package com.minyook.sllm2.gas

import org.json.JSONObject

/** Numeric decisions are reproducible. The model explains an immutable decision and its source. */
enum class GasRiskLevel(val modelLabel: String, val stage: Int?, val label: String) {
    WITHIN("기준 이내", 1, "기준 이내"), ATTENTION("관심", 2, "변화 감시"), WARNING("주의", 3, "주의·상태 점검"),
    DANGER("위험", 4, "위험·즉시 대피"), CRITICAL("긴급", 5, "고위험·비상 대응"), UNKNOWN("확인 필요", null, "측정 확인 필요");

    val urgent get() = this == DANGER || this == CRITICAL
    val displayLabel get() = stage?.let { "$it 단계 · $label" } ?: label
}

enum class GasChannel(val label: String, val unit: String) {
    OXYGEN("산소", "%"), H2S("황화수소", "ppm"), CO("일산화탄소", "ppm"),
    CO2("이산화탄소", "%"), LEL("가연성가스", "%LEL");

    fun value(sample: MeterSample): Double? = when (this) {
        OXYGEN -> sample.oxygen; H2S -> sample.h2s; CO -> sample.co; CO2 -> sample.co2; LEL -> sample.lel
    }
}

data class GasEvidence(val documentId: String, val title: String, val page: Int, val quote: String)

data class GasCriterion(
    val channel: GasChannel, val lowerInclusive: Double? = null, val upperExclusive: Double,
    val evidence: GasEvidence,
) {
    fun outside(value: Double) = (lowerInclusive != null && value < lowerInclusive) || value >= upperExclusive
    fun description() = listOfNotNull(lowerInclusive?.let { "${number(it)}${channel.unit} 이상" },
        "${number(upperExclusive)}${channel.unit} 미만").joinToString(" · ")
}

data class GasChannelRisk(val criterion: GasCriterion, val value: Double?, val level: GasRiskLevel, val note: String,
    val demoBounds: List<Double> = emptyList()) {
    val text get() = "${criterion.channel.label} ${value?.let(::number) ?: "미수신"}${if (value == null) "" else criterion.channel.unit} · $note"
}

data class GasRiskAssessment(
    val deviceId: String, val deviceName: String, val simulated: Boolean, val sequence: Long?,
    val measuredAtMillis: Long, val level: GasRiskLevel, val channels: List<GasChannelRisk>,
    val issues: List<String>, val deviceAlarm: String, val policyVersion: String,
    val demoPolicyText: String = "",
) {
    // A changing number within one band does not restart the LLM or repeat an alarm every sample.
    val signature get() = "$deviceId|$simulated|$level|$deviceAlarm|${issues.joinToString()}|" +
        channels.joinToString { "${it.criterion.channel}:${it.level}:${it.note}" }
    val urgent get() = level.urgent
    val action get() = GasSituation.actions(this).joinToString(" ")
    val summary get() = (channels.filter { it.level != GasRiskLevel.WITHIN }.map { it.text } + issues)
        .ifEmpty { listOf("수신한 ${channels.size}개 항목이 문서 기준 이내입니다.") }.joinToString("\n")
    fun evidenceText() = channels.joinToString("\n") {
        "${it.text}; 기준 ${it.criterion.description()}; ${it.criterion.evidence.title} ${it.criterion.evidence.page}쪽: ${it.criterion.evidence.quote}"
    }
}

/** Reviewed extraction patterns read the actual bundled text, including inclusive/exclusive bounds.
 * Unrecognised or removed source text fails closed rather than inheriting old numerical defaults. */
class GasRiskPolicy private constructor(
    val version: String, val criteria: List<GasCriterion>, private val demoWarnings: Map<GasChannel, Pair<Double?, Double?>>,
    private val demoBands: GasDemoBands?,
) {
    fun evaluate(meter: WifiMeterView): GasRiskAssessment {
        val sample = meter.sample
        val issues = buildList {
            if (!meter.hasRecentSample) add(meter.link.toString().let { "최신 측정 확인 필요 ($it)" })
            if (sample?.healthy == false) add("센서 고장 보고")
            if (sample?.alarm == "unknown") add("장비 경보 상태 미확인")
        }
        val trusted = meter.current
        val channels = criteria.map { rule ->
            val value = sample?.let(rule.channel::value).takeIf { trusted }
            val band = demoWarnings[rule.channel].takeIf { meter.test }
            val early = value != null && band != null &&
                ((band.first != null && value < band.first!!) || (band.second != null && value >= band.second!!))
            val level = when {
                value == null -> GasRiskLevel.UNKNOWN
                meter.test && demoBands != null -> demoBands.level(rule.channel, value)
                rule.outside(value) -> GasRiskLevel.DANGER
                early -> GasRiskLevel.WARNING
                else -> GasRiskLevel.WITHIN
            }
            GasChannelRisk(rule, value, level, when (level) {
                GasRiskLevel.UNKNOWN -> "미측정 · 확인 필요"
                GasRiskLevel.DANGER, GasRiskLevel.CRITICAL -> if (meter.test && demoBands != null)
                    "시연 ${level.displayLabel} · " + if (rule.outside(requireNotNull(value))) "문서 기준도 이탈" else "앱 선제 경보 설정 · 문서 기준 이탈 아님"
                    else "문서 기준 이탈 · " + if (value != null && rule.lowerInclusive != null && value < rule.lowerInclusive) "하한 미달" else "상한 이상"
                GasRiskLevel.ATTENTION -> "시연 ${level.label} 구간 · 문서 위험기준 아님"
                GasRiskLevel.WARNING -> if (meter.test && demoBands != null) "시연 ${level.label} 구간 · 문서 위험기준 아님" else "시연 사전주의 설정 도달 · " +
                    (if (value != null && band?.first != null && value < band.first!!) "하한 접근" else "상한 접근") + " · 문서 위험기준 아님"
                GasRiskLevel.WITHIN -> "문서 기준 이내"
            }, if (meter.test) demoBands?.bounds(rule.channel).orEmpty() else emptyList())
        }
        val alarm = sample?.alarm?.takeIf { meter.hasRecentSample } ?: "unknown"
        val level = when {
            channels.any { it.level == GasRiskLevel.CRITICAL } -> GasRiskLevel.CRITICAL
            alarm == "danger" || channels.any { it.level == GasRiskLevel.DANGER } -> GasRiskLevel.DANGER
            alarm == "warning" || channels.any { it.level == GasRiskLevel.WARNING } -> GasRiskLevel.WARNING
            issues.isNotEmpty() || channels.any { it.level == GasRiskLevel.UNKNOWN } -> GasRiskLevel.UNKNOWN
            channels.any { it.level == GasRiskLevel.ATTENTION } -> GasRiskLevel.ATTENTION
            else -> GasRiskLevel.WITHIN
        }
        return GasRiskAssessment(meter.deviceId, meter.name, meter.test, sample?.sequence,
            meter.receivedAtMillis - (sample?.ageMs ?: 0), level, channels, issues +
                if (alarm in setOf("warning", "danger")) listOf("장비 자체 ${if (alarm == "danger") "위험" else "주의"} 경보") else emptyList(),
            alarm, version, if (meter.test) demoBands?.evidenceText().orEmpty() else "")
    }

    companion object {
        fun fromDocuments(seed: String, demoPolicy: String): GasRiskPolicy {
            val root = JSONObject(seed).getJSONArray("chunks")
            val chunks = List(root.length()) { root.getJSONObject(it) }
                .filter { it.getString("documentId") == "confined_space_safety_guide_2022" }
            fun criterion(channel: GasChannel, pattern: String, lower: Boolean = false): GasCriterion {
                val candidates = chunks.mapNotNull { chunk ->
                    val body = chunk.getString("body").replace(Regex("\\s+"), "")
                    Regex(pattern, RegexOption.IGNORE_CASE).find(body)?.let { chunk to it }
                }
                require(candidates.isNotEmpty()) { "${channel.label} 문서 기준을 검증하지 못했습니다." }
                val values = candidates.map { (_, match) -> match.groupValues.drop(1).map(String::toDouble) }.distinct()
                require(values.size == 1) { "${channel.label} 문서 기준이 서로 다릅니다." }
                val (chunk, match) = candidates.first()
                val numbers = values.single()
                return GasCriterion(channel, if (lower) numbers.first() else null, numbers.last(),
                    GasEvidence(chunk.getString("documentId"), chunk.getString("documentTitle"), chunk.getInt("pageNumber"), match.value))
            }
            val rules = listOf(
                criterion(GasChannel.OXYGEN, "산소농도의범위가([0-9.]+)%이상([0-9.]+)%미만", true),
                criterion(GasChannel.H2S, "황화수소의농도가([0-9.]+)ppm미만"),
                criterion(GasChannel.CO, "일산화탄소농도가([0-9.]+)ppm미만"),
                criterion(GasChannel.CO2, "탄산가스\\(이산화탄소\\)의농도가([0-9.]+)%미만"),
                criterion(GasChannel.LEL, "폭발하한값\\(LFL\\)의([0-9.]+)%미만"),
            )
            val config = JSONObject(demoPolicy)
            val warnings = config.getJSONObject("simulatedEarlyWarning")
            val bands = GasChannel.entries.associateWith { channel ->
                val value = warnings.getJSONObject(channel.name)
                fun bound(key: String) = if (value.has(key)) value.getDouble(key).also { require(it.isFinite() && it >= 0) } else null
                bound("below") to bound("atOrAbove")
            }
            return GasRiskPolicy(config.getString("version"), rules, bands,
                config.optJSONObject("fiveStageDemo")?.let(GasDemoBands::parse)?.also { it.validateAgainst(rules) })
        }
    }
}

internal fun number(value: Double): String = java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
