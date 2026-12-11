package com.minyook.sllm2

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.model.ModelPhase
import com.minyook.sllm2.ui.AppDestination
import com.minyook.sllm2.ui.FieldGuardViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Opt-in real RAG/EXAONE latency measurement. No AP, notification or work-order mutation.
 * A reference/fallback is recorded as failure, never as a fast model answer. */
class SensorTrialDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun measureManualSensorSituationsAndOpenRetrievedPdf() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runSensorTrial") == "1")
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        compose.waitUntil(30_000) { vm.uiState.value.documents.isNotEmpty() }
        assumeTrue("Download the EXAONE model before measuring", vm.uiState.value.modelStatus.phase == ModelPhase.READY)
        val folder = File(compose.activity.filesDir, "validation-sensor-trial").apply { mkdirs() }
        val rows = JSONArray()
        compose.runOnIdle { vm.completeOnboarding(); vm.navigate(AppDestination.SENSOR) }
        compose.waitUntil(120_000) { vm.uiState.value.sensorPreparation.let { !it.pending && it.startedAtMillis > 0 } }
        compose.onNodeWithTag("sensorTrialDiagnostics").performScrollTo().performClick()
        val presets = args.getString("presets")?.split(',') ?: listOf("기준 이내", "시연 주의", "산소 부족", "복합 위험", "상한 경계", "미측정 포함")
        for (preset in presets) {
            compose.onNodeWithTag("sensorTrialPresetMenu").performScrollTo().performClick()
            compose.onNodeWithTag("sensorTrialPreset_$preset").performClick()
            compose.onNodeWithTag("runSensorTrial").performScrollTo().performClick()
            compose.waitUntil(240_000) { vm.uiState.value.sensorTrial.let { !it.pending && it.result != null } }
            val result = requireNotNull(vm.uiState.value.sensorTrial.result)
            val row = JSONObject().put("preset", preset).put("origin", result.origin).put("notice", result.notice)
                .put("rejectionReason", result.rejectionReason).put("missingActions", JSONArray(result.missingActions))
                .put("rejectedGeneration", result.rejectedGeneration)
                .put("text", result.text).put("searchMs", result.timing.searchMs).put("firstActionMs", result.timing.firstActionMs)
                .put("generationMs", result.timing.generationMs).put("totalMs", result.timing.totalMs)
                .put("preparationWaitMs", result.timing.preparationWaitMs).put("searchCacheHit", result.timing.searchCacheHit)
                .put("reusedEngine", result.metrics?.reusedEngine).put("initializationMs", result.metrics?.initializationMs)
                .put("backend", result.metrics?.backend).put("decodeTokens", result.metrics?.decodeTokens)
                .put("engineFirstChunkMs", result.metrics?.firstChunkMs).put("outputLimitReached", result.metrics?.outputLimitReached)
                .put("sources", JSONArray(result.sources.map { "${it.chunk.documentId}:${it.chunk.pageNumber}" }))
            rows.put(row)
            File(folder, "results.json").writeText(JSONObject().put("cases", rows).toString(2))
            assertTrue("$preset: ${result.notice}", result.modelAccepted)
            assertNotNull(result.timing.firstActionMs)
            assertTrue(result.timing.firstActionMs!! <= result.timing.totalMs)
            compose.onNodeWithTag("sensorTrialResultNotice").performScrollTo()
            File(folder, "answer-${rows.length()}.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNodeWithTag("sensorTrialSourceDocument_confined_space_safety_guide_2022").performScrollTo().performClick()
        compose.onNodeWithTag("sensorTrialSource24").performClick()
        compose.waitUntil(10_000) { vm.uiState.value.destination == AppDestination.SOURCE }
        val source = requireNotNull(vm.uiState.value.selectedSource)
        assertEquals(24, source.pageNumber)
        val pdf = hasContentDescription("${source.documentTitle} 24쪽 PDF 원본")
        compose.waitUntil(15_000) { compose.onAllNodes(pdf).fetchSemanticsNodes().isNotEmpty() }
        File(folder, "source.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
