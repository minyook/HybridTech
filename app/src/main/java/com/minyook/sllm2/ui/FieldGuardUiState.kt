package com.minyook.sllm2.ui

import com.minyook.sllm2.data.ChatHistoryStore
import com.minyook.sllm2.data.SearchSuggestion
import com.minyook.sllm2.gas.WifiApUiState
import com.minyook.sllm2.gas.GasReading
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
)

data class FieldGuardUiState(
    val destination: AppDestination = AppDestination.CHAT,
    val activeChatId: String? = null,
    val messages: List<ChatMessageUi> = listOf(
        ChatMessageUi(
            text = "안녕하세요. 밀폐공간 안전작업 가이드와 점검표를 근거로 답변합니다.\n\n무엇을 확인해 드릴까요?",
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
    val onboardingComplete: Boolean = true,
    val documents: List<DocumentUi> = emptyList(),
    val selectedSource: SourceUi? = null,
    val sourceReturnDestination: AppDestination = AppDestination.CHAT,
    val libraryQuery: String = "",
    val libraryResults: List<SourceUi> = emptyList(),
    val checklistChecked: Set<Int> = emptySet(),
    val checklistSaved: Boolean = false,
)
