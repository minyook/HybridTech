package com.minyook.sllm2.data

import com.minyook.sllm2.gas.GasRiskAssessment
import com.minyook.sllm2.model.GenerationMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class SensorAnswerTiming(
    val searchMs: Long = 0, val generationMs: Long? = null,
    val firstActionMs: Long? = null, val totalMs: Long = 0,
    val searchCacheHit: Boolean = false,
    val preparationWaitMs: Long = 0,
)

data class SensorAnswerResult(
    val assessment: GasRiskAssessment,
    val text: String,
    val decision: SensorDecision? = null,
    val sources: List<RetrievedChunk> = emptyList(),
    val timing: SensorAnswerTiming = SensorAnswerTiming(),
    val metrics: GenerationMetrics? = null,
    val origin: String,
    val notice: String,
    val rejectionReason: String? = null,
    // In-memory diagnostic for synthetic trials only. Never used as answer text/TTS or persisted/logged.
    val rejectedGeneration: String? = null,
    val missingActions: List<String> = emptyList(),
    val evacuationAdvice: SensorEvacuationAdvice? = null,
    val mode: SensorAnswerMode = SensorAnswerMode.INDEPENDENT,
) {
    val modelAccepted get() = origin == "model"
}

internal data class SensorAnswerUpdate(val status: String, val preview: String = "")

internal data class SensorGenerationRequest(
    val question: String, val evidence: String, val detailed: Boolean,
    val onPartial: (String) -> Unit, val onMetrics: (GenerationMetrics) -> Unit,
    val mode: SensorAnswerMode = SensorAnswerMode.INDEPENDENT,
)

/** Shared by manual trials, real sensor events and explicit current-situation questions.
 * Safety notifications belong to GasMonitorController; none of their latency is counted here. */
