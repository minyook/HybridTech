package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*

/** Manual readings use the same units and assessment contract as the AP receiver.
 * They never update the real meter, work order, alarm history or notification state. */
data class SensorTrialInput(
    val oxygen: String = "20.9", val h2s: String = "0", val co: String = "2",
    val co2: String = "0.04", val lel: String = "0",
) {
    fun text(channel: GasChannel): String = when (channel) {
        GasChannel.OXYGEN -> oxygen; GasChannel.H2S -> h2s; GasChannel.CO -> co
        GasChannel.CO2 -> co2; GasChannel.LEL -> lel
    }
    fun change(channel: GasChannel, value: String) = when (channel) {
        GasChannel.OXYGEN -> copy(oxygen = value); GasChannel.H2S -> copy(h2s = value)
        GasChannel.CO -> copy(co = value); GasChannel.CO2 -> copy(co2 = value); GasChannel.LEL -> copy(lel = value)
    }
    fun values(): Map<GasChannel, Double?> = GasChannel.entries.associateWith { channel ->
        val text = text(channel).trim()
        if (text.isBlank()) null else {
            val value = text.toDoubleOrNull()
            val max = when (channel) { GasChannel.H2S -> 1000.0; GasChannel.CO -> 10000.0; else -> 100.0 }
            require(value != null && value.isFinite() && value in 0.0..max) {
                "${channel.label}는 0~${number(max)} ${channel.unit} 범위의 숫자로 입력해 주세요. 빈칸은 미측정으로 처리합니다."
            }
            value
        }
    }
    fun assess(policy: GasRiskPolicy, now: Long): GasRiskAssessment {
        val v = values()
        return policy.evaluate(WifiMeterView("manual-trial", "직접 입력 시연", true, 1000, MeterLink.RECEIVING,
            MeterSample(1, 0, v[GasChannel.OXYGEN], v[GasChannel.H2S], v[GasChannel.CO], v[GasChannel.LEL], true, "none", v[GasChannel.CO2]), now))
    }
    companion object {
        fun displayName(preset: String): String = when (preset) {
            "기준 이내" -> GasRiskLevel.WITHIN.displayLabel
            "관심" -> GasRiskLevel.ATTENTION.displayLabel + " · CO 15ppm"
            "시연 주의" -> GasRiskLevel.WARNING.displayLabel
            "위험" -> GasRiskLevel.DANGER.displayLabel + " · CO 35ppm"
            "긴급" -> GasRiskLevel.CRITICAL.displayLabel + " · CO 220ppm"
            "산소 부족" -> GasRiskLevel.CRITICAL.displayLabel + " · 산소 하한 미달"
            "복합 위험" -> GasRiskLevel.CRITICAL.displayLabel + " · 복합 기준 이탈"
            "상한 경계" -> GasRiskLevel.DANGER.displayLabel + " · 산소 상한 이탈"
            "미측정 포함" -> "측정 확인 필요 · CO₂ 미측정"
            else -> preset
        }
        /** Explicit current measurements in a chat question override the selected meter.
         * Missing channels remain missing; wrong units and conflicting values are errors. */
        internal fun fromQuestion(question: String): SensorTrialInput? {
            val q = java.text.Normalizer.normalize(question, java.text.Normalizer.Form.NFKC)
            if (!Regex("현재|지금|측정|검출|나왔").containsMatchIn(q) ||
                !Regex("경보|알람|대피|조치|어떻게|위험").containsMatchIn(q)) return null
            var any = false
            val values = GasChannel.entries.associateWith { channel ->
                val subject = if (channel == GasChannel.LEL) "가연성\\s*가스|(?<![a-z])(?:LEL|LFL)(?![a-z])"
                    else GasQuestionFocus.subjects.single { it.name == channel.label }.forms.pattern
                val pattern = Regex("(?:$subject)\\s*(?:농도)?\\s*(?:는|은|이|가|:|=)?\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*(%\\s*LEL|ppm|피피엠|퍼센트|%)", RegexOption.IGNORE_CASE)
                val matches = pattern.findAll(q).toList()
                if (matches.isEmpty()) "" else {
                    any = true
                    val distinct = matches.map { match ->
                        val unit = match.groupValues[2].replace(Regex("\\s+"), "").replace("피피엠", "ppm").replace("퍼센트", "%")
                        val relative = channel == GasChannel.LEL && unit == "%" && Regex("LEL|LFL", RegexOption.IGNORE_CASE).containsMatchIn(match.value)
                        require(unit.equals(channel.unit, true) || relative) { "${channel.label} 단위는 ${channel.unit}로 입력해 주세요." }
                        match.groupValues[1].toDouble()
                    }.distinct()
                    require(distinct.size == 1) { "${channel.label} 측정값이 서로 달라요. 한 시점의 값을 입력해 주세요." }
                    number(distinct.single())
                }
            }
            return if (!any) null else SensorTrialInput(values.getValue(GasChannel.OXYGEN), values.getValue(GasChannel.H2S),
                values.getValue(GasChannel.CO), values.getValue(GasChannel.CO2), values.getValue(GasChannel.LEL)).also { it.values() }
        }
        val presets: Map<String, SensorTrialInput> = linkedMapOf(
            "기준 이내" to SensorTrialInput(),
            "관심" to SensorTrialInput(co = "15"),
            "시연 주의" to SensorTrialInput(oxygen = "19.6", co = "25"),
            "위험" to SensorTrialInput(co = "35"),
            "긴급" to SensorTrialInput(co = "220"),
            "산소 부족" to SensorTrialInput(oxygen = "17.5"),
            "복합 위험" to SensorTrialInput("17.5", "12", "35", "1.6", "12"),
            "상한 경계" to SensorTrialInput(oxygen = "23.5"),
            "미측정 포함" to SensorTrialInput(co2 = ""),
        )
    }
}
