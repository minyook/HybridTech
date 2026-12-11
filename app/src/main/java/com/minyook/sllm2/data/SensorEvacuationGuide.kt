package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*
import org.json.JSONObject

data class SensorEvacuationAdvice(val title: String, val steps: List<String>, val sources: List<GasEvidence>)

/** Reviewed document guidance, separate from the model's decision and its success metrics.
 * The source clauses must still exist in the bundled guide before these steps can be shown. */
internal class SensorEvacuationGuide private constructor(private val sources: List<GasEvidence>) {
    fun forAssessment(a: GasRiskAssessment): SensorEvacuationAdvice {
        val title = when (a.level) {
            GasRiskLevel.WITHIN -> "유지할 사항"
            GasRiskLevel.ATTENTION -> "다음 측정에서 확인할 사항"
            GasRiskLevel.WARNING -> "지금 점검할 사항"
            GasRiskLevel.DANGER -> "지금 대피하는 방법"
            GasRiskLevel.CRITICAL -> "고위험 현장 대응"
            GasRiskLevel.UNKNOWN -> "측정 복구 전 조치"
        }
        val relevant = when (a.level) {
            GasRiskLevel.WITHIN -> setOf(21)
            GasRiskLevel.ATTENTION -> setOf(21, 35)
            GasRiskLevel.WARNING -> setOf(21, 29, 34)
            GasRiskLevel.DANGER -> setOf(29, 35)
            GasRiskLevel.CRITICAL -> setOf(29, 34, 35, 44)
            GasRiskLevel.UNKNOWN -> setOf(21, 29)
        }
        return SensorEvacuationAdvice(title, GasSituation.actions(a), sources.filter { it.page in relevant })
    }

    companion object {
        fun fromDocuments(seed: String): SensorEvacuationGuide {
            val chunks = JSONObject(seed).getJSONArray("chunks")
            val pages = List(chunks.length()) { chunks.getJSONObject(it) }
                .filter { it.getString("documentId") == "confined_space_safety_guide_2022" }
            fun source(page: Int, clauses: List<String>): GasEvidence {
                val chunk = pages.single { it.getInt("pageNumber") == page }
                val body = chunk.getString("body")
                val compact = body.replace(Regex("\\s+"), "")
                require(clauses.all { it in compact }) { "대피 요령의 원문 $page 쪽을 확인하지 못했습니다." }
                return GasEvidence(chunk.getString("documentId"), chunk.getString("documentTitle"), page, body)
            }
            return SensorEvacuationGuide(listOf(
                source(21, listOf("환기실시후공기상태를재측정", "비상연락체계")),
                source(29, listOf("환기가중단", "즉시밀폐공간외부로대피")),
                source(34, listOf("감시인", "관리감독자에게통보")),
                source(35, listOf("퇴장시킬때마다인원을점검", "외부의감시인간에항상연락")),
                source(44, listOf("119", "공기상태가안전한지확인할수없거나", "구조대가올때까지기다리")),
            ))
        }
    }
}

internal object SensorResponseText {
    fun concentrations(a: GasRiskAssessment): String = GasChannel.entries.joinToString(" · ") { channel ->
        val name = when (channel) { GasChannel.OXYGEN -> "O₂"; GasChannel.H2S -> "H₂S"; GasChannel.CO -> "CO"; GasChannel.CO2 -> "CO₂"; GasChannel.LEL -> "LEL" }
        val value = a.channels.firstOrNull { it.criterion.channel == channel }?.value
        "$name ${value?.let { number(it) + channel.unit } ?: "미측정"}"
    }

    // An unaccepted model response is never substituted into the visible answer.
    fun body(result: SensorAnswerResult): String {
        if (result.evacuationAdvice == null) return if (result.modelAccepted) result.text
            else "**${result.assessment.level.displayLabel}**\n\n${GasSituation.reason(result.assessment)}\n\n${result.assessment.action}"
        val reason = result.decision?.explanation?.takeIf { result.modelAccepted && it.isNotBlank() }
            ?: GasSituation.reason(result.assessment)
        return "**${result.assessment.level.displayLabel}**\n\n$reason"
    }
}
