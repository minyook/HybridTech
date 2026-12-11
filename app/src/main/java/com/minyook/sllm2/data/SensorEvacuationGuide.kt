package com.minyook.sllm2.data

import com.minyook.sllm2.gas.*
import org.json.JSONObject

data class SensorEvacuationAdvice(val title: String, val steps: List<String>, val sources: List<GasEvidence>)

/** Reviewed document guidance, separate from the model's decision and its success metrics.
 * The source clauses must still exist in the bundled guide before these steps can be shown. */
internal class SensorEvacuationGuide private constructor(private val sources: List<GasEvidence>) {
    fun forAssessment(a: GasRiskAssessment): SensorEvacuationAdvice {
        val first = when (a.level) {
            GasRiskLevel.WITHIN -> "환기와 농도 측정을 유지하세요. 위험 경보가 울리거나 환기가 중단되면 작업을 멈추고 밀폐공간 밖으로 대피하세요."
            GasRiskLevel.ATTENTION -> "농도 변화를 확인하고 외부 감시인과 연락을 유지하세요. 위험 경보나 환기 중단 시에는 작업을 멈추고 밀폐공간 밖으로 대피하세요."
            GasRiskLevel.WARNING -> "측정값을 감시인에게 알리고 환기·측정 상태를 확인하세요. 위험 경보가 울리거나 환기가 중단되면 작업을 멈추고 밀폐공간 밖으로 대피하세요."
            GasRiskLevel.DANGER, GasRiskLevel.CRITICAL -> "즉시 작업을 중단하고 밀폐공간 밖으로 대피하세요."
            GasRiskLevel.UNKNOWN -> "측정이 확인되지 않은 상태를 기준 이내로 판단하지 마세요. 대피 경보가 울리고 있거나 환기가 중단됐다면 작업을 멈추고 밀폐공간 밖으로 대피하세요."
        }
        return SensorEvacuationAdvice(if (a.urgent) "지금 대피하는 방법" else "대피가 필요할 때", listOf(
            first,
            "밖의 감시인에게 상황을 알리고 퇴장 인원을 확인하세요.",
            "사람이 쓰러져 있다면 119에 신고하세요. 공기 상태가 확인되지 않거나 적절한 호흡용 보호구가 없으면 들어가지 말고 밖에서 구조대를 기다리세요.",
        ), sources)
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
                source(29, listOf("환기가중단", "즉시밀폐공간외부로대피")),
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
    fun body(result: SensorAnswerResult): String = if (result.modelAccepted) result.text
        else "**${result.assessment.level.label}**\n\n${result.assessment.action}"
}
