package com.minyook.sllm2.data

/** Recognize both affirmative actions, including common Korean paraphrases.
 * Mentioning either action in a denial or offering alternatives is not an instruction to do both. */
internal object SensorUrgentActions {
    private val stop = Regex("중단|중지|멈(?:추|춰|춘|춥)")
    private val leave = Regex("대피|퇴피|피신|탈출|" +
        "(?:밖|외부)(?:으로|로)\\s*(?:즉시\\s*)?(?:나오|나가|나와|이동|빠져나)|" +
        "(?:밀폐\\s*공간|위험\\s*구역)(?:을|에서)?\\s*(?:즉시\\s*)?(?:벗어나|나오|나가|나와)")
    private val denial = Regex("^\\s*(?:(?:을|를|이|가|은|는)\\s*)?(?:" +
        "(?:하)?지\\s*(?:않|마|말)|불필요|(?:할|실)?\\s*필요.{0,4}없|" +
        "필요하지\\s*않|없이|안\\s*(?:해|하)|금지|(?:하)?면\\s*안)")
    private val or = "(?:또는|혹은|하거나)"
    private val alternatives = Regex("(?:${stop.pattern}).{0,12}$or.{0,12}(?:${leave.pattern})|" +
        "(?:${leave.pattern}).{0,12}$or.{0,12}(?:${stop.pattern})")

    fun missing(text: String): List<String> {
        val action = text.replace(Regex("\\s+"), " ")
        fun affirmative(pattern: Regex): Boolean {
            val matches = pattern.findAll(action).toList()
            return matches.isNotEmpty() && matches.all { match ->
                val after = match.range.last + 1
                val tail = action.substring(after).take(24)
                !denial.containsMatchIn(tail)
            }
        }
        val either = alternatives.containsMatchIn(action)
        return buildList {
            if (either || !affirmative(stop)) add("작업 중단")
            if (either || !affirmative(leave)) add("대피")
        }
    }
}
