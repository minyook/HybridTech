package com.minyook.sllm2

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import com.minyook.sllm2.ui.AppDestination
import com.minyook.sllm2.ui.FieldGuardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Actual installed chat -> cited SIS document -> bundled PDF page, preserving existing app data. */
class SmartIntersectionUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun cameraQuestionAnswersFromSisAndOpensConvertedSourcePage() {
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        compose.waitUntil(30_000) { vm.uiState.value.documents.any { it.id == "its_sis_performance_2023" } }
        compose.runOnIdle { vm.newChat() }
        compose.onNodeWithTag("chatInput").performTextReplacement("스마트교차로 평가용 카메라 설치 높이는 최소 몇 미터인가요?")
        compose.onNodeWithTag("sendMessage").performClick()
        compose.waitUntil(120_000) {
            vm.uiState.value.let { s -> !s.isAnswering && s.messages.lastOrNull()?.let { !it.fromWorker && !it.pending && it.sourceIds.isNotEmpty() } == true }
        }
        val answer = vm.uiState.value.messages.last()
        assertTrue(answer.text, answer.text.contains("4.5"))
        assertFalse(answer.text, answer.text.contains("600대"))
        assertFalse(answer.sourceLabels.values.any { it.contains("스마트교차로") && it.contains("7쪽") })
        val citation = answer.sourceLabels.entries.first { it.value.contains("스마트교차로") && it.value.contains("6쪽") }
        saveScreen("sis-answer.png")
        compose.onNodeWithText(citation.value).performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.uiState.value.destination == AppDestination.SOURCE }
        val source = requireNotNull(vm.uiState.value.selectedSource)
        assertEquals("its_sis_performance_2023", source.documentId)
        assertEquals(6, source.pageNumber)
        val pdf = hasContentDescription("${source.documentTitle} 6쪽 PDF 원본")
        compose.waitUntil(15_000) { compose.onAllNodes(pdf).fetchSemanticsNodes().size == 1 }
        compose.onNode(pdf).assertIsDisplayed()
        compose.onNodeWithText("제공된 HWP의 PDF 변환본 · 6/9쪽").assertIsDisplayed()
        saveScreen("sis-source-page-6.png")
    }

    private fun saveScreen(name: String) {
        val output = File(compose.activity.filesDir, name)
        output.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
