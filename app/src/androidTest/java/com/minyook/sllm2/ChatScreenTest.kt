/* 소스 안내
 * 실제 Compose 목록·표시 프레임·키보드 크기 변화·복사/출처을 검증하는 Android 계측 검사다.
 * 검사 예: aLongAnswerStartsAtItsEndAndComposesOnlyAViewport, readingOlderTextPausesFollowingWithoutMovingComposerAndCanResume, returningToTheBottomResumesFollowingAndChatSwitchResetsPosition
 * 실행: 연결된 Android 기기/에뮬레이터의 AndroidJUnitRunner. opt-in 인자는 본문 assume/arguments 조건을 확인한다.
 */
package com.minyook.sllm2

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.minyook.sllm2.ui.*
import com.minyook.sllm2.data.GeneralKnowledgeAnswer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Inert Compose fixture: no production ViewModel, model, microphone or AP. */
@RunWith(AndroidJUnit4::class)
class ChatScreenTest {
    @get:Rule val compose = createAndroidComposeRule<WorkspacePreviewActivity>()
    private val answer = ChatMessageUi(id = "answer", text = (1..120).joinToString("\n\n") { "- 문서 항목 $it: 사용 조건과 출처를 함께 확인합니다." }, fromWorker = false, pending = true)
    private val ui = mutableStateOf(FieldGuardUiState(activeChatId = "chat", messages = listOf(ChatMessageUi(id = "question", text = "장비 알려줘", fromWorker = true), answer), isAnswering = true))
    private val ime = mutableStateOf(false)
    private val viewport = mutableStateOf(720)

    private fun actions(submit: () -> Unit = {}, openSource: (Long) -> Unit = {}) = FieldGuardActions(onNavigate={},onNewChat={},onLoadChat={},onInputChange={value->ui.value=ui.value.copy(input=value)},onSubmit=submit,onPreset={},onDownloadModel={},onContextTokens={},onResponseTokens={},onSaveSettings={},onStartAp={},onSelectMeter={},onStopAp={},onVoiceClick={},onVoiceLongClick={},onOpenSource=openSource)

    private fun show(actions: FieldGuardActions = actions(), voice: VoiceUiState = VoiceUiState(available=false)) {
        compose.setContent {
            androidx.compose.material3.MaterialTheme {
                Box(Modifier.width(390.dp).height(viewport.value.dp)) { WorkspaceChat(ui.value, voice, actions, ime.value) }
            }
        }
        compose.waitForIdle()
    }
    private fun position(): Float = compose.onNodeWithTag("conversationList").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun assertAtBottom() {
        compose.onNodeWithTag("conversationEnd").assertIsDisplayed()
        val range=compose.onNodeWithTag("conversationList").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(range.maxValue(),range.value(),.5f)
    }

    @Test fun aLongAnswerStartsAtItsEndAndComposesOnlyAViewport() {
        show()
        compose.onNodeWithTag("conversationEnd").assertIsDisplayed()
        compose.onNodeWithText("문서 항목 120:", substring=true).assertIsDisplayed()
        compose.onNodeWithText("문서 항목 1:", substring=true).assertDoesNotExist()
        compose.onNodeWithTag("scrollLatest").assertDoesNotExist()
    }

