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
) {
    val modelAccepted get() = origin == "model"
}

internal data class SensorAnswerUpdate(val status: String, val preview: String = "")

internal data class SensorGenerationRequest(
    val question: String, val evidence: String, val detailed: Boolean,
    val onPartial: (String) -> Unit, val onMetrics: (GenerationMetrics) -> Unit,
)

/** Shared by manual trials, real sensor events and explicit current-situation questions.
 * Safety notifications belong to GasMonitorController; none of their latency is counted here. */
internal class SensorAnswerPipeline(
    private val search: (String) -> SearchResolution,
    private val generate: suspend (SensorGenerationRequest) -> String,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sourceRevision: (() -> Any)? = null,
    private val onResult: (SensorAnswerResult) -> Unit = {},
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
        val ready = SensorRagEvidence.select(assessment, loadEvidence().first, detailed = false).missing.isEmpty()
        if (!ready) cached = null
        return ready
    }

    suspend fun answer(
        assessment: GasRiskAssessment,
        asked: String = "현재 가스 측정값에서 경보가 필요한가요? 대피 여부와 지금 해야 할 행동을 알려 주세요.",
        modelReady: Boolean,
        submittedAtMillis: Long? = null,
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
        fun report(result: SensorAnswerResult) = result.also(onResult)
        fun reference(origin: String, notice: String, rejection: String? = null, generated: String? = null) = report(SensorAnswerResult(assessment,
            SensorExplanation.snapshotAnswer(assessment), sources = sources,
            timing = SensorAnswerTiming(searchMs, generationMs, null, clock() - started, cacheHit,
                preparationWaitMs = (searchStarted - started).coerceAtLeast(0)),
            metrics = metrics, origin = origin, notice = notice, rejectionReason = rejection,
            rejectedGeneration = generated?.takeIf { assessment.simulated },
            missingActions = if (rejection == "missing-urgent-action" && generated != null) SensorDecisionFormat.missingUrgentActions(generated) else emptyList()))
        onUpdate(SensorAnswerUpdate("가스 기준과 대응 절차 검색 중"))
        val evidence = try {
            val (resolutions, reused) = loadEvidence()
            cacheHit = reused
            searchMs = clock() - searchStarted
            SensorRagEvidence.select(assessment, resolutions, detailed).also { sources = it.sources }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            searchMs = clock() - searchStarted
            return reference("search-error", "RAG 검색을 완료하지 못했어요. 아래는 문서 기준 비교 안내이며 SLM 답변이 아닙니다.")
        }
        if (evidence.missing.isNotEmpty()) {
            cached = null
            return reference("missing-evidence", "RAG 근거 확인 필요: ${evidence.missing.joinToString()}. 아래는 문서 기준 비교 안내이며 SLM 답변이 아닙니다.")
        }
        if (!modelReady) return reference("no-model", "EXAONE 모델을 준비해 주세요. 아래는 문서 기준 비교 안내이며 SLM 답변이 아닙니다.")
        onUpdate(SensorAnswerUpdate("EXAONE 상황 판단 생성 중"))
        var firstActionMs: Long? = null
        val generationStarted = clock()
        return try {
            val raw = generate(SensorGenerationRequest(SensorDecisionFormat.question(assessment, asked), evidence.context, detailed, { partial ->
                if (firstActionMs == null) {
                    SensorDecisionFormat.parse(partial, assessment, complete = false, requireExplanation = detailed)?.let { decision ->
                        firstActionMs = clock() - started
                        onUpdate(SensorAnswerUpdate("첫 조치 문장 확인 · 이유 생성 중", decision.text))
                    }
                }
            }, { metrics = it }))
            generationMs = clock() - generationStarted
            currentCoroutineContext().ensureActive()
            onUpdate(SensorAnswerUpdate("측정값·문서 기준·행동 검증 중"))
            if (metrics?.outputLimitReached == true) return reference("output-limit",
                "생성이 문맥 토큰 한도에 도달했어요. 아래 문서 기준 안내를 표시하며 SLM 성공 측정에 포함하지 않습니다.")
            val rejected = SensorDecisionFormat.rejectionReason(raw, assessment, complete = true, requireExplanation = detailed)
            val decision = SensorDecisionFormat.parse(raw, assessment, complete = true, requireExplanation = detailed)
                ?: return reference("rejected", "생성 답변 검증 보류: ${rejectionLabel(rejected)}. 아래는 문서 기준 대체 안내이며 SLM 성공으로 집계하지 않습니다.", rejected, raw)
            val completed = clock() - started
            report(SensorAnswerResult(assessment, decision.text, decision, sources,
                SensorAnswerTiming(searchMs, generationMs, firstActionMs ?: completed, completed, cacheHit,
                    preparationWaitMs = (searchStarted - started).coerceAtLeast(0)), metrics,
                "model", "EXAONE RAG 상황 판단 · 생성 답변 검증 완료"))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            generationMs = clock() - generationStarted
            reference("generation-error", "EXAONE 생성을 완료하지 못했어요. 아래 문서 기준 안내와 실제 경보를 확인해 주세요.")
        }
    }

    private fun rejectionLabel(reason: String?) = when (reason) {
        "risk-mismatch" -> "문서 기준과 위험 판정 불일치"
        "alarm-mismatch" -> "경보 필요 여부 불일치"
        "unsupported-gas-quantity" -> "가스 수치·단위·비교 조건 불일치"
        "unsupported-conclusion" -> "작업 허가·안전 보장 등 근거 없는 표현"
        "oxygen-direction" -> "산소 부족·과다 설명 불일치"
        "missing-urgent-action" -> "작업 중단·대피 조치 누락"
        "missing-data-qualifier" -> "미측정 확인 안내 누락"
        "missing-hazard" -> "위험 가스 설명 누락"
        "missing-explanation", "incomplete-explanation" -> "이유 설명 미완결"
        "incomplete", "incomplete-action" -> "행동 문장 미완결"
        else -> "판정·행동 출력 형식 불일치"
    }
}
