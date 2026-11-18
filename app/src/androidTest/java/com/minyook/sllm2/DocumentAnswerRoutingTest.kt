package com.minyook.sllm2

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import com.minyook.sllm2.ui.AppDestination
import com.minyook.sllm2.ui.FieldGuardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Drives the installed app's actual chat and navigates to its bundled PDF. */
class DocumentAnswerRoutingTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val timing = "밀폐공간 작업을 일시 중단했다가 다시 시작하기 전에 산소와 유해가스 농도를 측정해야 하나요?"

    @Test fun documentAnswerFinishesWithoutGenerationAndOpensTheCorrectPdfPage() {
        val viewModel = ask(timing)
        val state = viewModel.uiState.value
        val answer = state.messages.last()
        assertTrue(answer.text.contains("다시 시작하기 전"))
        assertTrue(answer.text.contains("측정해야 합니다"))
        assertNull(state.lastInference)
        val label = answer.sourceLabels.getValue(answer.sourceIds.single())
        compose.onNodeWithText(label).performClick()
        compose.waitUntil(10_000) { viewModel.uiState.value.destination == AppDestination.SOURCE }
        val source = requireNotNull(viewModel.uiState.value.selectedSource)
        assertEquals(24, source.pageNumber)
        val pdf = hasContentDescription("${source.documentTitle} 24쪽 PDF 원본")
        compose.waitUntil(10_000) { compose.onAllNodes(pdf).fetchSemanticsNodes().size == 1 }
        compose.onNode(pdf).assertIsDisplayed()
    }

    @Test fun independentlyDocumentedRequirementsPreserveTheEntireList() {
        val viewModel = ask("$timing 그리고 산소 유해가스 농도 측정자의 자격")
        val state = viewModel.uiState.value
        val answer = state.messages.last()
        assertTrue(answer.text.contains("다시 시작하기 전"))
        for (qualification in listOf("관리감독자", "안전관리자", "보건관리자", "안전관리전문기관", "보건관리전문기관",
            "건설재해예방전문지도기관", "작업환경측정기관", "교육 이수자")) {
            assertTrue("Missing qualification: $qualification", answer.text.contains(qualification))
        }
        assertTrue(answer.sourceLabels.values.any { "24쪽" in it })
        assertTrue(answer.sourceLabels.values.any { "25쪽" in it })
        assertNull(state.lastInference)
    }

    private fun ask(question: String): FieldGuardViewModel {
        val viewModel = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        compose.onNodeWithTag("homeAsk").performScrollTo().performClick()
        compose.onNodeWithTag("chatInput").performTextReplacement(question)
        val started = SystemClock.elapsedRealtime()
        compose.onNodeWithTag("sendMessage").performClick()
        compose.waitUntil(120_000) {
            val state = viewModel.uiState.value
            !state.isAnswering && state.messages.lastOrNull()?.let { !it.fromWorker && !it.pending && it.sourceIds.isNotEmpty() } == true
        }
        val state = viewModel.uiState.value
        Log.i("FieldGuardRoutingTest", "completionMs=${SystemClock.elapsedRealtime() - started} modelPhase=${state.modelStatus.phase} backend=${state.lastInference?.backend}")
        return viewModel
    }
}
