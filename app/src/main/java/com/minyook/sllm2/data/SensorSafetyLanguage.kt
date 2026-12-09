package com.minyook.sllm2.data

/** Distinguish a safety guarantee from instructions such as 'evacuate safely' and an
 * explicit denial of work/re-entry permission. Unknown approval wording stays rejected. */
internal object SensorSafetyLanguage {
    private val denials = listOf(
        Regex("재진입(?:을|은|도)?\\s*(?:하지|허용하지|승인하지)\\s*(?:마세요|말아야|않(?:습니다|아요|으며|는|음))"),
        Regex("(?:작업\\s*(?:가능|허가)|재진입\\s*(?:가능|승인|허가))(?:을|를|은|는)?\\s*(?:보장|의미|뜻)(?:하)?지\\s*않(?:습니다|아요|는|음)"),
        Regex("(?:작업\\s*(?:허가|가능)|재진입\\s*승인)(?:을|를)?\\s*(?:하는\\s*)?(?:것|답변)(?:이|은)?\\s*아닙니다"),
        Regex("작업\\s*가능\\s*여부(?:는|를)?\\s*(?:아직\\s*)?(?:판단|확인)(?:할\\s*수)?\\s*없(?:습니다|어요|음)"),
        Regex("작업(?:을|은)?\\s*계속하지\\s*(?:마세요|말아야|않(?:습니다|아요))"),
    )
    fun unsupported(text: String): Boolean {
        val qualified = denials.fold(text) { result, denial -> result.replace(denial, "허가 부정") }
        return Regex("분\\s*후|초\\s*후|예측|안전합니다|안전해요|문제없|작업.{0,8}가능|재진입|재개해|" +
            "작업(?:을|은)?\\s*(?:계속|진행|해도)|안전한\\s*상태|안전하(?!게)|" +
            "(?:대피|중단|중지).{0,8}(?:불필요|하지\\s*(?:않|마|말)|안\\s*해|필요.{0,3}없)")
            .containsMatchIn(qualified)
    }
}
