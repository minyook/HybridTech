package com.minyook.sllm2.data

/** Preserve paragraphs/equations that physically cross a page boundary in the supplied annex. */
internal object SmartIntersectionEvidence {
    private val continuationPages = setOf(2, 4, 7, 8, 9)

    /** A unique matching page is not permission to answer with every section on that page. */
    fun select(question: String, sources: List<RetrievedChunk>, chunks: List<KnowledgeChunk>): List<RetrievedChunk> {
        val traffic = sources.filter { it.chunk.documentId == SmartIntersectionDocument.ID }
        if (traffic.isEmpty()) return sources
        val generic = EvidenceLanguage.generic + setOf("스마트교차로", "시스템", "성능평가", "평가", "수집하는")
        val available = traffic.flatMap { source -> SmartIntersectionDocument.units(source.chunk).orEmpty().map { source to it } }
        val terms = EvidenceLanguage.terms(question).filter { it !in generic }.map(EvidenceLanguage::compact)
            .filter { t -> available.any { (_,u) -> t in EvidenceLanguage.compact(u.text) } }
        if (terms.isEmpty()) return complete(sources, chunks)
        val temporal = Regex("언제|시기|며칠|기간|주기").containsMatchIn(question)
        val examples = question.contains("예시") || question.contains("예제")
        fun score(unit: EvidencePassage): Double {
            val text = EvidenceLanguage.compact(unit.text)
            var value = terms.sumOf { term ->
                val count = Regex(Regex.escape(term)).findAll(text).count()
                val frequency = available.count { (_,u) -> term in EvidenceLanguage.compact(u.text) }
                if (count == 0) 0.0 else kotlin.math.ln(1.0 + available.size.toDouble() / (1 + frequency)) * (1 + .25 * minOf(3,count-1))
            }
            if (temporal && Regex("\\d+\\s*(?:년|월|일|주기|분|시간)").containsMatchIn(text)) value += 3
            if (!examples && text.contains("예시")) value *= .35
            return value
        }
        val ranked = available.map { Triple(it.first,it.second,score(it.second)) }.sortedByDescending { it.third }
        val best = ranked.firstOrNull()?.third ?: 0.0
        if (best <= 0) return complete(sources,chunks)
        val chosen = ranked.filter { it.third >= best * .72 }.take(6).map { it.first to it.second }.toMutableList()
        // Keep local exceptions for the same requested subject, without pulling unrelated sections.
        for ((source,unit) in chosen.toList()) {
            val units = SmartIntersectionDocument.units(source.chunk).orEmpty()
            units.filter { it.section == unit.section && kotlin.math.abs(it.order-unit.order) == 1 &&
                Regex("단,|다만|제외").containsMatchIn(it.text) && terms.any { t -> t in EvidenceLanguage.compact(it.text) }
            }.forEach { chosen += source to it }
        }
        val selected = chosen.groupBy { it.first.chunk.id }.values.map { group ->
            group.first().first.copy(evidence=group.map { it.second }.distinctBy { it.order }.sortedBy { it.order })
        }
        return complete(sources.filter { it.chunk.documentId != SmartIntersectionDocument.ID } + selected,chunks)
    }

    fun complete(sources: List<RetrievedChunk>, chunks: List<KnowledgeChunk>): List<RetrievedChunk> {
        if (sources.none { it.chunk.documentId == SmartIntersectionDocument.ID }) return sources
        val pages = chunks.filter { it.documentId == SmartIntersectionDocument.ID }.associateBy { it.pageNumber }
        val result = sources.toMutableList()
        fun add(page: Int, first: Boolean, score: Double) {
            val chunk = pages[page] ?: return
            val units = SmartIntersectionDocument.units(chunk) ?: return
            val unit = (if (first) units.firstOrNull() else units.lastOrNull()) ?: return
            result += RetrievedChunk(chunk, score, listOf(unit))
        }
        for (source in sources.filter { it.chunk.documentId == SmartIntersectionDocument.ID }) {
            val units = SmartIntersectionDocument.units(source.chunk) ?: continue
            val selected = source.evidence ?: units
            val page = source.chunk.pageNumber
            if (page in continuationPages && selected.any { it.order == units.firstOrNull()?.order }) add(page - 1, false, source.score)
            if (page + 1 in continuationPages && selected.any { it.order == units.lastOrNull()?.order }) add(page + 1, true, source.score)
        }
        return result.groupBy { Triple(it.chunk.documentId,it.chunk.pageNumber,it.chunk.chunkIndex) }.values.map { group ->
            group.first().copy(evidence = group.flatMap { it.evidence ?: FocusedEvidence.units(it.chunk) }.distinctBy { it.order })
        }
    }
}
