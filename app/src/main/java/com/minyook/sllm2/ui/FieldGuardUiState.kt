package com.minyook.sllm2.ui

import com.minyook.sllm2.data.ChatHistoryStore
import com.minyook.sllm2.data.SearchSuggestion
import com.minyook.sllm2.data.SensorTrialInput
import com.minyook.sllm2.data.SensorAnswerResult
import com.minyook.sllm2.gas.WifiApUiState
import com.minyook.sllm2.gas.GasReading
import com.minyook.sllm2.gas.GasMonitoringState
import com.minyook.sllm2.model.DeviceProfile
import com.minyook.sllm2.model.InferenceSettings
import com.minyook.sllm2.model.ModelPhase
import com.minyook.sllm2.model.ModelStatus
import com.minyook.sllm2.model.GenerationMetrics
import java.util.UUID

enum class AppDestination {
    HOME, CHAT, HISTORY, SOURCE, VOICE, SENSOR, SENSOR_DISCONNECTED,
    CHECKLIST, LIBRARY, MODEL, INFERENCE, DATA, SETTINGS, SYSTEM, LOCAL_CHECKLIST, SUPERVISOR,
}

data class SourceUi(
    val id: Long,
    val documentId: String,
    val documentTitle: String,
    val pageNumber: Int,
    val heading: String,
    val body: String,
)

data class DocumentUi(val id: String, val title: String, val chunkCount: Int)

enum class AnswerProgress(val label: String) {
    SEARCHING("문서 검색 중"),
    GENERATING_DOCUMENT("문서 답변 생성 중"),
    GENERATING_GENERAL("일반 지식 답변 생성 중"),
}

data class ChatMessageUi(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val fromWorker: Boolean,
    val pending: Boolean = false,
    val startedAtElapsedRealtime: Long = 0L,
    val sourceIds: List<Long> = emptyList(),
    val sourceLabels: Map<Long, String> = emptyMap(),
    val suggestions: List<SearchSuggestion> = emptyList(),
    val resolvedQuestion: String? = null,
    val topicQuestion: String? = null,
    val answerStatus: String? = null,
    val animateAnswer: Boolean = false,
    val progress: AnswerProgress? = if (pending) AnswerProgress.SEARCHING else null,
    val completedInMillis: Long? = null,
    val sensorAnswer: SensorAnswerResult? = null,
)

data class FieldGuardUiState(
    val destination: AppDestination = AppDestination.CHAT,
    val activeChatId: String? = null,
    val messages: List<ChatMessageUi> = listOf(
        ChatMessageUi(
            text = "안녕하세요. 스마트교차로(SIS) 성능평가 기준, 안전작업 가이드와 점검표를 근거로 답변합니다.\n\n무엇을 확인해 드릴까요?",
            fromWorker = false,
        ),
    ),
    val histories: List<ChatHistoryStore.Session> = emptyList(),
    val input: String = "",
    val inputError: String? = null,
    val isAnswering: Boolean = false,
    val knowledgeStatus: String = "제공 문서를 준비하는 중입니다…",
    val modelStatus: ModelStatus = ModelStatus(ModelPhase.NOT_INSTALLED, 0),
    val modelProgress: Int? = null,
    val lastInference: GenerationMetrics? = null,
    val deviceProfile: DeviceProfile? = null,
    val settings: InferenceSettings = InferenceSettings(),
    val settingsSaved: Boolean = false,
    val gasReading: GasReading = GasReading(),
    val wifiAp: WifiApUiState = WifiApUiState(),
    val gasMonitoring: GasMonitoringState = GasMonitoringState(),
    val sensorExplanation: SensorExplanationUi = SensorExplanationUi(),
    val sensorTrial: SensorTrialUi = SensorTrialUi(),
    val sensorPreparation: SensorPreparationUi = SensorPreparationUi(),
    val gasAlarms: com.minyook.sllm2.gas.GasAlarmState = com.minyook.sllm2.gas.GasAlarmState(),
    val alarmDemo: com.minyook.sllm2.gas.GasAlarmDemoState = com.minyook.sllm2.gas.GasAlarmDemoState(),
    val onboardingComplete: Boolean = true,
    val documents: List<DocumentUi> = emptyList(),
    val selectedSource: SourceUi? = null,
    val sourceReturnDestination: AppDestination = AppDestination.CHAT,
    val libraryQuery: String = "",
    val libraryResults: List<SourceUi> = emptyList(),
    val checklistChecked: Set<Int> = emptySet(),
    val checklistSaved: Boolean = false,
)

data class SensorExplanationUi(
    val eventId: String? = null, val text: String = "", val pending: Boolean = false,
    val startedAtMillis: Long = 0L, val elapsedMillis: Long? = null, val status: String = "",
    val result: SensorAnswerResult? = null,
)

data class SensorTrialUi(
    val input: SensorTrialInput = SensorTrialInput(),
    val question: String = "현재 측정값에서 어떤 가스가 문제인지 이유를 설명하고, 지금 해야 할 조치를 알려 주세요.",
    val pending: Boolean = false, val runId: Long = 0,
    val startedAtMillis: Long = 0, val status: String = "", val preview: String = "",
    val error: String? = null, val result: SensorAnswerResult? = null,
    val runs: List<SensorAnswerResult> = emptyList(),
    val demoEventId: String? = null,
)

data class SensorPreparationUi(
    val pending: Boolean = false, val status: String = "문서·모델 사전 준비 대기",
    val startedAtMillis: Long = 0, val elapsedMillis: Long? = null,
    val ready: Boolean = false, val backend: String? = null, val fallbackReason: String = "",
)
