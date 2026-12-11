package com.minyook.sllm2.gas

import org.json.JSONObject

/** Versioned simulator configuration, kept separate from document-derived exposure limits. */
class GasDemoBands private constructor(private val bands: Map<GasChannel, List<Double>>, private val oxygenHigh: List<Double>) {
    fun bounds(channel: GasChannel) = bands.getValue(channel) + if (channel == GasChannel.OXYGEN) oxygenHigh else emptyList()

    fun level(channel: GasChannel, value: Double): GasRiskLevel {
        val limits = bands.getValue(channel)
        val rank = if (channel == GasChannel.OXYGEN) {
            val lowRank = limits.indexOfFirst { value < it }.let { if (it < 0) 1 else 5 - it }
            maxOf(lowRank, 1 + oxygenHigh.count { value >= it })
        } else 1 + limits.count { value >= it }
        return GasRiskLevel.entries.single { it.stage == rank }
    }

    fun description(channel: GasChannel): String {
        val limits = bands.getValue(channel)
        val unit = channel.unit
        return if (channel == GasChannel.OXYGEN) {
            "시연 산소 구간: ${GasRiskLevel.WITHIN.displayLabel} ${number(limits[3])}$unit 이상 ${number(oxygenHigh[0])}$unit 미만; " +
                "${GasRiskLevel.ATTENTION.displayLabel} ${number(limits[2])}$unit 이상 ${number(limits[3])}$unit 미만 또는 ${number(oxygenHigh[0])}$unit 이상 ${number(oxygenHigh[1])}$unit 미만; " +
                "${GasRiskLevel.WARNING.displayLabel} ${number(limits[1])}$unit 이상 ${number(limits[2])}$unit 미만 또는 ${number(oxygenHigh[1])}$unit 이상 ${number(oxygenHigh[2])}$unit 미만; " +
                "${GasRiskLevel.DANGER.displayLabel} ${number(limits[0])}$unit 이상 ${number(limits[1])}$unit 미만 또는 ${number(oxygenHigh[2])}$unit 이상 ${number(oxygenHigh[3])}$unit 미만; " +
                "${GasRiskLevel.CRITICAL.displayLabel} ${number(limits[0])}$unit 미만 또는 ${number(oxygenHigh[3])}$unit 이상."
        } else {
            val labels = GasRiskLevel.entries.filter { it.stage != null }.sortedBy { it.stage }.map { it.displayLabel }
            "시연 ${channel.label} 구간: " + labels.indices.joinToString("; ") { i ->
                labels[i] + " " + when (i) {
                    0 -> "${number(limits[0])}$unit 미만"
                    4 -> "${number(limits[3])}$unit 이상"
                    else -> "${number(limits[i - 1])}$unit 이상 ${number(limits[i])}$unit 미만"
                }
            } + "."
        }
    }

    fun evidenceText() = "[앱 시연 설정: 문서의 법정 등급표가 아닙니다]\n" +
        GasChannel.entries.joinToString("\n", transform = ::description)

    fun validateAgainst(criteria: List<GasCriterion>) {
        criteria.forEach { rule ->
            if (rule.channel == GasChannel.OXYGEN) {
                require(bands.getValue(rule.channel)[1] >= requireNotNull(rule.lowerInclusive) && oxygenHigh[2] <= rule.upperExclusive)
            } else require(bands.getValue(rule.channel)[2] <= rule.upperExclusive)
        }
    }

    companion object {
        fun parse(json: JSONObject): GasDemoBands {
            fun values(key: String): List<Double> {
                val array = json.getJSONArray(key)
                require(array.length() == 4) { "시연 구간은 네 경계값이 필요합니다." }
                return List(4) { array.getDouble(it) }.also { v ->
                    require(v.all { it.isFinite() && it > 0 } && v.zipWithNext().all { (a, b) -> a < b })
                }
            }
            val bands = GasChannel.entries.associateWith { values(if (it == GasChannel.OXYGEN) "OXYGEN_LOW" else it.name) }
            val high = values("OXYGEN_HIGH")
            require(bands.getValue(GasChannel.OXYGEN).last() < high.first() && high.last() <= 100)
            return GasDemoBands(bands, high)
        }
    }
}
