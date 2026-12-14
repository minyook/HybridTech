package com.minyook.sllm2.data

import com.minyook.sllm2.gas.GasChannel
import com.minyook.sllm2.gas.GasRiskAssessment
import java.text.Normalizer
import java.util.Locale

/** Attribute every quantity to its gas before comparing it with the immutable snapshot.
 * A value belonging to CO cannot be reused as H2S's measurement just because both use ppm. */
internal object SensorNumberGuard {
    private val listPrefix = Regex("(?m)^\\s*\\d+[.)]\\s+")
    private val quantity = Regex("([+-]?\\d+(?:\\.\\d+)?)\\s*(%\\s*LEL|ppm|피피엠|퍼센트|%)", RegexOption.IGNORE_CASE)
    private val comparison = Regex("^\\s*(?:를|을|이|가)?\\s*(이상|미만|이하|초과|이내)")
    private val formula = Regex("(?i)CO2|O2|H2S")
    private data class Subject(val channel: GasChannel, val range: IntRange)

    fun accepts(raw: String, assessment: GasRiskAssessment): Boolean {
        val text = Normalizer.normalize(raw, Normalizer.Form.NFKC).replace(listPrefix, "")
        val subjects = assessment.channels.flatMap { row ->
            val channel = row.criterion.channel
            val pattern = if (channel == GasChannel.LEL) Regex("가연성(?:\\s*가스)?|폭발\\s*하한|(?<![a-z])(?:LEL|LFL)(?![a-z])", RegexOption.IGNORE_CASE)
                else GasQuestionFocus.subjects.single { it.name == channel.label }.forms
            pattern.findAll(text).map { Subject(channel, it.range) }.toList()
        }.sortedByDescending { it.range.last - it.range.first }.fold(mutableListOf<Subject>()) { kept, subject ->
            if (kept.none { it.range.first <= subject.range.last && subject.range.first <= it.range.last }) kept.add(subject)
            kept
        }.sortedBy { it.range.first }
        val quantities = quantity.findAll(text).toList()
        for (match in quantities) {
            // Prefix quantities are accepted only if the same clause names their gas afterwards.
            val subject = subjects.lastOrNull { it.range.first <= match.range.first }
                ?: subjects.firstOrNull { it.range.first - match.range.last in 1..30 }
                ?: return false
            val row = assessment.channels.single { it.criterion.channel == subject.channel }
            val value = match.groupValues[1].toDoubleOrNull() ?: return false
            val unit = match.groupValues[2].replace(Regex("\\s+"), "").replace("피피엠", "ppm")
                .replace("퍼센트", "%").uppercase(Locale.ROOT)
            val namedRelativeLimit = subject.channel == GasChannel.LEL && unit == "%" &&
                Regex("LEL|LFL|폭발\\s*하한", RegexOption.IGNORE_CASE).containsMatchIn(text.substring(subject.range))
            if (unit != subject.channel.unit.uppercase(Locale.ROOT) && !namedRelativeLimit) return false
            val rule = row.criterion
            val atLower = rule.lowerInclusive == value
            val atUpper = rule.upperExclusive == value
            val atDemo = assessment.simulated && value in row.demoBounds
            if (row.value != value && !atLower && !atUpper && !atDemo) return false
            val operator = comparison.find(text.substring(match.range.last + 1))?.groupValues?.get(1)
            val context = text.substring((subject.range.last + 1).coerceAtMost(match.range.first), match.range.first)
            if (atDemo && !atLower && !atUpper && row.value != value) {
                val prefix = text.substring((match.range.first - 60).coerceAtLeast(0), match.range.first).substringAfterLast('\n').substringAfterLast('.')
                if (!Regex("시연\\s*(?:경보|설정|정책|구간)|앱\\s*(?:경보|설정)").containsMatchIn(prefix) ||
                    Regex("문서|법정").containsMatchIn(prefix)) return false
            }
            if (row.value != value && operator == null && !Regex("기준|상한|하한|범위|허용").containsMatchIn(context)) return false
            // Only the actual inclusive/exclusive bounds and their outside conditions are supported.
            if (operator != null && ((!atLower && !atUpper && !atDemo) || operator !in setOf("이상", "미만"))) return false
        }
        // Page numbers, durations, unlabelled values and additional quantities stay unsupported.
        val stage = assessment.level.stage
        val withoutStage = if (assessment.simulated && stage != null) text.replace(Regex("(?:시연\\s*)?$stage\\s*단계"), "단계") else text
        return !Regex("[0-9]").containsMatchIn(withoutStage.replace(quantity, "").replace(formula, ""))
    }
}
