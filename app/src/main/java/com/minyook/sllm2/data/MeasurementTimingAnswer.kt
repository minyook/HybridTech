package com.minyook.sllm2.data

/** Direct answer for the documented remeasurement timing, backed by the actual clause. */
internal class MeasurementTimingAnswer(chunks: List<KnowledgeChunk>) {
    private val source by lazy {
        chunks.asSequence().mapNotNull { chunk ->
            val timing = timingClause.find(chunk.body)?.groupValues?.get(1) ?: return@mapNotNull null
            val passage = FocusedEvidence.units(chunk).firstOrNull { timing in it.text } ?: return@mapNotNull null
            timing to RetrievedChunk(chunk, 1.0, listOf(passage))
        }.firstOrNull()
    }

    fun resolve(question: String): SearchResolution? {
        if (!restartQuestion.matches(EvidenceLanguage.compact(question))) return null
        val (timing, reference) = source ?: return null
        return SearchResolution(
            question = question,
            sources = listOf(reference),
            status = "answered",
            message = "",
            method = "measurement-restart-timing",
            searchComplete = true,
            answerBody = "$timing 산소와 유해가스 농도를 측정해야 합니다.",
        )
    }

    private companion object {
        val timingClause = Regex("""\(측정\s*시기\)\s*①[^②]+②\s*(작업을 일시 중단하였다가 다시 시작하기 전)\s*,?\s*③[^.]+측정을 하여야 합니다""")
        val restartQuestion = Regex(
            "(?:밀폐공간)?작업(?:을|이)?(?:잠깐|잠시|일시)?중단(?:하였다가|했다가|다가|한뒤|후)?" +
                "(?:다시시작(?:하기)?|재개(?:하기|할)?)(?:전(?:에|이)?|때)?" +
                "(?:(?:산소(?:와|및)?(?:유해)?가스|가스|유해가스)(?:의)?(?:농도)?(?:는|를|을)?)?" +
                "(?:언제)?(?:다시)?(?:측정|재측정)(?:해야하나요|해야해요|해야하나|하나요|해야돼요|해야되나요|해야해|해야|시기|하죠|하나|인가요|할까요|나요)?",
        )
    }
}
