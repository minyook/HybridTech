/* 소스 안내
 * 화면 이벤트를 문맥·검색·생성·기록·다운로드·AP로 조정하고 Compose용 StateFlow를 제공한다.
 */
package com.minyook.sllm2.ui

import android.app.Application
import android.app.ActivityManager
import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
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
import com.minyook.sllm2.gas.GasMonitoringHub
import com.minyook.sllm2.gas.GasRiskEvent
import com.minyook.sllm2.data.SensorExplanation
import com.minyook.sllm2.data.SensorAnswerPipeline
import com.minyook.sllm2.data.SensorTrialInput
import com.minyook.sllm2.gas.GasChannel
import com.minyook.sllm2.gas.GasRiskPolicy
import com.minyook.sllm2.gas.GasAlarmHub
import com.minyook.sllm2.gas.GasAlarmDemoHub
import com.minyook.sllm2.gas.GasAlarmDemoService
import com.minyook.sllm2.gas.applyGasDemoInput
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
import com.minyook.sllm2.model.ModelStandbyPolicy
import com.minyook.sllm2.model.ModelDownloadAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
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
    private var sensorExplanationJob: Job? = null
    private var sensorTrialJob: Job? = null
    private var attemptedPreparation: Pair<InferenceBackend, Int>? = null
    private var attemptedSearchPreparation = false
    private var attemptedSensorPreparation = false
    @Volatile private var appForeground = true
    private var backgroundSince: Long? = null
    private var resourceRelease: Job? = null
    private var memoryPressureUntil = 0L
    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit
        override fun onLowMemory() { handleMemoryPressure() }
        override fun onTrimMemory(level: Int) {
            // UI_HIDDEN is a visibility change, not evidence of memory pressure.
            if (level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW until ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) handleMemoryPressure()
        }
    }
    private val semanticEncoder = SemanticEncoder(appContext)
    private val questionSearchIndex by lazy { appContext.assets.open("knowledge/semantic-index-v1.json").bufferedReader().use { it.readText() } }
    private val sensorPolicy by lazy {
        GasRiskPolicy.fromDocuments(appContext.assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() },
            appContext.assets.open("knowledge/gas-monitoring-policy-v1.json").bufferedReader().use { it.readText() })
    }
    private val sensorEvacuationGuide by lazy {
        com.minyook.sllm2.data.SensorEvacuationGuide.fromDocuments(
            appContext.assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() })
    }
    private val sensorAnswerPipeline = SensorAnswerPipeline(
        search = { query -> repository.searchQuestion(query, questionSearchIndex, ::embedQuestion) },
        generate = { request ->
            if (!canKeepSearchSession()) semanticEncoder.release()
            runtime.generate(request.question, request.evidence, onPartialAnswer = request.onPartial,
                onMetrics = { metrics -> recordInferenceMetrics(metrics); request.onMetrics(metrics) },
                sensorDecision = true, sensorDecisionDetail = request.detailed, sensorAnswerMode = request.mode)
        },
        clock = SystemClock::elapsedRealtime,
        sourceRevision = { repository.searchRevision(questionSearchIndex) },
        evacuationGuide = { sensorEvacuationGuide },
        defaultMode = com.minyook.sllm2.data.SensorAnswerMode.GROUNDED,
        onResult = { result ->
            android.util.Log.i("FieldGuardSensor", "mode=${result.mode} origin=${result.origin} rejection=${result.rejectionReason ?: "none"} " +
                "searchMs=${result.timing.searchMs} cached=${result.timing.searchCacheHit} firstActionMs=${result.timing.firstActionMs} " +
                "totalMs=${result.timing.totalMs} backend=${result.metrics?.backend} initializationMs=${result.metrics?.initializationMs} " +
                "prefillTokens=${result.metrics?.prefillTokens} outputTokens=${result.metrics?.decodeTokens}")
        },
    )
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

    /** Prepare the same sensor evidence and model before a question. Setup remains visible;
     * a click during setup waits for this job and includes that wait in request latency. */
    private fun prepareIdleModel() {
        val state = _uiState.value
        if (!appForeground || state.documents.isEmpty() || resourceRelease?.isActive == true ||
            SystemClock.elapsedRealtime() < memoryPressureUntil || idleReleaseReason() != null ||
            state.isAnswering || state.sensorTrial.pending || state.sensorExplanation.pending || idlePreparation?.isActive == true) return
        val settings = inferencePreferences.load()
        val key = settings.backend to settings.contextTokens
        val prepareSearch = !attemptedSearchPreparation
        val prepareGenerator = state.modelStatus.phase == ModelPhase.READY && attemptedPreparation != key && canKeepSearchSession(preparing = true)
        val prepareSensor = !attemptedSensorPreparation
        if (!prepareSearch && !prepareGenerator && !prepareSensor) return
        idlePreparation = viewModelScope.launch {
            val started = SystemClock.elapsedRealtime()
            updateState { it.copy(sensorPreparation = SensorPreparationUi(true, "문서·모델을 미리 준비하고 있어요", started)) }
            if (prepareGenerator) attemptedPreparation = key
            try {
                var sourcesReady = attemptedSensorPreparation
                var modelReady = false
                withContext(Dispatchers.Default) {
                    if (prepareSearch) {
                        runtime.prepareForSemanticSearch()
                        semanticEncoder.prepare()
                        attemptedSearchPreparation = true
                    }
                    ensureActive()
                    if (prepareSensor) {
                        sourcesReady = sensorAnswerPipeline.prepare(SensorTrialInput().assess(sensorPolicy, System.currentTimeMillis()))
                        attemptedSensorPreparation = sourcesReady
                    }
                    if (prepareGenerator && !_uiState.value.isAnswering) {
                        runtime.prepareForQuestion()
                    }
                    modelReady = runtime.isPreparedForQuestion()
                }
                if (prepareGenerator && !modelReady) attemptedPreparation = null
                updateState { it.copy(sensorPreparation = it.sensorPreparation.copy(pending = false, ready = modelReady,
                    backend = runtime.preparedBackend(), fallbackReason = runtime.preparedFallbackReason(),
                    elapsedMillis = SystemClock.elapsedRealtime() - started,
                    status = when {
                        !sourcesReady -> "문서 근거 사전 준비를 완료하지 못했어요. 실행할 때 다시 확인해요."
                        modelReady -> "문서·모델 준비 완료 · 첫 실행 예열 완료"
                        else -> "문서 준비 완료 · 모델은 실행할 때 준비해요"
                    })) }
            } catch (cancelled: CancellationException) {
                if (prepareGenerator) attemptedPreparation = null
                updateState { it.copy(sensorPreparation = it.sensorPreparation.copy(pending = false,
                    elapsedMillis = SystemClock.elapsedRealtime() - started, status = "사전 준비 중단 · 실행 시간에 남은 준비를 포함해요")) }
                throw cancelled
            }
            catch (error: Exception) {
                updateState { it.copy(sensorPreparation = it.sensorPreparation.copy(pending = false,
                    elapsedMillis = SystemClock.elapsedRealtime() - started, status = "사전 준비를 완료하지 못했어요. 실행할 때 다시 확인해요.")) }
                android.util.Log.w("FieldGuardGenerationLatency", "Idle preparation skipped: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun canKeepSearchSession(preparing: Boolean = false): Boolean {
        val memory = ActivityManager.MemoryInfo()
        val manager = appContext.getSystemService(ActivityManager::class.java) ?: return false
        manager.getMemoryInfo(memory)
        val profile = DeviceProfile.read(appContext)
        return if (preparing) EngineReusePolicy.prepareWhileIdle(
            profile.totalRamGb, memory.availMem, memory.lowMemory || profile.lowRamDevice, profile.arm64,
        ) else EngineReusePolicy.retainForSearch(profile.totalRamGb, memory.availMem, memory.lowMemory || profile.lowRamDevice)
    }

    init {
        appContext.registerComponentCallbacks(memoryCallbacks)
        modelWork.observeForever(workObserver)
        seedKnowledge()
        // New Android versions no longer send running-low-memory callbacks. Poll only
        // memory metadata, never infer/generate periodically, and release large idle allocations.
        viewModelScope.launch {
            while (true) {
                delay(ModelStandbyPolicy.MEMORY_CHECK_MS)
                maintainModelStandby()
            }
        }
        viewModelScope.launch {
            WifiApHub.state.collect { ap ->
                val reading = ap.selected?.reading() ?: GasReading()
                updateState { it.copy(wifiAp = ap, gasReading = reading) }
            }
        }
        viewModelScope.launch {
            combine(GasMonitoringHub.state, WifiApHub.state) { monitor, ap -> monitor to ap.selectedDeviceId }
                .collect { (monitor, deviceId) ->
                    updateState { it.copy(gasMonitoring = monitor) }
                    val event = monitor.eventFor(deviceId)
                    if (event != null && event.assessment.urgent && monitor.current.containsKey(deviceId) && event.assessment.sequence != null && _uiState.value.sensorExplanation.eventId != event.id) {
                        explainSensorEvent(event)
                    }
                }
        }
        viewModelScope.launch {
            combine(GasAlarmHub.state, GasAlarmDemoHub.state) { alarms, demo -> alarms to demo }.collect { (alarms, demo) ->
                updateState { it.copy(gasAlarms = alarms, alarmDemo = demo) }
                val event = demo.event
                val trial = _uiState.value.sensorTrial
                if (demo.running && event?.assessment?.urgent == true && !trial.pending && trial.demoEventId != event.id &&
                    _uiState.value.sensorExplanation.eventId != event.id)
                    explainSensorEvent(event)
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
        if (_uiState.value.isAnswering || _uiState.value.sensorTrial.pending) return
        val asked = _uiState.value.input.trim()
        if (asked.isBlank()) {
            updateState { it.copy(inputError = "확인할 내용을 입력해 주세요") }
            onFailure?.invoke("질문을 정확히 인식하지 못했어요. 다시 시작해 주세요.")
            return
        }
        sensorExplanationJob?.cancel()
        updateState { it.copy(sensorExplanation = it.sensorExplanation.copy(pending = false)) }
        // 표시 중인 미완성 답변은 문맥에 넣지 않는다. 사용자가 쓴 원문과 검색용으로 복원한 질문을 구분한다.
        val conversation = _uiState.value.messages.filterNot { it.pending }.map { ConversationTurn(it.fromWorker, it.text, it.resolvedQuestion, it.topicQuestion, it.answerStatus, it.sourceIds, it.suggestions) }
        val request = ConversationContext.resolve(asked, conversation)
        val manualSensorInput = try { SensorTrialInput.fromQuestion(asked) } catch (error: IllegalArgumentException) {
            updateState { it.copy(inputError = error.message) }
            onFailure?.invoke(error.message ?: "측정값과 단위를 확인해 주세요.")
            return
        }
        val sensorQuestion = manualSensorInput != null || SensorExplanation.isCurrentSituationQuestion(asked)
        val sensorSnapshot = _uiState.value.alarmDemo.current.takeIf { _uiState.value.alarmDemo.running }
            ?: _uiState.value.gasMonitoring.current[_uiState.value.wifiAp.selectedDeviceId]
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
                sensorExplanationJob?.cancelAndJoin()
                resourceRelease?.join()
                if (sensorQuestion) idlePreparation?.join() else idlePreparation?.cancelAndJoin()
                history.append(chatId, ChatHistoryStore.Role.USER, asked, resolvedQuestion = resolved, topicQuestion = request.topic)
                var sensorAnswer: com.minyook.sllm2.data.SensorAnswerResult? = null
                val result = if (sensorQuestion) {
                    val snapshot = manualSensorInput?.assess(sensorPolicy, System.currentTimeMillis()) ?: sensorSnapshot
                    if (snapshot != null) {
                        sensorAnswer = sensorAnswerPipeline.answer(snapshot, asked,
                            modelReady = modelPreferences.status().phase == ModelPhase.READY,
                            submittedAtMillis = pending.startedAtElapsedRealtime) { update ->
                            updateState { state -> state.updateMessage(pending.id) { message -> message.copy(
                                text = update.preview.ifBlank { message.text },
                                progress = if (update.status.contains("검색")) AnswerProgress.SEARCHING else AnswerProgress.GENERATING_DOCUMENT,
                                animateAnswer = true) } }
                        }
                    }
                    val sources = sensorAnswer?.sources.orEmpty()
                    val resolution = com.minyook.sllm2.data.SearchResolution(asked, sources,
                        status = if (sensorAnswer?.modelAccepted == true) "answered" else "unconfirmed", message = "",
                        method = if (sensorAnswer?.modelAccepted == true) "sensor-rag-llm" else "sensor-reference",
                        searchComplete = sensorAnswer?.origin != "search-error")
                    val body = sensorAnswer?.let { answer -> if (answer.modelAccepted) answer.text else "${answer.notice}\n\n${answer.text}" }
                        ?: SensorExplanation.snapshotAnswer(null)
                    QuestionAnswerPipeline.Result(body,
                        com.minyook.sllm2.data.DocumentAnswerPlan.create(asked, resolution, repository.documentCount() > 0), resolution)
                } else answerPipeline.answer(request, voiceQuestion, pending.startedAtElapsedRealtime) { draft ->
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
                                sensorAnswer = sensorAnswer,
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
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { maintainModelStandby() }
            }
        }
    }

    private fun FieldGuardUiState.updateMessage(
        id: String,
        transform: (ChatMessageUi) -> ChatMessageUi,
    ): FieldGuardUiState = copy(messages = messages.map { if (it.id == id) transform(it) else it })

    private fun embedQuestion(query: String): FloatArray {
        semanticEncoder.cachedVector(query)?.let { return it }
        // Request entry points own preparation cancellation/joining. Never join the idle
        // job here: this encoder is also used by that job to prepare sensor evidence.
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

    fun bindGasWork(orderId: String, deviceId: String) = GasMonitoringHub.bind(appContext, orderId, deviceId)
    fun acknowledgeGasEvent(eventId: String) {
        viewModelScope.launch(Dispatchers.IO) { GasMonitoringHub.acknowledge(appContext, eventId) }
    }
    fun explainCurrentGas() {
        GasAlarmDemoHub.state.value.takeIf { it.running }?.event?.let { explainSensorEvent(it); return }
        val id = WifiApHub.state.value.selectedDeviceId
        GasMonitoringHub.state.value.eventFor(id)?.let(::explainSensorEvent)
    }
    fun openGasEvidence(documentId: String, page: Int) {
        repository.chunksForDocument(documentId).firstOrNull { it.pageNumber == page }?.toSourceUi()?.let { source ->
            updateState { it.copy(selectedSource = source, sourceReturnDestination = it.destination, destination = AppDestination.SOURCE) }
        }
    }

    fun changeSensorTrialValue(channel: GasChannel, value: String) {
        if (_uiState.value.sensorTrial.pending) return
        updateState { it.copy(sensorTrial = it.sensorTrial.copy(input = it.sensorTrial.input.change(channel, value), result = null, error = null, status = "", preview = "")) }
    }
    fun changeSensorTrialQuestion(value: String) {
        if (!_uiState.value.sensorTrial.pending) updateState { it.copy(sensorTrial = it.sensorTrial.copy(question = value, result = null, status = "", error = null, preview = "")) }
    }
    fun selectSensorTrialPreset(name: String) {
        if (_uiState.value.sensorTrial.pending) return
        SensorTrialInput.presets[name]?.let { preset ->
            updateState { it.copy(sensorTrial = it.sensorTrial.copy(input = preset, result = null, error = null, status = "")) }
        }
    }
    fun cancelSensorTrial() { sensorTrialJob?.cancel() }
    fun runSensorDemo() {
        if (WifiApHub.state.value.phase in setOf(ApPhase.STARTING, ApPhase.RUNNING)) {
            updateState { it.copy(sensorTrial = it.sensorTrial.copy(error = "AP 종료 후 알림 시연을 시작해 주세요. 실제 수신 경보를 우선합니다.")) }
            return
        }
        runSensorTrial(applyToDemo = true)
    }
    fun stopAlarmDemo() {
        sensorTrialJob?.cancel()
        updateState { it.copy(sensorTrial = it.sensorTrial.copy(runId = it.sensorTrial.runId + 1,
            pending = false, result = null, preview = "", status = "시연을 종료했어요.")) }
        GasAlarmDemoService.stop(appContext)
    }
    fun alarmDemoPermissionDenied() = updateState { it.copy(sensorTrial = it.sensorTrial.copy(error = "앱 알림 권한을 허용한 뒤 알림 시연을 시작해 주세요.")) }
    fun runSensorTrial() = runSensorTrial(applyToDemo = false)
    internal fun runSensorTrialForEvaluation(mode: com.minyook.sllm2.data.SensorAnswerMode) = runSensorTrial(false, mode)
    private fun runSensorTrial(applyToDemo: Boolean, mode: com.minyook.sllm2.data.SensorAnswerMode = com.minyook.sllm2.data.SensorAnswerMode.GROUNDED) {
        val trial = _uiState.value.sensorTrial
        if (trial.pending || _uiState.value.isAnswering) return
        val error = runCatching { trial.input.values(); require(trial.question.isNotBlank()) { "상황 질문을 입력해 주세요." } }.exceptionOrNull()
        if (error != null) {
            updateState { it.copy(sensorTrial = it.sensorTrial.copy(error = error.message)) }
            return
        }
        val runId = trial.runId + 1
        val started = SystemClock.elapsedRealtime()
        updateState { it.copy(sensorTrial = it.sensorTrial.copy(runId = runId, startedAtMillis = started,
            pending = true, result = null, error = null, preview = "",
            status = if (applyToDemo) "시연값 적용 중" else "가스 기준과 대응 절차 검색 중")) }
        fun updateTrial(change: (SensorTrialUi) -> SensorTrialUi) = updateState {
            if (it.sensorTrial.runId != runId) it else it.copy(sensorTrial = change(it.sensorTrial))
        }
        sensorTrialJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                val submitted = if (applyToDemo) {
                    val requestId = java.util.UUID.randomUUID().toString()
                    applyGasDemoInput(trial.input, requestId, GasAlarmDemoHub.state) {
                        GasAlarmDemoService.send(appContext, trial.input, requestId)
                    }.also { applied -> updateTrial { it.copy(demoEventId = applied.event?.id) } }.current
                } else GasAlarmDemoHub.state.value.current.takeIf { GasAlarmDemoHub.state.value.running }
                sensorExplanationJob?.cancelAndJoin()
                resourceRelease?.join()
                idlePreparation?.join()
                val assessment = submitted ?: trial.input.assess(sensorPolicy, System.currentTimeMillis())
                updateTrial { it.copy(status = "가스 기준과 대응 절차 검색 중") }
                val result = sensorAnswerPipeline.answer(assessment, trial.question,
                    modelReady = modelPreferences.status().phase == ModelPhase.READY, submittedAtMillis = started, mode = mode) { update ->
                    updateTrial { it.copy(status = update.status, preview = update.preview.ifBlank { it.preview }) }
                }
                updateTrial { it.copy(pending = false, preview = "", result = result,
                    status = result.notice, runs = (listOf(result) + it.runs).take(12)) }
            } catch (cancelled: CancellationException) {
                updateTrial { it.copy(pending = false, preview = "", status = "답변 생성을 취소했어요. 실행 중인 경보는 유지됩니다.") }
                throw cancelled
            } catch (error: Exception) {
                updateTrial { it.copy(pending = false, preview = "", error = if (error is IllegalStateException) error.message else null,
                    status = "상황 판단을 완료하지 못했어요. 문서와 모델 준비 상태를 확인해 주세요.") }
            }
        }
    }

    private fun explainSensorEvent(event: GasRiskEvent) {
        sensorExplanationJob?.cancel()
        val started = SystemClock.elapsedRealtime()
        updateState { it.copy(sensorExplanation = SensorExplanationUi(eventId = event.id, startedAtMillis = started)) }
        if (!appForeground || _uiState.value.documents.isEmpty() || _uiState.value.modelStatus.phase != ModelPhase.READY ||
            _uiState.value.isAnswering || _uiState.value.sensorTrial.pending) {
            updateState { it.copy(sensorExplanation = it.sensorExplanation.copy(status = "문서 기준 안내 표시 중 · EXAONE 설명은 모델 준비 후 확인할 수 있어요.")) }
            return
        }
        sensorExplanationJob = viewModelScope.launch(Dispatchers.Default) {
            updateState { it.copy(sensorExplanation = it.sensorExplanation.copy(pending = true, status = "가스 기준과 대응 절차 검색 중")) }
            try {
                val a = event.assessment
                resourceRelease?.join()
                idlePreparation?.join()
                val result = sensorAnswerPipeline.answer(a, modelReady = modelPreferences.status().phase == ModelPhase.READY,
                    submittedAtMillis = started) { update ->
                    updateState { state -> if (state.sensorExplanation.eventId != event.id) state else state.copy(
                        sensorExplanation = state.sensorExplanation.copy(status = update.status, text = update.preview.ifBlank { state.sensorExplanation.text })) }
                }
                updateState { state -> if (state.sensorExplanation.eventId != event.id) state else state.copy(
                    sensorExplanation = state.sensorExplanation.copy(text = if (result.modelAccepted) result.text else "", pending = false,
                        result = result,
                        elapsedMillis = SystemClock.elapsedRealtime() - started,
                        status = result.notice)) }
            } catch (error: CancellationException) {
                updateState { state -> if (state.sensorExplanation.eventId != event.id) state else state.copy(
                    sensorExplanation = state.sensorExplanation.copy(pending = false, status = "상태 변경 · 문서 기준 안내 유지")) }
                throw error
            } catch (_: Exception) {
                updateState { state -> if (state.sensorExplanation.eventId != event.id) state else state.copy(
                    sensorExplanation = state.sensorExplanation.copy(pending = false, status = "EXAONE 설명을 생성하지 못했어요 · 문서 기준 안내 유지")) }
            }
        }
    }

    fun onAppForeground() {
        appForeground = true
        backgroundSince = null
        maintainModelStandby()
        prepareIdleModel()
        resumeUrgentExplanation()
    }

    private fun resumeUrgentExplanation() {
        val state = _uiState.value
        if (!appForeground || state.documents.isEmpty() || state.modelStatus.phase != ModelPhase.READY ||
            state.isAnswering || state.sensorTrial.pending || state.sensorExplanation.pending || state.sensorExplanation.result != null) return
        val event = GasAlarmDemoHub.state.value.takeIf { it.running }?.event
            ?: GasMonitoringHub.state.value.eventFor(WifiApHub.state.value.selectedDeviceId)
        if (event?.assessment?.urgent == true && !(GasAlarmDemoHub.state.value.running && state.sensorTrial.demoEventId == event.id))
            explainSensorEvent(event)
    }

    fun onAppBackground() {
        appForeground = false
        backgroundSince = SystemClock.elapsedRealtime()
        maintainModelStandby()
    }

    private fun idleReleaseReason(): String? {
        if (SystemClock.elapsedRealtime() < memoryPressureUntil) return "시스템 메모리 회수 요청 · 모델 대기 해제"
        val memory = ActivityManager.MemoryInfo()
        appContext.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        return ModelStandbyPolicy.releaseReason(appForeground, sensingActive(), backgroundSince,
            SystemClock.elapsedRealtime(), memory.availMem, memory.lowMemory)
    }

    private fun sensingActive() = GasAlarmDemoHub.state.value.running || WifiApHub.state.value.phase in setOf(ApPhase.STARTING, ApPhase.RUNNING)

    private fun handleMemoryPressure() {
        viewModelScope.launch {
            memoryPressureUntil = SystemClock.elapsedRealtime() + 30_000L
            releaseIdleResources("시스템 메모리 회수 요청 · 모델 대기 해제")
        }
    }

    private fun maintainModelStandby() {
        val reason = idleReleaseReason()
        if (reason != null) { releaseIdleResources(reason); return }
        if (resourceRelease?.isActive == true || idlePreparation?.isActive == true) return
        val ready = runtime.isPreparedForQuestion()
        updateState { it.copy(sensorPreparation = it.sensorPreparation.copy(ready = ready,
            backend = runtime.preparedBackend(), status = when {
                !appForeground && ready && sensingActive() -> "가스 모니터링 중 · 모델 대기 유지"
                !appForeground && ready -> "백그라운드 대기 유지 · 60초 후 메모리 해제"
                ready -> "문서·모델 준비 완료 · 첫 실행 예열 완료"
                else -> it.sensorPreparation.status
            })) }
        if (appForeground) prepareIdleModel()
        if (ready) resumeUrgentExplanation()
    }

    /** Never race a resumed/new preparation against a stale background release. */
    private fun releaseIdleResources(reason: String) {
        val state = _uiState.value
        if (resourceRelease?.isActive == true || state.isAnswering || state.sensorTrial.pending || state.sensorExplanation.pending) return
        if (!state.sensorPreparation.ready && !state.sensorPreparation.pending && state.sensorPreparation.status == reason) return
        val preparation = idlePreparation
        resourceRelease = viewModelScope.launch {
            preparation?.cancelAndJoin()
            withContext(Dispatchers.Default) {
                semanticEncoder.release()
                runtime.release()
            }
            attemptedPreparation = null
            attemptedSearchPreparation = false
            updateState { it.copy(sensorPreparation = it.sensorPreparation.copy(pending = false, ready = false,
                backend = null, status = reason)) }
            android.util.Log.i("FieldGuardModelStandby", reason)
        }
    }

    fun persistSettings() {
        val current = _uiState.value.settings
        val previous = inferencePreferences.load()
        if (current != previous) {
            inferencePreferences.save(current)
            if (!_uiState.value.isAnswering && !_uiState.value.sensorTrial.pending && !_uiState.value.sensorExplanation.pending &&
                idlePreparation?.isActive != true && EngineReusePolicy.requiresReload(previous, current)) runtime.release()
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
                        onSuccess = { count -> "제공 문서 ${documents.size}개 · ${count}개 근거 조각을 기기에 저장했습니다" },
                        onFailure = { "지식베이스 준비에 실패했습니다. 앱을 다시 시작해 주세요." },
                    ),
                )
            }
            attemptedSensorPreparation = false
            prepareIdleModel()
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
        appContext.unregisterComponentCallbacks(memoryCallbacks)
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
        const val WELCOME = "안녕하세요. 스마트교차로(SIS) 성능평가 기준, 안전작업 가이드와 점검표를 근거로 답변합니다.\n\n무엇을 확인해 드릴까요?"
        val WAKE_WORD = Regex("(?i)(오\\s*투\\s*야|o\\s*2\\s*야)")
    }
}
