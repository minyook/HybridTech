package com.minyook.sllm2.data

import com.minyook.sllm2.gas.GasRiskAssessment

/** Retrieve the actual corpus, then select verified numerical clauses and relevant actions.
 * A missing/error result never enables ungrounded general-knowledge generation. */
internal object SensorRagEvidence {
    val queries = listOf(
        "밀폐공간 적정공기의 산소 황화수소 일산화탄소 이산화탄소 농도 기준은 무엇인가요?",
        "밀폐공간 작업허가서 양식의 허가기준 공기농도 중 폭발하한 값(LFL)의 기준을 알려주세요.",
        "밀폐공간에서 적정공기가 유지되지 않는 경우 근로자 대피 조치는 무엇인가요?",
    )
    data class Evidence(val sources: List<RetrievedChunk>, val context: String, val missing: List<String>)

    fun select(a: GasRiskAssessment, results: List<SearchResolution>, detailed: Boolean = true, includeDemoPolicy: Boolean = true): Evidence {
        val allowed = a.channels.map { it.criterion.evidence.documentId }.toSet() + "confined_space_checklist_2026"
        val sources = results.flatMap { it.sources }.filter { it.chunk.documentId in allowed }
            .groupBy { it.chunk.id }.values.map { group -> group.first().copy(
                evidence = group.flatMap { FocusedEvidence.selected(it) }.distinctBy { it.text }) }
        fun compact(s: String) = s.replace(Regex("\\s+"), "")
        val found = a.channels.filter { channel ->
            val e = channel.criterion.evidence
            sources.any { it.chunk.documentId == e.documentId && it.chunk.pageNumber == e.page &&
                compact(e.quote) in compact(it.chunk.body) }
        }
        val actions = sources.flatMap { source -> FocusedEvidence.selected(source).map { source to it } }
            .filter { (_, p) -> Regex("대피|작업\\s*(?:중지|중단)|적정공기.*유지").containsMatchIn(p.text) }
            .sortedByDescending { "대피" in it.second.text }
            .distinctBy { it.second.text }.take(4)
        val missing = (a.channels - found.toSet()).map { it.criterion.channel.label } +
            if (actions.none { "대피" in it.second.text }) listOf("대피 조치") else emptyList()
        val context = found.joinToString("\n") { row ->
            val e = row.criterion.evidence
            "${row.criterion.channel.label} 기준: ${row.criterion.description()}." + if (detailed) " 원문: ${e.quote} (출처 ${e.title} ${e.page}쪽)" else ""
        } + "\n\n" + actions.take(if (detailed) 4 else 2).joinToString("\n") { (source, p) ->
            if (detailed) "${source.chunk.documentTitle} ${source.chunk.pageNumber}쪽: ${p.text}" else p.text
        }
        return Evidence(sources, context + a.demoPolicyText.takeIf { includeDemoPolicy && it.isNotBlank() }?.let { "\n\n$it" }.orEmpty(), missing)
    }
}