    @Test fun readingOlderTextPausesFollowingWithoutMovingComposerAndCanResume() {
        show()
        val composer = compose.onNodeWithTag("chatComposer").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("conversationList").performTouchInput { swipeDown() }
        compose.onNodeWithTag("scrollLatest").assertIsDisplayed()
        val before = position()
        compose.runOnIdle { ui.value=ui.value.copy(messages=listOf(ui.value.messages.first(),answer.copy(text=answer.text+"\n\n추가된 답변"))) }
        assertEquals(before, position(), 1f)
        assertEquals(composer, compose.onNodeWithTag("chatComposer").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("scrollLatest").performClick()
        assertAtBottom()
        compose.onNodeWithTag("scrollLatest").assertDoesNotExist()
        compose.runOnIdle { ui.value=ui.value.copy(messages=listOf(ui.value.messages.first(),answer.copy(text=answer.text+"\n\n다음 보충 답변"))) }
        compose.onNodeWithText("다음 보충 답변").assertIsDisplayed()
        compose.onNodeWithTag("conversationEnd").assertIsDisplayed()
    }

    @Test fun returningToTheBottomResumesFollowingAndChatSwitchResetsPosition() {
        show()
        compose.onNodeWithTag("conversationList").performTouchInput { swipeDown() }
        compose.onNodeWithTag("scrollLatest").assertIsDisplayed()
        compose.onNodeWithTag("conversationList").performScrollToNode(hasTestTag("conversationEnd"))
        compose.onNodeWithTag("scrollLatest").assertDoesNotExist()
        compose.runOnIdle { ui.value=ui.value.copy(activeChatId="other",messages=listOf(answer.copy(id="other-answer",text="다른 대화의 끝",pending=false))) }
        compose.onNodeWithText("다른 대화의 끝").assertIsDisplayed()
    }

    @Test fun streamingTextKeepsFollowingWhenTheLastRowWrapsWithoutAddingRows() {
        show()
        val longer = answer.text + " 사용 조건을 단계별로 확인합니다.".repeat(12)
        compose.runOnIdle {
            ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), answer.copy(text = longer)))
        }
        assertAtBottom()
        compose.onNodeWithTag("scrollLatest").assertDoesNotExist()
    }

    @Test fun imeSendUsesTheSameValidationAndHidesIdleVoicePanel() {
        var submits = 0
        ui.value=FieldGuardUiState()
        ime.value=true
        show(actions(submit={submits++;ui.value=ui.value.copy(input="",isAnswering=true)}))
        compose.onNodeWithTag("voiceConversationBar").assertDoesNotExist()
        compose.onNodeWithTag("sendMessage").assertIsNotEnabled()
        compose.onNodeWithTag("chatInput").performTextInput("작업장비")
        compose.onNodeWithTag("sendMessage").assertIsEnabled()
        compose.onNodeWithTag("chatInput").performImeAction()
        compose.runOnIdle { assertEquals(1,submits) }
        compose.onNodeWithTag("sendMessage").assertIsNotEnabled()
    }

    @Test fun textChatNeverShowsAVoiceStatusBoxEvenIfVoiceStateIsActive() {
        ime.value=true
        show(voice=VoiceUiState(available=true,conversationEnabled=true))
        compose.onNodeWithTag("chatInput").assertIsNotEnabled()
        compose.onNodeWithTag("sendMessage").assertIsNotEnabled()
        compose.onNodeWithTag("voiceQuestion").assertIsEnabled()
        compose.onNodeWithTag("voiceConversationBar").assertDoesNotExist()
        compose.onNodeWithTag("voiceControls").assertDoesNotExist()
    }

    @Test fun explicitLatestJumpWorksEvenWhenFollowingWasAlreadyEnabled() {
        show()
        repeat(2) {
            compose.onNodeWithTag("conversationList").performScrollToIndex(25)
            compose.onNodeWithTag("scrollLatest").assertIsDisplayed().performClick()
            assertAtBottom()
        }
    }

    @Test fun keyboardResizeTracksTheActualViewportAfterVisibilityChanges() {
        show()
        val closed=compose.onNodeWithTag("chatComposer").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { ime.value=true }
        for(height in listOf(650,540,430,360)) {
            compose.runOnIdle { viewport.value=height }
            assertAtBottom()
            val input=compose.onNodeWithTag("chatComposer").fetchSemanticsNode().boundsInRoot
            val conversation=compose.onNodeWithTag("conversationList").fetchSemanticsNode().boundsInRoot
            assertTrue(conversation.bottom<=input.top)
            assertTrue(input.bottom<closed.bottom)
        }
        compose.runOnIdle { ime.value=false;viewport.value=720 }
        assertAtBottom()
    }

    @Test fun openingTheKeyboardReturnsFromOlderTextToTheLatestAnswer() {
        show()
        compose.onNodeWithTag("conversationList").performTouchInput { swipeDown() }
        compose.onNodeWithTag("scrollLatest").assertIsDisplayed()
        compose.runOnIdle { ime.value=true;viewport.value=420 }
        assertAtBottom()
        compose.onNodeWithTag("scrollLatest").assertDoesNotExist()
    }

    @Test fun sourceAndCopyUseTheOriginalFullAnswerAfterBlockSplitting() {
        var opened = 0L
        val text = "**확인 조건**\n\n- 장비와 연결된 사용 조건"
        ui.value=ui.value.copy(messages=listOf(answer.copy(text="[답변]\n$text",pending=false,sourceIds=listOf(27),sourceLabels=mapOf(27L to "안전 가이드 · 27쪽"))),isAnswering=false)
        show(actions(openSource={opened=it}))
        compose.onNodeWithText("[답변]").assertDoesNotExist()
        compose.onNodeWithText("문서 근거 답변").assertDoesNotExist()
        compose.onNodeWithText("안전 가이드 · 27쪽").performClick()
        compose.runOnIdle { assertEquals(27L,opened) }
        compose.onNodeWithTag("copyAnswer:answer").performScrollTo().performClick()
        compose.runOnIdle {
            val clipboard=compose.activity.getSystemService(android.content.ClipboardManager::class.java)
            assertEquals(text,clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
    }
    @Test fun generalKnowledgeIsLabelledWithoutInventedDocumentSources() {
        ui.value=ui.value.copy(messages=listOf(answer.copy(text=GeneralKnowledgeAnswer.finish("## RAG\n\n문서 검색을 연결하는 방식입니다.","RAG가 뭐야?"),pending=false)),isAnswering=false)
        show()
        compose.onNodeWithText("일반 지식 안내", substring=true).assertIsDisplayed()
        compose.onNodeWithText("참조한 문서").assertDoesNotExist()
    }

    @Test fun generalAnswerShowsProgressDuringStreamingAndTotalTimeAfterCompletion() {
        val searching = ChatMessageUi(
            text = "",
            fromWorker = false,
            pending = true,
            startedAtElapsedRealtime = SystemClock.elapsedRealtime() - 1_000L,
        )
        ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), searching))
        show()
        compose.onNodeWithText("문서 검색 중").assertIsDisplayed()
        compose.onNodeWithText("경과", substring = true).assertIsDisplayed()

        val generating = searching.copy(progress = AnswerProgress.GENERATING_GENERAL)
        compose.runOnIdle { ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), generating)) }
        compose.onNodeWithText("일반 지식 답변 생성 중").assertIsDisplayed()
        compose.onNodeWithText("문서 검색 중").assertDoesNotExist()

        val streaming = generating.copy(text = "일반 지식으로 작성한 초안이에요.")
        compose.runOnIdle { ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), streaming)) }
        compose.onNodeWithText(streaming.text).assertIsDisplayed()
        compose.onNodeWithText("일반 지식 답변 생성 중").assertIsDisplayed()
        compose.onNodeWithText("경과", substring = true).assertIsDisplayed()

        val finished = streaming.copy(pending = false, progress = null, completedInMillis = 5_678L)
        compose.runOnIdle {
            ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), finished), isAnswering = false)
        }
        compose.onNodeWithText("일반 지식 답변 생성 중").assertDoesNotExist()
        compose.onNodeWithText("경과", substring = true).assertDoesNotExist()
        compose.onNodeWithText("5.6초 소요").assertIsDisplayed()
    }

    @Test fun documentAnswerStreamsWithProgressAndShowsItsSourceAfterCompletion() {
        val pending = ChatMessageUi(
            text = "", fromWorker = false, pending = true,
            progress = AnswerProgress.GENERATING_DOCUMENT, animateAnswer = true,
        )
        ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), pending))
        show()
        compose.onNodeWithText("문서 답변 생성 중").assertIsDisplayed()

        val first = "전원을 연결한 뒤 표시등을 확인합니다."
        compose.runOnIdle {
            ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), pending.copy(text = first)))
        }
        compose.onNodeWithText(first).assertIsDisplayed()
        compose.onNodeWithText("문서 답변 생성 중").assertIsDisplayed()
        compose.onNodeWithTag("copyAnswer:${pending.id}").assertDoesNotExist()

        val complete = pending.copy(
            text = "$first\n\n이상 소음이 계속되면 시험을 중단합니다.",
            pending = false, progress = null, completedInMillis = 8_200L,
            sourceIds = listOf(27L), sourceLabels = mapOf(27L to "안전 가이드 · 27쪽"),
        )
        compose.runOnIdle {
            ui.value = ui.value.copy(messages = listOf(ui.value.messages.first(), complete), isAnswering = false)
        }
        compose.onNodeWithText("문서 답변 생성 중").assertDoesNotExist()
        compose.onNodeWithText("안전 가이드 · 27쪽").assertIsDisplayed()
        compose.onNodeWithText("8.2초 소요").assertIsDisplayed()
    }
    @Test fun legacyTopicSuggestionsNeverRenderSelectionControls() {
        val options = listOf(com.minyook.sllm2.data.SearchSuggestion("측정 위치", "산소 측정 위치"), com.minyook.sllm2.data.SearchSuggestion("측정 시기", "산소 측정 시기"))
        ui.value = FieldGuardUiState(activeChatId = "options", messages = listOf(answer.copy(text = "이미 저장된 답변입니다.", suggestions = options, pending = true)), isAnswering = true)
        show()
        compose.onNodeWithTag("answerChoices:answer").assertDoesNotExist()
        compose.onNodeWithText("측정 위치").assertDoesNotExist()
        compose.runOnIdle { ui.value = ui.value.copy(messages = ui.value.messages.map { it.copy(pending = false) }, isAnswering = false) }
        compose.onNodeWithTag("answerChoices:answer").assertDoesNotExist()
        compose.onNodeWithText("측정 시기").assertDoesNotExist()
    }

    @Test fun generatedTextRevealsAcrossFramesInsteadOfJumpingBySentence() {
        val message=mutableStateOf(ChatMessageUi(id="smooth",text="",fromWorker=false,pending=true,animateAnswer=true))
        compose.mainClock.autoAdvance=false
        try {
            compose.setContent { androidx.compose.material3.Text(rememberRevealedMessage(message.value).text,Modifier.testTag("smoothText")) }
            compose.mainClock.advanceTimeByFrame()
            val text="장비 배치와 연결 조건을 함께 확인하세요. ".repeat(6)
            compose.runOnUiThread { message.value=message.value.copy(text=text) }
            val lengths=mutableSetOf<Int>()
            repeat(8) {
                compose.mainClock.advanceTimeBy(48)
                val shown=compose.onNodeWithTag("smoothText").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(""){it.text}
                assertTrue(text.startsWith(shown));assertTrue(shown.length<text.length)
                lengths+=shown.length
            }
            assertTrue("Several display updates per accepted chunk",lengths.size>=4)
            compose.runOnUiThread { message.value=message.value.copy(pending=false) }
            compose.mainClock.advanceTimeBy(240)
            compose.onNodeWithTag("smoothText").assertTextEquals(text)
        } finally {compose.mainClock.autoAdvance=true}
    }
}
