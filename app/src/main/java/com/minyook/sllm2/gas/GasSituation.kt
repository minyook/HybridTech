package com.minyook.sllm2.gas

/** Snapshot-specific reasoning. A single reading never proves an increasing trend or a cause. */
internal object GasSituation {
    fun affected(a: GasRiskAssessment) = a.channels.filter { it.value != null && it.level !in setOf(GasRiskLevel.WITHIN, GasRiskLevel.UNKNOWN) }
    private fun missing(a: GasRiskAssessment) = a.channels.filter { it.value == null || it.level == GasRiskLevel.UNKNOWN }.map { it.criterion.channel.label }
    private fun subjects(a: GasRiskAssessment) = affected(a).joinToString("·") { it.criterion.channel.label }.ifBlank { "장비 경보" }
    private fun report(a: GasRiskAssessment) = if (affected(a).isEmpty()) "측정기 자체 경보" else "${subjects(a)} 측정값"

    fun reason(a: GasRiskAssessment): String = buildList {
        affected(a).forEach { row ->
            val rule = row.criterion
            val value = requireNotNull(row.value)
            val measured = "${rule.channel.label} ${number(value)}${rule.channel.unit}"
            add(when {
                rule.lowerInclusive != null && value < rule.lowerInclusive -> "$measured: 문서 하한 ${number(rule.lowerInclusive)}${rule.channel.unit} 미만입니다."
                value >= rule.upperExclusive -> "$measured: 문서 상한 ${number(rule.upperExclusive)}${rule.channel.unit} 이상입니다."
                row.demoBounds.isNotEmpty() -> "$measured: 문서 기준(${rule.description()}) 이내이지만 앱의 ${row.level.displayLabel} 구간입니다."
                else -> "$measured 항목의 상태를 확인해야 합니다."
            })
            if (row.level == GasRiskLevel.CRITICAL && row.demoBounds.isNotEmpty()) {
                val range = if (rule.channel == GasChannel.OXYGEN) {
                    if (value < row.demoBounds.first()) "${number(row.demoBounds.first())}% 미만"
                    else "${number(row.demoBounds.last())}% 이상"
                } else "${number(row.demoBounds.last())}${rule.channel.unit} 이상"
                add("${rule.channel.label}는 앱의 고위험 시연 구간($range)에 해당합니다.")
            }
        }
        if (a.deviceAlarm in setOf("warning", "danger")) add("측정기 자체에서 ${if (a.deviceAlarm == "danger") "위험" else "주의"} 경보를 보고했습니다.")
        if (missing(a).isNotEmpty()) add("${missing(a).joinToString("·")} 값은 확인되지 않아 해당 항목을 기준 이내로 판단할 수 없습니다.")
        if (a.issues.isNotEmpty() && missing(a).isEmpty()) add("측정기 상태에 확인이 필요한 정보가 있습니다.")
        if (isEmpty()) add("수신한 ${a.channels.size}개 항목은 문서 농도 기준 이내이며 장비 위험 경보도 없습니다.")
    }.joinToString("\n")

    fun actions(a: GasRiskAssessment): List<String> = when (a.level) {
        GasRiskLevel.WITHIN -> listOf("환기와 정기 측정을 유지하고 작업허가 조건을 확인하세요.")
        GasRiskLevel.ATTENTION -> listOf(
            "${subjects(a)}의 다음 측정값과 비교하고 감시를 유지하세요. 한 번의 값만으로 상승·하강 추세를 단정하지 마세요.",
            "외부 감시인과 연락을 유지하고 해당 항목의 변화를 공유하세요.")
        GasRiskLevel.WARNING -> listOf(
            "${report(a)} 정보를 감시인에게 알리고 측정기와 환기 상태 점검을 요청하세요.",
            "문서 농도 기준을 벗어나거나 장비 위험 경보·환기 중단이 발생하면 작업을 중단하고 밀폐공간 밖으로 대피하세요.")
        GasRiskLevel.DANGER -> listOf(
            "작업을 즉시 중단하고 현장 비상절차에 따라 밀폐공간 밖으로 대피하세요.",
            "외부 감시인에게 ${report(a)} 정보를 알리고 퇴장 인원을 확인하세요.")
        GasRiskLevel.CRITICAL -> listOf(
            "작업을 즉시 중단하고 밀폐공간 밖으로 대피하세요. 측정을 더 하려고 내부에 머무르지 마세요.",
            "감시인·감독관에게 ${subjects(a)}의 고위험 상황을 긴급 전파하고 대피 인원 확인·추가 출입 통제를 요청하세요.",
            "재해자를 발견하면 119에 신고하세요. 공기 상태가 확인되지 않거나 적절한 호흡용 보호구가 없으면 구조하러 들어가지 마세요.")
        GasRiskLevel.UNKNOWN -> listOf(
            "${missing(a).joinToString("·").ifBlank { "최신 측정" }}의 연결·센서 상태를 확인하고 새 측정값을 확보하세요.",
            "값을 확인하기 전에는 작업 가능으로 판단하지 마세요. 이미 대피 경보가 울리고 있다면 대피 조치를 유지하세요.")
    }
}
