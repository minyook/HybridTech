package com.minyook.sllm2.data

/** Checks the generated answer before showing it as supported by the linked documents. */
internal object DocumentGeneration {
    private val numbered = Regex("""^(\d+)\.\s+(.+)$""")
    private val sentenceEnd = Regex("""\.(?=\s|$)|[!?。！？]""")
    private val quantities = Regex(
        """\d+(?:[,.]\d+)*(?:\s*[~～–-]\s*\d+(?:[,.]\d+)*)?\s*(?:%|ppm|ppb|mg/m[³3]|m[³3]/min|시간|분|초|미터|미리|mm|cm|m\b|회|개소)(?:\s*(?:이상|이하|미만|초과|이내))?""",
        RegexOption.IGNORE_CASE,
    )
    private val unsafeConclusion = Regex(
        """(?:작업|출입|진입|재개)(?:은|는|이|가|을|를)?\s*(?:가능합니다|허용됩니다|해도 됩니다|할 수 있습니다)|안전합니다|문제없습니다|생략해도 됩니다""",
    )
    private val asksForQuantity = Regex(
        """(?:농도|수치|노출|허용)\s*(?:기준|범위|상한|하한|한계)|(?:기준|범위|상한|하한|한계)(?:은|는|이|가)?\s*(?:얼마|몇)|몇\s*(?:%|ppm|분|초|시간|회|개|m|미터)|얼마나\s*(?:높|낮|오래|멀)|수량|개수""",
        RegexOption.IGNORE_CASE,
    )
    private val condition = Regex("""않|금지|경우|다면|(?:일|할|될|었을|졌을)\s*때|이상|이하|미만|초과|보류""")
    private val internalCitation = Regex("""\be\d+-\d+\b""")
    private val afterWork = Regex("""작업\s*(?:전\s*[·ㆍ/,]\s*중\s*[·ㆍ/,]\s*후|(?:완료|종료)\s*후|후)(?!속)""")
    private val permitChanges = Regex("""갱신|재발급|재승인""")
    private val answerEnding = Regex("""(?:합니다|됩니다|입니다|습니다|세요|십시오|해야\s*해요|해야\s*돼요)(?=[.!?。！？\s*]|$)""")
    private val documentListItem = Regex("""^([①-⑳])\s*(.+)""")
    private val listPrefix = Regex("""^(?:\d+[.)]|[①-⑳]|[-*+])\s+""")
    private val headingPrefix = Regex("""^#{1,6}\s+""")
    private val sentenceSpace = Regex("""(?<=[.!?。！？])\s+""")
    private val whitespace = Regex("""\s+""")
    private val actionEnding = Regex("""(확인|점검|설치|배치|유지|중단|준비|실시|사용|착용|기록|보류|측정|통보)합니다$""")
    private val mandatoryEvidence = Regex("""반드시|하여야|해야|하십시오|하십시|없다면|없거나|확인할\s*수\s*없|금지""")
    private val proceduralQuestion = Regex("절차|방법|조치|직무|자격|시기|주의")
    private val listQuestion = Regex("자격|직무|목록|종류|누가|담당자|측정자|항목|준비물")

    /** Publishes only complete statements that retain the selected passage's wording and qualifiers. */
    internal class StreamingPreview(plan: DocumentAnswerPlan) {
        private val reference = plan.evidence.mapTo(mutableSetOf()) { statementKey(it.text) }
        private val headings = plan.evidence.mapTo(mutableSetOf()) { statementKey(it.section) }
        private val requestedCount = GeneralKnowledgeAnswer.numberedItemCount(plan.question)
        private var lastPrefix: String? = null
        private var published: String? = null

        fun next(raw: String): String? {
            val prefix = AnswerMarkdown.previewPrefix(raw) ?: return null
            if (prefix == lastPrefix) return null
            lastPrefix = prefix
            val body = AnswerMarkdown.formatPreview(prefix) ?: return null
            val display = AnswerMarkdown.withoutResponseLabels(prefix).trim()
            if (published?.let { it == display || !display.startsWith(it) } == true ||
                unsafeConclusion.containsMatchIn(body) || internalCitation.containsMatchIn(body)
            ) return null

            val lines = body.lines().map(String::trim).filter(String::isNotEmpty)
            if (requestedCount != null) {
                if (lines.size > requestedCount) return null
                for ((index, line) in lines.withIndex()) {
                    val match = numbered.matchEntire(line) ?: return null
                    val sentence = match.groupValues[2]
                    if (match.groupValues[1].toIntOrNull() != index + 1 || !isSingleCompleteSentence(sentence)) return null
                }
            }
            var hasStatement = false
            for (line in lines) {
                val heading = headingPrefix.find(line)
                if (heading != null) {
                    if (statementKey(line.drop(heading.value.length)) !in headings) return null
                    continue
                }
                val statement = line.replaceFirst(listPrefix, "")
                if (statementKey(statement) !in reference &&
                    statement.split(sentenceSpace).any { statementKey(it) !in reference }
                ) return null
                hasStatement = true
            }
            if (!hasStatement) return null
            published = display
            return display
        }
    }

    private fun statementKey(text: String): String = text.trim().replaceFirst(listPrefix, "")
        .replace("**", "").trimEnd('.', '。').replace(whitespace, "")
        .replace(actionEnding, "$1")

