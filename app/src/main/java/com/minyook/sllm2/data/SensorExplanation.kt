package com.minyook.sllm2.data

import com.minyook.sllm2.gas.GasRiskAssessment
import com.minyook.sllm2.gas.GasRiskLevel

/** Numeric tables and severity are rendered from the assessed snapshot, outside model-authored text. */
internal object SensorExplanation {
    fun isCurrentSituationQuestion(question: String): Boolean {
        if ("기준" in question && !Regex("대피|이\\s*(?:값|수치|농도)|측정값|센서값").containsMatchIn(question)) return false
        val current = Regex("지금|현재|이\\s*(?:값|수치|농도)|측정값|센서값").containsMatchIn(question)
        val action = Regex("대피|경보|알람|위험|안전|조치|어떻게|상태|어때|얼마|보여").containsMatchIn(question)
        val subject = Regex("가스|산소|농도|센서|감지기|측정값|대피|작업").containsMatchIn(question)
        return (current && action && subject) || Regex("^\\s*(?:지금\\s*)?대피(?:해야|할까|하나요|해도)").containsMatchIn(question)
    }

    fun snapshotAnswer(a: GasRiskAssessment?): String {
        if (a == null) return "현재 확인할 수 있는 센싱 데이터가 없습니다. 감지기 연결과 최신 측정값을 확인해 주세요. 현재 측정값 없이 작업 가능 여부를 판단할 수 없습니다."
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.KOREA).format(java.util.Date(a.measuredAtMillis))
        return "**${if (a.simulated) "시연 데이터 · " else ""}${a.level.label}**\n\n${a.action}\n\n" +
            a.channels.joinToString("\n") { "- ${it.text} (문서 기준 ${it.criterion.description()})" } +
            a.issues.takeIf { it.isNotEmpty() }?.joinToString("\n", "\n\n").orEmpty() +
            "\n\n측정 $time · ${a.deviceName}. 이 답변은 해당 시점의 수신 데이터와 문서 기준을 비교한 결과입니다."
    }

    fun question(a: GasRiskAssessment) = """
        수신한 가스 측정 상황을 작업자에게 설명하세요.
        확정된 상태: ${a.level.label}
        반드시 유지할 행동: ${a.action}
        ${if (a.simulated) "시연용 임의 데이터이며 실제 현장 측정이 아닙니다." else "장비에서 수신한 값입니다."}
        제공된 문서와 판정 이유만 사용해 원인과 다음 행동을 자연스러운 한국어로 설명하세요.
        수치표와 측정 시각은 화면에 별도로 표시됩니다. 필요한 숫자를 설명할 때는 해당 가스의 측정값·단위·문서 기준과 비교 조건을 정확히 유지하세요.
        새 위험 등급, 예측 시간, 작업 가능·재진입 승인, 안전 보장 또는 추측을 만들지 마세요.
        사전주의 설정은 시연 설정이며 문서의 위험 기준이라고 설명하지 마세요.
    """.trimIndent()

    /** Sensor tables already present exact values; generic RAG's request to repeat every value conflicts here. */
    fun generationPrompt(question: String, evidence: String) = """
        당신은 작업자의 현재 센싱 상태를 설명합니다.
        앱이 확인한 상태와 조치를 유지하고, 위험 원인과 바로 해야 할 행동을 한국어 본문으로 설명하세요.
        수치표와 출처 링크는 앱이 별도로 표시합니다. 필요한 측정값과 기준은 대상 가스·숫자·단위·이상/미만 조건을 정확히 유지하세요.
        쪽 번호, 시간 예측과 새로운 숫자를 만들지 말고 원인과 행동을 설명하세요.
        아래에 제공된 사실과 행동만 사용하세요. 새로운 농도 기준, 신체 증상이나 원인을 추측하지 마세요.
        위험 상태의 설명에는 작업 중단과 대피를 반드시 포함하세요.
        작업 가능 여부를 승인하거나 안전을 보장하지 마세요. 미래 예측과 재진입 조건을 논하지 마세요.
        출력 규칙을 되풀이하거나 답변 예고로 끝내지 말고 실제 설명을 완결하세요.

        [확인된 측정 상태와 원문 근거]
        $evidence

        [현재 상태와 필요한 안내]
        $question
    """.trimIndent()

    fun accept(raw: String, a: GasRiskAssessment): String? {
        val text = AnswerMarkdown.withoutResponseLabels(raw).trim()
        return text.takeIf { rejectionReason(raw, a) == null }
    }

    fun rejectionReason(raw: String, a: GasRiskAssessment, minimumLength: Int = 15): String? {
        val text = AnswerMarkdown.withoutResponseLabels(raw).trim()
        val withoutFormula = text.replace(Regex("(?i)CO₂|CO2|O₂|O2|H₂S|H2S"), "가스")
        if (text.length < minimumLength) return "incomplete"
        if (!SensorNumberGuard.accepts(text, a)) return "unsupported-gas-quantity"
        if (SensorSafetyLanguage.unsupported(withoutFormula)) return "unsupported-conclusion"
        if (a.level == GasRiskLevel.DANGER && SensorUrgentActions.missing(text).isNotEmpty()) return "missing-urgent-action"
        val oxygen = a.channels.firstOrNull { it.criterion.channel == com.minyook.sllm2.gas.GasChannel.OXYGEN }
        if (oxygen?.level == GasRiskLevel.DANGER && oxygen.value != null) {
            val low = oxygen.criterion.lowerInclusive?.let { oxygen.value < it } == true
            val subject = "산소(?:\\s*농도)?(?:가|는|이|은|의)?\\s*(?:기준(?:보다|을)?\\s*)?"
            val contradiction = subject + if (low) "(?:과다|과잉|높|상승|초과|고농도)" else "(?:부족|결핍|낮)"
            if (Regex(contradiction).containsMatchIn(text)) return "oxygen-direction"
        }
        if (a.level == GasRiskLevel.UNKNOWN && !Regex("확인|미측정|수신|오류").containsMatchIn(text)) return "missing-data-qualifier"
        return null
    }
}