internal class SensorAnswerPipeline(
    private val search: (String) -> SearchResolution,
    private val generate: suspend (SensorGenerationRequest) -> String,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sourceRevision: (() -> Any)? = null,
    private val onResult: (SensorAnswerResult) -> Unit = {},
    private val evacuationGuide: () -> SensorEvacuationGuide? = { null },
    private val defaultMode: SensorAnswerMode = SensorAnswerMode.INDEPENDENT,
) {
    private data class Cached(val revision: Any, val results: List<SearchResolution>)
    @Volatile private var cached: Cached? = null
    private suspend fun loadEvidence(): Pair<List<SearchResolution>, Boolean> {
        val revision = sourceRevision?.invoke()
        cached?.takeIf { revision != null && it.revision == revision }?.let { return it.results to true }
        val results = SensorRagEvidence.queries.map { query ->
            currentCoroutineContext().ensureActive()
            search(query).also {
                currentCoroutineContext().ensureActive()
                check(it.status != "search-error") { "search-error" }
            }
        }
        if (revision != null && sourceRevision.invoke() == revision && results.all { it.status == "answered" })
            cached = Cached(revision, results)
        return results to false
    }
    suspend fun prepare(assessment: GasRiskAssessment): Boolean {
        runCatching { evacuationGuide() }
        val ready = SensorRagEvidence.select(assessment, loadEvidence().first, detailed = false).missing.isEmpty()
        if (!ready) cached = null
        return ready
    }

    suspend fun answer(
        assessment: GasRiskAssessment,
        asked: String = "현재 가스 측정값에서 경보가 필요한가요? 대피 여부와 지금 해야 할 행동을 알려 주세요.",
        modelReady: Boolean,
        submittedAtMillis: Long? = null,
        mode: SensorAnswerMode = defaultMode,
        onUpdate: (SensorAnswerUpdate) -> Unit = {},
    ): SensorAnswerResult {
        val started = submittedAtMillis ?: clock()
        val searchStarted = clock()
        var searchMs = 0L
        var generationMs: Long? = null
        var metrics: GenerationMetrics? = null
        var sources = emptyList<RetrievedChunk>()
        var cacheHit = false
        val detailed = SensorDecisionFormat.needsExplanation(asked)
        val evacuationAdvice = runCatching { evacuationGuide()?.forAssessment(assessment) }.getOrNull()
        fun report(result: SensorAnswerResult) = result.also(onResult)
        fun reference(origin: String, notice: String, rejection: String? = null, generated: String? = null) = report(SensorAnswerResult(assessment,
            SensorExplanation.snapshotAnswer(assessment), sources = sources,
            timing = SensorAnswerTiming(searchMs, generationMs, null, clock() - started, cacheHit,
                preparationWaitMs = (searchStarted - started).coerceAtLeast(0)),
            metrics = metrics, origin = origin, notice = notice, rejectionReason = rejection,
            rejectedGeneration = generated?.takeIf { assessment.simulated },
            missingActions = if (rejection == "missing-urgent-action" && generated != null) SensorDecisionFormat.missingUrgentActions(generated) else emptyList(),
            evacuationAdvice = evacuationAdvice, mode = mode))
        onUpdate(SensorAnswerUpdate("가스 기준과 대응 절차 검색 중"))
        val evidence = try {
            val (resolutions, reused) = loadEvidence()
            cacheHit = reused
            searchMs = clock() - searchStarted
            SensorRagEvidence.select(assessment, resolutions, detailed,
                includeDemoPolicy = mode == SensorAnswerMode.INDEPENDENT).also { sources = it.sources }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            searchMs = clock() - searchStarted
            return reference("search-error", "문서 검색을 마치지 못해 기본 대응을 안내합니다.")
        }
        if (evidence.missing.isNotEmpty()) {
            cached = null
            return reference("missing-evidence", "확인된 문서 기준으로 안내합니다.")
        }
        if (!modelReady) return reference("no-model", "모델 준비 전 · 문서 기준으로 안내합니다.")
        onUpdate(SensorAnswerUpdate(if (mode == SensorAnswerMode.GROUNDED) "확정된 측정 사실의 문서 설명 생성 중" else "EXAONE 상황 판단 생성 중"))
        var firstActionMs: Long? = null
        val generationStarted = clock()
        return try {
            val question = if (mode == SensorAnswerMode.GROUNDED) SensorGroundedContext.question(assessment, asked)
                else SensorDecisionFormat.question(assessment, asked)
            val raw = generate(SensorGenerationRequest(question, evidence.context, detailed, { partial ->
                if (firstActionMs == null) {
                    SensorDecisionFormat.parse(partial, assessment, complete = false, requireExplanation = detailed)?.let { decision ->
                        firstActionMs = clock() - started
                        onUpdate(SensorAnswerUpdate("첫 조치 문장 확인 · 이유 생성 중", decision.text))
                    }
                }
            }, { metrics = it }, mode))
            generationMs = clock() - generationStarted
            currentCoroutineContext().ensureActive()
            onUpdate(SensorAnswerUpdate("대응 안내 정리 중"))
            if (metrics?.outputLimitReached == true) return reference("output-limit",
                "답변을 마치지 못해 문서 기준으로 안내합니다.")
            val rejected = SensorDecisionFormat.rejectionReason(raw, assessment, complete = true, requireExplanation = detailed)
            val decision = SensorDecisionFormat.parse(raw, assessment, complete = true, requireExplanation = detailed)
                ?: return reference("rejected", "문서 기준으로 안내합니다.", rejected, raw)
            val completed = clock() - started
            report(SensorAnswerResult(assessment, decision.text, decision, sources,
                SensorAnswerTiming(searchMs, generationMs, firstActionMs ?: completed, completed, cacheHit,
                    preparationWaitMs = (searchStarted - started).coerceAtLeast(0)), metrics,
                "model", "문서 기반 답변", evacuationAdvice = evacuationAdvice, mode = mode))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            generationMs = clock() - generationStarted
            reference("generation-error", "답변을 생성하지 못해 문서 기준으로 안내합니다.")
        }
    }

}
