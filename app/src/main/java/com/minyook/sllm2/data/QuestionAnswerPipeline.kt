package com.minyook.sllm2.data

import android.os.SystemClock
import android.util.Log
import com.minyook.sllm2.model.GenerationMetrics
import com.minyook.sllm2.model.LocalModelRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Runs one search and generation request. The caller owns UI state, history and engine lifetime. */
internal class QuestionAnswerPipeline(
    private val repository: KnowledgeRepository,
    private val runtime: LocalModelRuntime,
    private val searchIndex: () -> String,
    private val embed: (String) -> FloatArray,
    private val isModelReady: () -> Boolean,
    private val beforeGeneration: () -> Unit,
    private val onMetrics: (GenerationMetrics) -> Unit,
) {
    enum class GenerationStage { DOCUMENT, GENERAL }

    data class Draft(val text: String, val stage: GenerationStage?, val animate: Boolean)

    data class Result(
        val text: String,
        val plan: DocumentAnswerPlan,
        val resolution: SearchResolution,
    )

    private data class DocumentOutput(val body: String?, val limitReached: Boolean)

    suspend fun answer(
        request: ConversationRequest,
        voiceQuestion: Boolean,
        submittedAt: Long,
        onDraft: (Draft) -> Unit,
    ): Result {
        val searchStarted = SystemClock.elapsedRealtime()
        val firstBodyRecorded = AtomicBoolean(false)
        fun recordFirstBody(origin: String) {
            if (firstBodyRecorded.compareAndSet(false, true)) {
                Log.i(TAG, "firstBodyStateMs=${SystemClock.elapsedRealtime() - submittedAt} origin=$origin")
            }
        }

        val resolution = search(request, searchStarted)
        val basePlan = DocumentAnswerPlan.create(request.answerQuestion, resolution, repository.documentCount() > 0)
        val hasSources = resolution.sources.isNotEmpty()
        val plan = basePlan.copy(body = when {
            !hasSources -> resolution.message
            resolution.message.isBlank() -> basePlan.body
            else -> combine(basePlan.body, resolution.message)
        })
        val documentDirect = basePlan.canAnswerWithoutGeneration(resolution, request)
        val document = if (!documentDirect && resolution.status == "answered" &&
            plan.evidence.isNotEmpty() && isModelReady()
        ) {
            onDraft(Draft("", GenerationStage.DOCUMENT, animate = true))
            generateDocument(request, basePlan, voiceQuestion) { body ->
                onDraft(Draft(body, GenerationStage.DOCUMENT, animate = true))
                recordFirstBody("document-preview")
            }
        } else null
        val generatedDocument = document?.body
        val documentBody = when {
            generatedDocument != null -> combine(generatedDocument, resolution.message)
            document?.limitReached == true -> combine(plan.body, "> 생성이 문맥 토큰 한도에 도달해 문서 근거를 표시했어요.")
            else -> plan.body
        }
        val documentOrigin = when {
            documentDirect -> "document-direct"
            generatedDocument != null -> "document-generated"
            else -> "document-fallback"
        }
        // Only a completed search can allow this route.
        val generalQuestion = resolution.generalQuestion.takeIf { resolution.searchComplete }?.let {
            if (!hasSources && request.answerQuestion != request.query) request.answerQuestion else it
        }
        val willGenerateGeneral = generalQuestion != null && isModelReady()
        val stage = GenerationStage.GENERAL.takeIf { willGenerateGeneral }
        onDraft(Draft(
            text = if (willGenerateGeneral && !hasSources) "" else documentBody,
            stage = stage,
            animate = generatedDocument != null,
        ))
        if (hasSources) recordFirstBody(documentOrigin)
        val documentPrefix = documentBody.takeIf { hasSources }.orEmpty()
        val general = when {
            generalQuestion == null -> ""
            !willGenerateGeneral -> GeneralKnowledgeAnswer.NOTICE +
                "\n\n일반 지식 답변에 사용할 로컬 AI 모델이 필요해요. 설정에서 모델을 다운로드해 주세요."
            else -> generateGeneral(generalQuestion, request, plan, voiceQuestion) { body ->
                onDraft(Draft(combine(documentPrefix, body), GenerationStage.GENERAL, animate = true))
                recordFirstBody("general")
            }
        }
        val response = AnswerMarkdown.withoutResponseLabels(
            if (general.isBlank()) documentBody else combine(documentPrefix, general),
        )
        val origin = if (general.isNotBlank()) "general-or-mixed" else documentOrigin
        Log.i(TAG, "answerMs=${SystemClock.elapsedRealtime() - searchStarted} origin=$origin")
        return Result(response, plan, resolution)
    }

    private fun search(request: ConversationRequest, startedAt: Long): SearchResolution {
        var embeddingMs = 0L
        val result = repository.searchQuestion(request, searchIndex()) { query ->
            val embeddingStarted = SystemClock.elapsedRealtime()
            try {
                embed(query)
            } finally {
                embeddingMs += SystemClock.elapsedRealtime() - embeddingStarted
            }
        }
        val searchMs = SystemClock.elapsedRealtime() - startedAt
        Log.i(TAG, "searchMs=$searchMs embeddingWorkMs=$embeddingMs retrievalMs=${searchMs - embeddingMs} " +
            "method=${result.method} status=${result.status} complete=${result.searchComplete}")
        return result
    }

    private suspend fun generateDocument(
        request: ConversationRequest,
        plan: DocumentAnswerPlan,
        voiceQuestion: Boolean,
        publish: (String) -> Unit,
    ): DocumentOutput {
        var limitReached = false
        val answer = try {
            beforeGeneration()
            val preview = DocumentGeneration.StreamingPreview(plan)
            var previews = 0
            val raw = stream(preview::next, publish) { onPartial ->
                runtime.generate(
                    request.answerQuestion, plan.generationContext(), voiceQuestion,
                    recentConversation = request.turns,
                    latestUserQuestion = request.asked,
                    onMetrics = onMetrics,
                    onOutputLimit = { limitReached = it },
                    onPartialAnswer = { partial -> previews++; onPartial(partial) },
                )
            }
            val validationStarted = SystemClock.elapsedRealtime()
            DocumentGeneration.accept(raw, plan, limitReached).also { accepted ->
                Log.i(TAG, "validationMs=${SystemClock.elapsedRealtime() - validationStarted} " +
                    "documentAccepted=${accepted != null} partialSnapshots=$previews rawCharacters=${raw.length}")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Document generation failed", error)
            null
        }
        return DocumentOutput(answer, limitReached)
    }

    private suspend fun generateGeneral(
        question: String,
        request: ConversationRequest,
        plan: DocumentAnswerPlan,
        voiceQuestion: Boolean,
        publish: (String) -> Unit,
    ): String {
        var lastBody: String? = null
        var limitReached = false
        return try {
            beforeGeneration()
            val preview = GeneralKnowledgeAnswer.StreamingPreview(question)
            val raw = stream(preview::next, { body ->
                lastBody = body
                publish(body)
            }) { onPartial ->
                runtime.generate(
                    question, plan.context(), voiceQuestion,
                    generalKnowledge = true,
                    recentConversation = request.turns,
                    latestUserQuestion = request.asked,
                    onMetrics = onMetrics,
                    onOutputLimit = { limitReached = it },
                    onPartialAnswer = onPartial,
                )
            }
            GeneralKnowledgeAnswer.finish(raw, question, limitReached)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            combine(lastBody ?: GeneralKnowledgeAnswer.NOTICE,
                "> 답변 생성이 중단됐어요. 위 내용은 완료된 답변의 일부예요. 모델 상태를 확인한 뒤 다시 질문해 주세요.")
        }
    }

    private suspend fun stream(
        validate: (String) -> String?,
        publish: (String) -> Unit,
        generate: suspend ((String) -> Unit) -> String,
    ): String = coroutineScope {
        // A snapshot holds the complete prefix, so the consumer can skip superseded snapshots.
        val previews = Channel<String>(Channel.CONFLATED)
        launch(Dispatchers.Default) {
            for (partial in previews) validate(partial)?.let(publish)
        }
        try {
            generate { previews.trySend(it) }
        } finally {
            previews.close()
        }
    }

    private fun combine(first: String, second: String): String =
        listOf(first, second).filter(String::isNotBlank).joinToString("\n\n")

    private companion object {
        const val TAG = "FieldGuardAnswerLatency"
    }
}
