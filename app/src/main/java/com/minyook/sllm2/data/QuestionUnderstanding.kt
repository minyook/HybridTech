/* 소스 안내
 * 구어체를 검색용 질의로 정규화한다. 사용자의 화면/기록 원문과 검색 표현을 분리한다.
 */
package com.minyook.sllm2.data

/**
 * Coordinator가 검색 질의에만 적용하는 도메인 표현 정규화. 구어체/동의 표현을 검색 용어로 맞춘다.
 * 사용자가 입력한 UI/기록 원문은 보존하고, 질문 문장을 특정 정답이나 페이지 번호에 직접 연결하지 않는다.
 */
internal object QuestionUnderstanding {
    private val measurementTiming = Regex("(?:측정|재측정)\\s*시기")
    private val measurementRole = Regex("(?:측정\\s*)?(?:담당자|측정자|측정자의\\s*자격|누가(?:\\s*측정해야\\s*하는지)?)")
    private val measurementException = Regex("(?:농도\\s*)?기준(?:을|이|에서)?\\s*(?:벗어났을|벗어날|벗어난|초과했을|초과할)\\s*(?:때|경우)(?:의)?\\s*(?:조치|대응)(?:\\s*방법)?")
    private val requirementSuffix = Regex("(?:을|를|는|은)?\\s*(?:각각\\s*)?(?:알려|설명해|정리해)(?:\\s*(?:줘|주세요|줄래|주실래요))?[.!?？]*$")
    private val standardGasSubject = Regex("(?:산소(?:와|·| 및)?\\s*)?(?:유해)?가스(?:의)?\\s*(?:농도)?")

    /** Separates an explicit list of measurement attributes while keeping its measurement context. */
    fun measurementRequirements(question: String): List<String>? {
        val pieces = question.trim().split(Regex("[,，]\\s*|\\s+(?:그리고|및)\\s+"))
        if (pieces.size < 2) return null
        val timing = measurementTiming.find(pieces.first()) ?: return null
        if (timing.range.last != pieces.first().trimEnd().lastIndex) return null
        val context = pieces.first().substring(0, timing.range.first).trim()
        if (!Regex("산소|가스|밀폐공간|작업").containsMatchIn(context)) return null
        val requirements = pieces.drop(1).map { part ->
            val text = part.replace(requirementSuffix, "").trim().trimEnd('.', '?', '？')
            when {
                measurementRole.matches(text) -> if (standardGasSubject.matches(context))
                    "산소 유해가스 농도 측정자의 자격" else "$context 측정자 자격"
                measurementException.matches(text) -> "$context 측정 $text"
                else -> return null
            }
        }
        return listOf(pieces.first().trim()) + requirements.distinct()
    }

    private val numberedPresentation = Regex(
        """\s*(?:핵심\s*)?\d+\s*(?:개|가지|항목)(?:로|를)?\s*(?:정리|설명|알려)(?:해\s*)?(?:줘|주세요|해요)?[.!?]?\s*각\s*(?:항목|단계|조건|사항)[^.?!]*[.?!]?$""",
    )
    private val presentationSuffix = Regex(
        """\s+(?:(?:내용(?:을)?\s*)?(?:빠뜨리지|누락하지)\s*말고\s*)?(?:자세히|자세하게|상세히|상세하게|쉽게|간단히)\s*(?:설명해|알려|정리해)(?:\s*(?:줘|주세요|줄래|주실래요))?[.!?？]*$""",
    )

    fun normalize(question:String):String {
        var q=question
            .let(QuestionFocus::requestText)
            .replace(presentationSuffix, "")
            .replace(Regex("(?<![가-힣])먼데(?=[?？\\s]|$)"),"뭔데")
            .replace(Regex("(?<![가-힣])(?:잴|잰|재는|재야|재나요|재면|재고|재볼|재지)(?:\\s|[?？]|$)")," 측정 ")
            .replace(Regex("위아래(?:랑|로|를)?"),"수직")
            .replace(Regex("가로(?:로|를)?"),"수평")
            .replace(Regex("전기(?:가|는)?\\s*(?:나가(?:거나|면|서)?|끊(?:기면|어지면|기거나))"),"정전")
            .replace(Regex("점심\\s*먹(?:느라|고|으러|은\\s*후)"),"점심시간")
            .replace(Regex("더러워진|더러운"),"오염된")
            .replace(Regex("뜯어|뜯는"),"분해")
            .replace(Regex("멈추면|멈췄|멈춘|멈추는"),"중단")
            .replace(Regex("(?:일시\\s*)?중단(?:했다가|한\\s*뒤|\\s*후)\\s*(?:작업을\\s*)?다시\\s*시작"), "일시 중단하였다가 다시 시작")
        if (GeneralKnowledgeAnswer.numberedItemCount(question) != null) q = q.replace(numberedPresentation, "")
        if("측정" in q&&"산소" in q)q=q.replace(Regex("(?<!유해)가스"),"유해가스")
        if("송기마스크" in q)q=q.replace("호스","송기라인")
        if(Regex("질소|아르곤|불활성").containsMatchIn(q))q=q.replace(Regex("실수로\\s*열지\\s*않도록"),"잘못된 조작 방지")
        if(Regex("심폐소생술|CPR|cpr|가슴압박|흉부압박").containsMatchIn(q))q=q.replace(Regex("계속\\s*해야|계속\\s*해요|계속\\s*할"),"반복")
        return q.replace(Regex("\\s+")," ").trim()
    }
}
