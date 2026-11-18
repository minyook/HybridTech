/* 소스 안내
 * 화면 이벤트를 문맥·검색·생성·기록·다운로드·AP로 조정하고 Compose용 StateFlow를 제공한다.
 */
package com.minyook.sllm2.ui

import android.app.Application
import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.minyook.sllm2.data.ChatHistoryStore
import com.minyook.sllm2.data.KnowledgeRepository
import com.minyook.sllm2.data.KnowledgeSeeder
import com.minyook.sllm2.data.QuestionAnswerPipeline
import com.minyook.sllm2.data.KnowledgeChunk
import com.minyook.sllm2.data.SemanticEncoder
import com.minyook.sllm2.data.ConversationContext
import com.minyook.sllm2.data.ConversationTurn
import com.minyook.sllm2.gas.WifiApHub
import com.minyook.sllm2.gas.ApPhase
import com.minyook.sllm2.gas.GasMonitoringService
import com.minyook.sllm2.gas.GasReading
import com.minyook.sllm2.gas.GasReadingStore
import com.minyook.sllm2.model.ContextTokenPolicy
import com.minyook.sllm2.model.DeviceProfile
import com.minyook.sllm2.model.InferenceSettings
import com.minyook.sllm2.model.InferenceBackend
import com.minyook.sllm2.model.InferenceSettingsPreferences
import com.minyook.sllm2.model.LocalModelRuntime
import com.minyook.sllm2.model.ModelDownloadScheduler
import com.minyook.sllm2.model.ModelPhase
import com.minyook.sllm2.model.ModelPreferences
import com.minyook.sllm2.model.ModelStatus
import com.minyook.sllm2.model.GenerationMetrics
import com.minyook.sllm2.model.EngineReusePolicy
import com.minyook.sllm2.model.ModelDownloadAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

private fun KnowledgeChunk.toSourceUi() = SourceUi(id, documentId, documentTitle, pageNumber, heading, body)

/**
 * 화면 상태와 기록, 앱 생명주기를 관리한다. 질문의 검색·생성 정책은 [QuestionAnswerPipeline]이 맡는다.
 * 음성 입력도 같은 요청 경로를 사용하며, 음성 컨트롤러에는 저장된 최종 본문을 전달한다.
 */
class FieldGuardViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val modelPreferences = ModelPreferences(appContext)
    private val inferencePreferences = InferenceSettingsPreferences(appContext)
    private val repository = KnowledgeRepository()
    private val runtime = LocalModelRuntime(appContext, maximizeOutput = true)
    private var idlePreparation: Job? = null
    private var attemptedPreparation: Pair<InferenceBackend, Int>? = null
    private var attemptedSearchPreparation = false
    @Volatile private var appForeground = true
    private val semanticEncoder = SemanticEncoder(appContext)
    private val questionSearchIndex by lazy { appContext.assets.open("knowledge/semantic-index-v1.json").bufferedReader().use { it.readText() } }
    private val answerPipeline = QuestionAnswerPipeline(
        repository = repository,
        runtime = runtime,
        searchIndex = { questionSearchIndex },
        embed = ::embedQuestion,
        isModelReady = { modelPreferences.status().phase == ModelPhase.READY },
        beforeGeneration = { if (!canKeepSearchSession()) semanticEncoder.release() },
        onMetrics = ::recordInferenceMetrics,
    )
    private val history = ChatHistoryStore(appContext)
    private val uiPreferences = appContext.getSharedPreferences("field_guard_ui", Context.MODE_PRIVATE)

    private val _uiState = kotlinx.coroutines.flow.MutableStateFlow(
        FieldGuardUiState(
            destination = AppDestination.HOME,
            onboardingComplete = uiPreferences.getBoolean("onboarding_complete", false),
            checklistChecked = (0..4).filterTo(mutableSetOf()) { uiPreferences.getBoolean("check_$it", false) },
            checklistSaved = uiPreferences.getBoolean("checklist_saved", false),
            modelStatus = modelPreferences.status(),
            deviceProfile = DeviceProfile.read(appContext),
            settings = inferencePreferences.load(),
            histories = history.list(),
            gasReading = GasReadingStore.current(appContext),
        ),
    )
    val uiState: kotlinx.coroutines.flow.StateFlow<FieldGuardUiState> = _uiState

    private val workManager = WorkManager.getInstance(appContext)
    private val modelWork = workManager.getWorkInfosByTagLiveData(ModelDownloadScheduler.TAG)
    private var modelWorkInfos = emptyList<WorkInfo>()
    private val workObserver = Observer<List<WorkInfo>> { infos ->
        modelWorkInfos = infos.orEmpty()
        refreshModelStatus()
    }

    /** WorkManager 진행률과 디스크의 모델 상태를 합친다. READY는 파일 저장 상태이며 엔진 적재 완료가 아니다. */
    private fun refreshModelStatus() {
        val selectedWork = modelWorkInfos
        val running = selectedWork.firstOrNull { it.state == WorkInfo.State.RUNNING }
        val pending = selectedWork.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        val downloaded = running?.progress?.getLong("downloadedBytes", 0L) ?: 0L
        val total = running?.progress?.getLong("totalBytes", -1L) ?: -1L
        val saved = modelPreferences.status()
        val status = when {
            running != null || pending -> ModelStatus(ModelPhase.DOWNLOADING, downloaded)
            saved.phase == ModelPhase.DOWNLOADING ->
                saved.copy(phase = ModelPhase.FAILED, failureMessage = "이전 다운로드가 중단됐어요. 다시 다운로드해 주세요.")
            else -> saved
        }
        updateState { it.copy(modelStatus = status,
            modelProgress = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else null) }
        prepareIdleModel()
    }

    /** 채팅 진입 후 입력하는 동안 첫 모델 적재를 수행한다. 실패/부족 상태를 자동 재시도하지 않는다. */
    private fun prepareIdleModel() {
        val state = _uiState.value
        if (!appForeground || state.destination !in setOf(AppDestination.CHAT, AppDestination.VOICE) ||
            state.isAnswering || idlePreparation?.isActive == true) return
        val settings = inferencePreferences.load()
        val key = settings.backend to settings.contextTokens
        val prepareSearch = !attemptedSearchPreparation
        val prepareGenerator = state.modelStatus.phase == ModelPhase.READY && attemptedPreparation != key
        if (!prepareSearch && !prepareGenerator) return
        idlePreparation = viewModelScope.launch {
            delay(250) // 예시 질문을 바로 보냈다면 준비 작업보다 실제 검색을 먼저 처리한다.
            if (!appForeground || _uiState.value.isAnswering) return@launch
            if (prepareSearch) attemptedSearchPreparation = true
            if (prepareGenerator) attemptedPreparation = key
            try {
                withContext(Dispatchers.Default) {
                    if (prepareSearch) {
                        runtime.prepareForSemanticSearch()
                        semanticEncoder.prepare()
                    }
                    ensureActive()
                    if (prepareGenerator && !_uiState.value.isAnswering && canKeepSearchSession()) {
                        runtime.prepareForQuestion()
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                android.util.Log.w("FieldGuardGenerationLatency", "Idle preparation skipped: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun canKeepSearchSession(): Boolean {
        val memory = ActivityManager.MemoryInfo()
        val manager = appContext.getSystemService(ActivityManager::class.java) ?: return false
        manager.getMemoryInfo(memory)
        val profile = DeviceProfile.read(appContext)
        return EngineReusePolicy.prepareWhileIdle(
            profile.totalRamGb, memory.availMem, memory.lowMemory, profile.arm64,
        )
    }

    init {
        modelWork.observeForever(workObserver)
        seedKnowledge()
        viewModelScope.launch {
            WifiApHub.state.collect { ap ->
                val reading = ap.selected?.reading() ?: GasReading()
                updateState { it.copy(wifiAp = ap, gasReading = reading) }
            }
        }
    }

    fun navigate(destination: AppDestination) {
        if (destination == AppDestination.SUPERVISOR) return
        if (_uiState.value.destination == AppDestination.INFERENCE && destination != AppDestination.INFERENCE) {
            persistSettings()
        }
        updateState { it.copy(destination = destination, settingsSaved = false) }
        prepareIdleModel()
    }

    fun completeOnboarding() {
        uiPreferences.edit().putBoolean("onboarding_complete", true).apply()
        updateState { it.copy(onboardingComplete = true, destination = AppDestination.HOME) }
    }

    fun newChat() {
        updateState {
        it.copy(
            destination = AppDestination.CHAT,
            activeChatId = null,
            messages = listOf(ChatMessageUi(text = WELCOME, fromWorker = false)),
            input = "",
            inputError = null,
        )
        }
        prepareIdleModel()
    }

    fun loadChat(id: String) {
        val session = history.find(id) ?: return
        updateState {
            it.copy(
                destination = AppDestination.CHAT,
                activeChatId = session.id,
                messages = session.turns.map { turn ->
                    ChatMessageUi(text = turn.text, fromWorker = turn.role == ChatHistoryStore.Role.USER, sourceIds = turn.sourceIds, suggestions=turn.suggestions, resolvedQuestion=turn.resolvedQuestion, topicQuestion=turn.topicQuestion, answerStatus=turn.answerStatus, sourceLabels = turn.sourceIds.mapNotNull { id -> repository.chunk(id)?.let { id to (it.sourceKind+" · "+it.pageNumber+"쪽") } }.toMap())
                },
                input = "",
                inputError = null,
                histories = history.list(),
            )
        }
        prepareIdleModel()
    }

    fun changeInput(input: String) = updateState { it.copy(input = input, inputError = null) }

    fun askPreset(question: String) {
        changeInput(question)
        submitQuestion()
    }

    /** 인식된 발화를 공통 질문 경로로 보낸다. 완료 콜백은 음성 상태 머신의 TTS/다음 듣기로 이어진다. */
    fun submitVoiceQuestion(question: String, onAnswer: ((String) -> Unit)? = null, onFailure: ((String) -> Unit)? = null) {
        if (_uiState.value.isAnswering) { onFailure?.invoke("진행 중인 답변이 끝난 뒤 다시 시작해 주세요."); return }
        if (_uiState.value.destination != AppDestination.VOICE) navigate(AppDestination.CHAT)
        changeInput(normalizeVoiceQuestion(question))
        submitQuestion(voiceQuestion = true, speakAnswer = true, onAnswer = onAnswer, onFailure = onFailure)
    }

    fun showInputError(message: String) = updateState { it.copy(inputError = message) }

    fun openSource(id: Long) {
        repository.chunk(id)?.toSourceUi()?.let { source ->
            updateState {
                it.copy(
                    selectedSource = source,
                    sourceReturnDestination = when(it.destination){AppDestination.LIBRARY->AppDestination.LIBRARY;AppDestination.VOICE->AppDestination.VOICE;else->AppDestination.CHAT},
                    destination = AppDestination.SOURCE,
                )
            }
        }
    }

    fun openDocument(documentId: String) {
        repository.chunksForDocument(documentId).firstOrNull()?.toSourceUi()?.let { source ->
            updateState { it.copy(selectedSource = source, sourceReturnDestination = AppDestination.LIBRARY, destination = AppDestination.SOURCE) }
        }
    }

    fun adjacentSource(direction: Int) {
        val current = _uiState.value.selectedSource ?: return
        val chunks = repository.chunksForDocument(current.documentId)
        val index = chunks.indexOfFirst { it.id == current.id }
        chunks.getOrNull(index + direction)?.toSourceUi()?.let { source ->
            updateState { it.copy(selectedSource = source) }
        }
    }

    fun changeLibraryQuery(query: String) {
        updateState { it.copy(libraryQuery = query) }
        viewModelScope.launch(Dispatchers.IO) {
            val results = if (query.isBlank()) emptyList() else repository.retrieve(query, 8).map { it.chunk.toSourceUi() }
            withContext(Dispatchers.Main) {
                if (_uiState.value.libraryQuery == query) updateState { it.copy(libraryResults = results) }
            }
        }
    }

    fun toggleChecklist(index: Int) {
        if (index !in 0..4) return
        val checked = _uiState.value.checklistChecked.toMutableSet()
        if (!checked.add(index)) checked.remove(index)
        uiPreferences.edit().putBoolean("check_$index", index in checked).apply()
        uiPreferences.edit().putBoolean("checklist_saved", false).apply()
        updateState { it.copy(checklistChecked = checked, checklistSaved = false) }
    }

    fun saveChecklist() {
        uiPreferences.edit().putBoolean("checklist_saved", true).apply()
        updateState { it.copy(checklistSaved = true) }
    }

    fun clearChatHistory() {
        if (_uiState.value.isAnswering) return
        history.clear()
        updateState { it.copy(histories = emptyList(), activeChatId = null, messages = listOf(ChatMessageUi(text = WELCOME, fromWorker = false))) }
    }

    /** 텍스트와 음성 질문을 같은 기록 및 응답 상태로 연결한다. */
    fun submitQuestion(voiceQuestion: Boolean = false, speakAnswer: Boolean = false, onAnswer: ((String) -> Unit)? = null, onFailure: ((String) -> Unit)? = null) {
        if (_uiState.value.isAnswering) return
        val asked = _uiState.value.input.trim()
        if (asked.isBlank()) {
            updateState { it.copy(inputError = "확인할 내용을 입력해 주세요") }
            onFailure?.invoke("질문을 정확히 인식하지 못했어요. 다시 시작해 주세요.")
            return
        }
        // 표시 중인 미완성 답변은 문맥에 넣지 않는다. 사용자가 쓴 원문과 검색용으로 복원한 질문을 구분한다.
        val conversation = _uiState.value.messages.filterNot { it.pending }.map { ConversationTurn(it.fromWorker, it.text, it.resolvedQuestion, it.topicQuestion, it.answerStatus, it.sourceIds, it.suggestions) }
        val request = ConversationContext.resolve(asked, conversation)
        val resolved = request.query
        val chatId = _uiState.value.activeChatId ?: history.create(asked).id
        val pending = ChatMessageUi(
            text = "",
            fromWorker = false,
            pending = true,
            startedAtElapsedRealtime = SystemClock.elapsedRealtime(),
        )
        updateState {
            it.copy(
                activeChatId = chatId,
                messages = it.messages + ChatMessageUi(text = asked, fromWorker = true, resolvedQuestion=resolved, topicQuestion=request.topic) + pending,
                input = "",
                inputError = null,
                isAnswering = true,
                histories = history.list(),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                history.append(chatId, ChatHistoryStore.Role.USER, asked, resolvedQuestion = resolved, topicQuestion = request.topic)
                val result = answerPipeline.answer(request, voiceQuestion, pending.startedAtElapsedRealtime) { draft ->
                    updateState { state ->
                        state.updateMessage(pending.id) { message ->
                            message.copy(
                                text = draft.text,
                                progress = when (draft.stage) {
                                    QuestionAnswerPipeline.GenerationStage.DOCUMENT -> AnswerProgress.GENERATING_DOCUMENT
                                    QuestionAnswerPipeline.GenerationStage.GENERAL -> AnswerProgress.GENERATING_GENERAL
                                    null -> message.progress
                                },
                                animateAnswer = draft.animate,
                            )
                        }
                    }
                }
                val resolution = result.resolution
                val sourceIds = result.plan.sourceIds
                history.append(
                    chatId, ChatHistoryStore.Role.ASSISTANT, result.text, sourceIds,
                    suggestions = resolution.suggestions, topicQuestion = request.topic, answerStatus = resolution.status,
                )
                val savedHistories = history.list()
                withContext(Dispatchers.Main) {
                    val completedInMillis = SystemClock.elapsedRealtime() - pending.startedAtElapsedRealtime
                    updateState { state ->
                        state.updateMessage(pending.id) { message ->
                            message.copy(
                                text = result.text,
                                pending = false,
                                progress = null,
                                completedInMillis = completedInMillis,
                                sourceIds = sourceIds,
                                sourceLabels = result.plan.sourceLabels,
                                suggestions = resolution.suggestions,
                                topicQuestion = request.topic,
                                answerStatus = resolution.status,
                            )
                        }.copy(isAnswering = false, histories = savedHistories)
                    }
                    if (speakAnswer) onAnswer?.invoke(result.text)
                    prepareIdleModel()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    val error = "문서 답변 처리에 실패했어요. 다시 시작해 주세요."
                    updateState { state ->
                        state.updateMessage(pending.id) { message ->
                            message.copy(text = error, pending = false, progress = null, animateAnswer = false)
                        }.copy(isAnswering = false, inputError = error)
                    }
                    onFailure?.invoke(error)
                }
            } finally {
                if (!appForeground) {
                    semanticEncoder.release()
                    runtime.release()
                }
            }
        }
    }

    private fun FieldGuardUiState.updateMessage(
        id: String,
        transform: (ChatMessageUi) -> ChatMessageUi,
    ): FieldGuardUiState = copy(messages = messages.map { if (it.id == id) transform(it) else it })

    private fun embedQuestion(query: String): FloatArray {
        semanticEncoder.cachedVector(query)?.let { return it }
        // Release any idle engine preparation before loading the ONNX session.
        runBlocking { idlePreparation?.cancelAndJoin() }
        runtime.prepareForSemanticSearch()
        return semanticEncoder.encode(query)
    }


    fun updateContextTokens(tokens: Int) = updateSettings { current ->
        val limit = ContextTokenPolicy.deviceLimit(appContext)
        val context = tokens.coerceIn(ContextTokenPolicy.MIN_CONTEXT_TOKENS, limit)
        current.copy(
            contextTokens = context,
            responseTokens = current.responseTokens.coerceAtMost(ContextTokenPolicy.responseLimit(context)),
        )
    }

    fun updateResponseTokens(tokens: Int) = updateSettings { current ->
        current.copy(responseTokens = tokens.coerceIn(ContextTokenPolicy.MIN_RESPONSE_TOKENS, ContextTokenPolicy.responseLimit(current.contextTokens)))
    }

    fun updateAutomaticAnswerLength(enabled: Boolean) = updateSettings { it.copy(automaticAnswerLength = enabled) }

    fun saveSettings() {
        if (_uiState.value.isAnswering) return
        val settings = _uiState.value.settings
        val previous = inferencePreferences.load()
        inferencePreferences.save(settings)
        if (EngineReusePolicy.requiresReload(previous, settings) && idlePreparation?.isActive != true) runtime.release()
        updateState {
            it.copy(settingsSaved = true, lastInference = it.lastInference.takeIf { previous.backend == settings.backend })
        }
    }

    private fun recordInferenceMetrics(metrics: GenerationMetrics) {
        android.util.Log.i("FieldGuardGenerationLatency", metrics.toString())
        updateState { it.copy(lastInference = metrics) }
    }

    /** 접근 토큰을 저장하고 모델별 고유 WorkManager 작업을 예약한다. HTTP 전송은 Worker가 맡는다. */
    fun downloadModel(token: String = "") {
        if (token.isNotBlank()) {
            val saved = runCatching { ModelDownloadAccess(appContext).save(token) }
            if (saved.isFailure) {
                updateState { it.copy(modelStatus = ModelStatus(ModelPhase.FAILED, 0, "접근 토큰을 안전하게 저장하지 못했어요. 다시 시도해 주세요.")) }
                return
            }
        }
        ModelDownloadScheduler.enqueue(appContext)
        updateState { it.copy(modelStatus = ModelStatus(ModelPhase.DOWNLOADING, 0), modelProgress = null) }
    }

    fun startAp() {
        runCatching { GasMonitoringService.start(appContext) }.onFailure {
            WifiApHub.update { it.copy(phase = ApPhase.ERROR, status = "AP를 시작하지 못했어요. 앱을 열어 다시 시도해 주세요.") }
        }
    }
    fun wifiPermissionDenied() {
        WifiApHub.update { it.copy(phase = ApPhase.ERROR, status = "AP 연결에 주변 기기 권한(이전 Android는 위치 권한)이 필요해요.") }
    }
    fun selectMeter(id: String) = WifiApHub.select(id)
    fun stopAp() = GasMonitoringService.stop(appContext)

    fun onAppForeground() { appForeground = true; prepareIdleModel() }
    fun releaseQuestionSearchMemory():kotlinx.coroutines.Job {
        appForeground = false
        attemptedPreparation = null
        attemptedSearchPreparation = false
        val preparation = idlePreparation
        return viewModelScope.launch(Dispatchers.Default) {
            preparation?.cancelAndJoin()
            if (appForeground) return@launch
            semanticEncoder.release()
            if (!_uiState.value.isAnswering) runtime.release()
        }
    }

    fun persistSettings() {
        val current = _uiState.value.settings
        val previous = inferencePreferences.load()
        if (current != previous) {
            inferencePreferences.save(current)
            if (!_uiState.value.isAnswering && idlePreparation?.isActive != true && EngineReusePolicy.requiresReload(previous, current)) runtime.release()
        }
    }

    /** 번들 문서 버전을 ObjectBox에 반영하고 검색 인덱스·보관함 상태를 준비한다. UI 스레드를 점유하지 않는다. */
    private fun seedKnowledge() = viewModelScope.launch(Dispatchers.IO) {
        val result = runCatching { KnowledgeSeeder(appContext).seedIfNeeded() }
        val documents = runCatching { repository.documents().map { DocumentUi(it.id, it.title, it.chunkCount) } }
            .getOrDefault(emptyList())
        if(result.isSuccess)runCatching{repository.prepareQuestionIndex(questionSearchIndex)}
        withContext(Dispatchers.Main) {
            updateState {
                it.copy(
                    documents = documents,
                    knowledgeStatus = result.fold(
                        onSuccess = { count -> "제공 문서 2개 · ${count}개 근거 조각을 기기에 저장했습니다" },
                        onFailure = { "지식베이스 준비에 실패했습니다. 앱을 다시 시작해 주세요." },
                    ),
                )
            }
        }
    }

    private fun updateSettings(transform: (InferenceSettings) -> InferenceSettings) = updateState {
        if (it.isAnswering) it else it.copy(settings = transform(it.settings), settingsSaved = false)
    }

    private fun updateState(transform: (FieldGuardUiState) -> FieldGuardUiState) {
        _uiState.update(transform)
    }

    override fun onCleared() {
        persistSettings()
        modelWork.removeObserver(workObserver)
        semanticEncoder.release()
        runtime.release()
        super.onCleared()
    }

    private fun normalizeVoiceQuestion(spoken: String): String = spoken
        .replace(WAKE_WORD, "")
        .replace(Regex("^(?:저기|음+|어+)[, ]*"), "")
        .replace(Regex("\\s+"), " ")
        .trim(' ', ',', '.', '?', '!')

    private companion object {
        const val WELCOME = "안녕하세요. 밀폐공간 안전작업 가이드와 점검표를 근거로 답변합니다.\n\n무엇을 확인해 드릴까요?"
        val WAKE_WORD = Regex("(?i)(오\\s*투\\s*야|o\\s*2\\s*야)")
    }
}
