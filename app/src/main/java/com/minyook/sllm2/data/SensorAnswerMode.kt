package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*
import org.json.JSONArray
import org.json.JSONObject

/** Keep explanation consistency separate from an independent model risk judgment. */
enum class SensorAnswerMode(val description: String) {
    INDEPENDENT("모델 독립 판정"),
    GROUNDED("확정 사실 기반 설명"),
}

/** Immutable, document-derived facts for the explanation path. Never used by the independent
 * evaluation path, and never substituted for generated tokens or model latency. */
internal object SensorGroundedContext {
    fun facts(a: GasRiskAssessment): JSONObject = JSONObject()
        .put("simulated", a.simulated)
        .put("policyVersion", a.policyVersion)
        .put("confirmedVerdict", a.level.modelLabel)
        .put("deviceAlarm", a.deviceAlarm)
        .put("causeGases", JSONArray(GasSituation.affected(a).map { it.criterion.channel.label }))
        .put("issues", JSONArray(a.issues))
        .put("requiredActions", JSONArray(GasSituation.actions(a)))
        .put("measurements", JSONArray(a.channels.map { row ->
            val rule = row.criterion
            JSONObject().put("gas", rule.channel.label).put("unit", rule.channel.unit)
                .put("value", row.value ?: JSONObject.NULL)
                .put("documentLowerInclusive", rule.lowerInclusive ?: JSONObject.NULL)
                .put("documentUpperExclusive", rule.upperExclusive)
                .put("documentRelation", when {
                    row.value == null -> "unmeasured"
                    rule.lowerInclusive != null && row.value < rule.lowerInclusive -> "below_lower"
                    row.value >= rule.upperExclusive -> "at_or_above_upper"
                    else -> "within_document_bounds"
                })
                .put("confirmedBand", row.level.modelLabel)
                .put("source", JSONObject().put("documentId", rule.evidence.documentId)
                    .put("page", rule.evidence.page))
        }))

    fun question(a: GasRiskAssessment, asked: String): String =
        "$asked\n\n[문서 기준으로 확인한 사실]\n${facts(a)}"

    fun prompt(question: String, evidence: String, detailed: Boolean): String = """
        문서 기준으로 코드가 확인한 측정 사실과 대응 조치를 한국어로 설명하세요.
        confirmedVerdict와 각 가스의 confirmedBand·documentRelation을 유지하세요. 위험 단계를 새로 계산하지 마세요.
        simulated=true인 단계는 앱 시연 설정입니다. 문서 농도 기준과 구분하세요.
        첫 줄은 confirmedVerdict — 경보 여부입니다. 기준 이내·관심은 경보 없음, 주의·위험·긴급은 경보 필요, 확인 필요는 경보 확인 필요입니다.
        둘째 줄은 requiredActions에 근거한 행동 문장입니다. 위험·긴급이면 작업 중단과 외부 대피를 모두 포함하세요.
        ${if (detailed) "셋째 줄부터 causeGases의 모든 항목에 대해 확인한 사실과 문서 대응의 이유를 설명하세요. below_lower는 하한 미달, at_or_above_upper는 상한 이상, within_document_bounds는 문서 기준 이내, unmeasured는 미측정입니다." else "판정과 행동 두 줄로 완결하세요."}
        수치가 필요하면 동일 가스의 value·unit·문서 경계만 정확히 사용하세요. 미측정을 채우지 마세요.
        within_document_bounds인 값은 문서 기준 이탈이라고 설명하지 마세요. 그 값의 confirmedBand가 위험이면 앱 시연 설정의 선제 경보임을 설명하세요.
        시연 경계를 언급할 때는 시연 설정임을 밝히세요.
        문장을 마침표로 완결하고 쪽 번호·예측 시간·발생 원인·작업 허가·안전 보장을 만들지 마세요.

        [검색한 문서 원문]
        $evidence

        [현재 스냅샷과 질문]
        $question
    """.trimIndent()
}
