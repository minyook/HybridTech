package com.minyook.sllm2.ui

/**
 * Compose 화면에서 외부 기능으로 나가는 이벤트 계약. MainActivity가 각 콜백을 ViewModel/음성 컨트롤러에 연결한다.
 * 화면은 저장소·추론 엔진·권한 요청기를 직접 생성하지 않으므로 동일 화면을 독립적인 계측 fixture에서도 사용한다.
 */
data class FieldGuardActions(
    val onNavigate: (AppDestination) -> Unit,
    val onNewChat: () -> Unit,
    val onLoadChat: (String) -> Unit,
    val onInputChange: (String) -> Unit,
    val onSubmit: () -> Unit,
    val onPreset: (String) -> Unit,
    val onDownloadModel: () -> Unit,
    val onContextTokens: (Int) -> Unit,
    val onResponseTokens: (Int) -> Unit,
    val onSaveSettings: () -> Unit,
    val onStartAp: () -> Unit,
    val onSelectMeter: (String) -> Unit,
    val onStopAp: () -> Unit,
    val onVoiceClick: () -> Unit,
    val onVoiceLongClick: () -> Unit,
    val onAutomaticAnswerLength: (Boolean) -> Unit = {},
    val onStopVoice: () -> Unit = {},
    val onPrepareVoice: () -> Unit = {},
    val onVoiceReadAnswers: (Boolean) -> Unit = {},
    val onCompleteOnboarding: () -> Unit = {},
    val onOpenSource: (Long) -> Unit = {},
    val onOpenDocument: (String) -> Unit = {},
    val onAdjacentSource: (Int) -> Unit = {},
    val onLibraryQuery: (String) -> Unit = {},
    val onToggleChecklist: (Int) -> Unit = {},
    val onSaveChecklist: () -> Unit = {},
    val onClearChatHistory: () -> Unit = {},
    val onDownloadWithToken: (String) -> Unit = {},
)
