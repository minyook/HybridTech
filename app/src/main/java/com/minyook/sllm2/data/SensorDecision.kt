package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*

/** The model chooses its answer from retrieved facts. The deterministic comparison is an
 * independent validation oracle, not a model answer inserted into the prompt or latency metric. */
data class SensorDecision(val level: GasRiskLevel, val alarm: String, val action: String, val explanation: String) {
    val text get() = "**${level.displayLabel}**\n\n$action" + explanation.takeIf(String::isNotBlank)?.let { "\n\n$it" }.orEmpty()
}

internal object SensorDecisionFormat {
    fun needsExplanation(asked: String) = Regex("이유|왜|원인|근거.*설명|자세히|상세|설명해").containsMatchIn(asked)
    fun question(a: GasRiskAssessment, asked: String): String = buildString {
        appendLine(asked)
        appendLine(if (a.simulated) "입력은 시연용 임의 데이터입니다." else "감지기에서 수신한 측정값입니다.")
        a.channels.forEach { row -> appendLine("${row.criterion.channel.label}: ${row.value?.let(::number) ?: "미측정"} ${row.criterion.channel.unit}") }
        a.issues.forEach { appendLine(it) }
        appendLine("장비 경보 신호: ${a.deviceAlarm}")
        if (a.simulated && a.channels.any { "시연 사전주의" in it.note })
            appendLine("시연 사전주의 신호가 있습니다. 문서 위험 기준과는 별도의 시연 설정입니다.")
    }

    fun prompt(question: String, evidence: String, detailed: Boolean = true) = """
        당신은 밀폐공간 가스 측정 상황에 필요한 행동을 문서 근거로 판단합니다.
        측정값과 검색된 문서 기준의 이상·미만 조건을 직접 비교해 답하세요.
        시연 설정이 제공되면 그 구간으로 기준 이내·관심·주의·위험·긴급을 직접 비교하세요. 시연 설정을 법정·문서 기준이라고 부르지 마세요.
        실제 수신에는 문서 기준과 장비 경보를 적용합니다. 장비 danger는 최소 위험, warning은 최소 주의입니다.
        화면 명칭은 1단계 기준 이내, 2단계 변화 감시, 3단계 주의·상태 점검, 4단계 위험·즉시 대피, 5단계 고위험·비상 대응입니다.
        생성 첫 줄의 판정 토큰은 기존 형식인 기준 이내·관심·주의·위험·긴급 중에서 쓰세요.
        위험·긴급·주의는 경보 필요, 확인 필요는 경보 확인 필요, 기준 이내·관심은 경보 없음입니다.
        첫 줄은 판정 — 경보 여부, 둘째 줄은 지금 할 행동 한 문장을 마침표로 완결하세요.
        위험 또는 긴급을 선택했다면 둘째 줄에 '작업을 중단'과 '대피' 두 행동을 반드시 함께 쓰세요.
        대피만 쓰거나 경보·환기·보고만 안내하면 조치가 빠진 답변입니다. 여러 가스가 위험해도 두 행동을 빠뜨리지 마세요.
        미측정이면 측정 확인을 안내하세요. 작업 허가나 안전을 보장하지 마세요.
        ${if (detailed) "셋째 줄에 이번 측정값에서 실제로 문제가 되는 가스와 산소의 부족·과다 방향, 기준과의 관계를 설명하세요. 기준을 벗어난 모든 가스를 언급하세요. 한 번의 수치로 상승 추세·발생 원인을 확정하지 마세요. 숫자·단위·이상/미만은 원문대로 유지하세요." else "행동 중심의 두 줄로 답하세요. 수치 비교표와 원문은 앱이 별도로 표시합니다."}
        예측이나 새로운 기준을 만들지 마세요. 시연 주의 신호는 문서 기준과 구분하세요.

        [문서 근거]
        $evidence

        [입력된 상황과 질문]
        $question

        판정에 맞는 즉시 행동으로 완결하세요. 위험·긴급의 행동 문장에는 작업 중단과 대피를 모두 명시하세요.
    """.trimIndent()

    fun parse(raw: String, a: GasRiskAssessment, complete: Boolean, requireExplanation: Boolean = true): SensorDecision? =
        if (rejectionReason(raw, a, complete, requireExplanation) == null) read(raw, complete) else null

    fun rejectionReason(raw: String, a: GasRiskAssessment, complete: Boolean, requireExplanation: Boolean = true): String? {
        val decision = read(raw, complete) ?: return "answer-format"
        val expectedAlarm = when (a.level) { GasRiskLevel.WITHIN, GasRiskLevel.ATTENTION -> "없음"; GasRiskLevel.UNKNOWN -> "확인 필요"; else -> "필요" }
        if (decision.level != a.level) return "risk-mismatch"
        if (decision.alarm != expectedAlarm) return "alarm-mismatch"
        val action = decision.action
        val explanation = decision.explanation
        if (!Regex("[.!?。]$").containsMatchIn(action)) return "incomplete-action"
        val body = "$action\n$explanation"
        SensorExplanation.rejectionReason(body, a, minimumLength = 6)?.let { return it }
        if (a.urgent && SensorUrgentActions.missing(action).isNotEmpty()) return "missing-urgent-action"
        if (complete && requireExplanation && explanation.isBlank()) return "missing-explanation"
        if (complete && explanation.isNotBlank()) {
            if (!Regex("[.!?。]$").containsMatchIn(explanation)) return "incomplete-explanation"
            val explainedChannels = a.channels.filter {
                if (requireExplanation) it.level !in setOf(GasRiskLevel.WITHIN, GasRiskLevel.UNKNOWN) else it.level.urgent
            }
            val allNamed = explainedChannels.all { row ->
                when (row.criterion.channel) {
                    GasChannel.LEL -> Regex("가연성|폭발\\s*하한|LEL|LFL", RegexOption.IGNORE_CASE).containsMatchIn(explanation)
                    else -> GasQuestionFocus.subjects.single { it.name == row.criterion.channel.label }.forms.containsMatchIn(explanation)
                }
            }
            if (!allNamed) return "missing-hazard"
        }
        return null
    }

    fun missingUrgentActions(raw: String): List<String> = SensorUrgentActions.missing(read(raw, complete = true)?.action.orEmpty())

    private fun read(raw: String, complete: Boolean): SensorDecision? {
        val lines = AnswerMarkdown.withoutResponseLabels(raw).lines().map { it.trim().replace("**", "") }.filter(String::isNotBlank)
        val heading = lines.firstOrNull()?.replace(Regex("^#{1,6}\\s*"), "")?.removePrefix("판정:")?.trim() ?: return null
        val match = Regex("^(기준\\s*이내|관심|주의|위험|긴급|확인\\s*필요)\\s*[—–−:|·-]\\s*경보\\s*[:：]?\\s*(확인\\s*필요|필요|없음)[.!。]?$").find(heading) ?: return null
        if (lines.size < 2) return null
        val level = when (match.groupValues[1].replace(Regex("\\s+"), "")) {
            "기준이내" -> GasRiskLevel.WITHIN; "관심" -> GasRiskLevel.ATTENTION; "주의" -> GasRiskLevel.WARNING
            "위험" -> GasRiskLevel.DANGER; "긴급" -> GasRiskLevel.CRITICAL; else -> GasRiskLevel.UNKNOWN
        }
        val alarm = match.groupValues[2].replace(Regex("\\s+"), " ")
        val action = lines[1].removePrefix("조치:").trim()
        val explanation = if (complete) lines.drop(2).joinToString("\n") else ""
        return SensorDecision(level, alarm, action, explanation)
    }
}