    fun accept(raw: String, plan: DocumentAnswerPlan, limitReached: Boolean): String? {
        val answer = AnswerMarkdown.withoutResponseLabels(raw).trim()
        if (limitReached || answer.isBlank() || unsafeConclusion.containsMatchIn(answer) || internalCitation.containsMatchIn(answer) ||
            QuestionAnswerVerifier.contradictsSources(plan.question, answer, plan.sources)
        ) return null

        val reference = plan.evidence.joinToString("\n") { it.text }
        if (afterWork.containsMatchIn(answer) && !afterWork.containsMatchIn(reference)) return null
        if (permitChanges.findAll(answer).any { it.value !in reference }) return null
        val answerQuantities = quantitiesIn(answer)
        if (!quantitiesIn(reference).containsAll(answerQuantities)) return null
        if (asksForQuantity.containsMatchIn(plan.question) && !answerQuantities.containsAll(quantitiesIn(plan.body))) return null

        val count = GeneralKnowledgeAnswer.numberedItemCount(plan.question)
        if (count == null) {
            if (!answerEnding.containsMatchIn(answer) || !overlaps(answer, reference)) return null
            // A shared title is insufficient support for a procedure. Its mandatory source
            // statements must also survive summarization, including their original conditions.
            val mandatory = if (proceduralQuestion.containsMatchIn(plan.question)) {
                plan.evidence.flatMap { it.text.split(sentenceSpace) }.filter(mandatoryEvidence::containsMatchIn).distinct()
            } else emptyList()
            val missingMandatory = mandatory.filter { !overlaps(it, answer) ||
                (condition.containsMatchIn(it) && !condition.containsMatchIn(answer)) }
            if (mandatory.isNotEmpty() && missingMandatory.size == mandatory.size) return null
            val requirements = plan.requirements.ifEmpty {
                if (listQuestion.containsMatchIn(plan.question)) listOf(DocumentRequirement(plan.question, plan.sources, null, direct = true))
                else emptyList()
            }
            val directLists = requirements.associateWith(::directListItems).filterValues { it.isNotEmpty() }
            val normalized = EvidenceLanguage.compact(answer)
            if (directLists.values.flatten().any { EvidenceLanguage.compact(it) !in normalized }) return null
            val completed = if (missingMandatory.isEmpty()) answer else answer +
                "\n\n### 함께 확인할 사항\n\n" + missingMandatory.flatMap(AnswerMarkdown::evidenceLines).joinToString("\n\n")
            val missing = missingRequirements(completed, plan.requirements.filterNot(directLists::containsKey))
            if (missing.isEmpty()) return completed
            if (missing.size == plan.requirements.size) return null
            return "$completed\n\n${DocumentAnswerPlan.requirementBody(missing)}"
        }

        val rows = answer.lines().map(String::trim).filter(String::isNotEmpty)
        if (rows.size != count) return null
        val reviewedRows = if (plan.directAnswer) plan.body.lines().mapNotNull { numbered.matchEntire(it)?.groupValues?.get(2) } else emptyList()
        val seen = mutableSetOf<String>()
        for ((index, row) in rows.withIndex()) {
            val match = numbered.matchEntire(row) ?: return null
            val sentence = match.groupValues[2]
            if (match.groupValues[1].toIntOrNull() != index + 1 || !isSingleCompleteSentence(sentence) ||
                !seen.add(EvidenceLanguage.compact(sentence))
            ) return null
            val expected = reviewedRows.getOrNull(index)
            if (!overlaps(sentence, expected ?: reference) ||
                (expected != null && condition.containsMatchIn(expected) && !condition.containsMatchIn(sentence))
            ) return null
        }
        return rows.joinToString("\n")
    }

    private fun isSingleCompleteSentence(sentence: String): Boolean =
        sentence.isNotEmpty() && sentence.last() in ".!?。！？" && sentenceEnd.findAll(sentence).count() == 1

    private fun directListItems(requirement: DocumentRequirement): List<String> {
        if (!requirement.direct || requirement.answerBody != null) return emptyList()
        return requirement.sources.flatMap(FocusedEvidence::selected).groupBy { it.section }.values.flatMap { section ->
            val items = section.mapNotNull { documentListItem.matchEntire(it.text) }
            if (items.size >= 2 && items.first().groupValues[1] == "①") items.map { it.groupValues[2] } else emptyList()
        }
    }

    private fun missingRequirements(answer: String, requirements: List<DocumentRequirement>): List<DocumentRequirement> {
        if (requirements.isEmpty()) return emptyList()
        val units = requirements.map { requirement ->
            listOfNotNull(requirement.answerBody).ifEmpty {
                requirement.sources.flatMap(FocusedEvidence::selected).map { it.text }.distinct()
            }
        }
        val sentences = answer.split(Regex("(?<=[.!?。！？])\\s+|\\n+")).filter(answerEnding::containsMatchIn)
        return requirements.filterIndexed { index, _ ->
            val otherUnits = units.filterIndexed { other, _ -> index != other }.flatten().toSet()
            val specific = units[index].filterNot { it in otherUnits }.ifEmpty { units[index] }
            specific.none { passage ->
                sentences.any { sentence ->
                    overlaps(sentence, passage) && (!condition.containsMatchIn(passage) || condition.containsMatchIn(sentence))
                }
            }
        }
    }

    private fun quantitiesIn(text: String): Set<String> = quantities.findAll(text.replace("*", "")).map { match ->
        match.value.lowercase().replace(Regex("""[\s,]"""), "").replace('～', '~').replace('–', '~').replace('-', '~')
    }.toSet()

    private fun overlaps(answer: String, reference: String): Boolean {
        val grams = EvidenceLanguage.compact(answer).windowed(2).toSet()
        val source = EvidenceLanguage.compact(reference)
        return grams.isNotEmpty() && grams.count { it in source } >= grams.size * .45
    }
}
