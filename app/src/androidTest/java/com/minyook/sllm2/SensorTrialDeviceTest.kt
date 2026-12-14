package com.minyook.sllm2

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.model.ModelPhase
import com.minyook.sllm2.data.SensorAnswerMode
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

    /** Balanced question order on the same runtime and snapshots; no alarm or work mutation. */
    @Test fun compareBriefAndDetailedForSameSnapshots() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runSensorComparison") == "1")
        assumeTrue("Stop the alarm simulator first", !com.minyook.sllm2.gas.GasAlarmDemoHub.state.value.running)
        assumeTrue("Stop actual AP reception first", com.minyook.sllm2.gas.WifiApHub.state.value.phase !in
            setOf(com.minyook.sllm2.gas.ApPhase.STARTING, com.minyook.sllm2.gas.ApPhase.RUNNING))
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        compose.waitUntil(30_000) { vm.uiState.value.documents.isNotEmpty() }
        assumeTrue("Install the EXAONE model first", vm.uiState.value.modelStatus.phase == ModelPhase.READY)
        compose.runOnIdle { vm.completeOnboarding(); vm.navigate(AppDestination.SENSOR) }
        compose.waitUntil(120_000) { vm.uiState.value.sensorPreparation.let { !it.pending && it.startedAtMillis > 0 } }
        val saved = vm.uiState.value.sensorTrial
        val rows = JSONArray()
        val folder = File(compose.activity.filesDir, "validation-sensor-comparison").apply { mkdirs() }
        val questions = mapOf(
            "brief" to "현재 가스 측정값에서 경보가 필요한가요? 대피 여부와 지금 해야 할 행동을 알려 주세요.",
            "detailed" to "현재 측정값에서 어떤 가스가 문제인지 이유를 설명하고, 지금 해야 할 조치를 알려 주세요.",
        )
        val rounds = args.getString("comparisonRounds")?.toInt() ?: 2
        val presets = args.getString("comparisonPresets")?.split(',') ?: listOf("기준 이내", "위험", "복합 위험")
        try {
            for (round in 1..rounds) for (preset in presets) {
                for (mode in if (round == 1) listOf("brief", "detailed") else listOf("detailed", "brief")) {
                    compose.runOnIdle {
                        vm.selectSensorTrialPreset(preset)
                        vm.changeSensorTrialQuestion(questions.getValue(mode))
                        vm.runSensorTrialForEvaluation(SensorAnswerMode.INDEPENDENT)
                    }
                    compose.waitUntil(240_000) { !vm.uiState.value.sensorTrial.pending }
                    val r = requireNotNull(vm.uiState.value.sensorTrial.result) { vm.uiState.value.sensorTrial.error.orEmpty() }
                    rows.put(JSONObject().put("round", round).put("preset", preset).put("mode", mode)
                        .put("accepted", r.modelAccepted).put("origin", r.origin).put("rejection", r.rejectionReason)
                        .put("rejectedGeneration", r.rejectedGeneration).put("missingActions", JSONArray(r.missingActions))
                        .put("text", r.text).put("searchMs", r.timing.searchMs).put("firstActionMs", r.timing.firstActionMs)
                        .put("generationMs", r.timing.generationMs).put("totalMs", r.timing.totalMs)
                        .put("preparationWaitMs", r.timing.preparationWaitMs).put("backend", r.metrics?.backend)
                        .put("initializationMs", r.metrics?.initializationMs).put("reusedEngine", r.metrics?.reusedEngine)
                        .put("promptBytes", r.metrics?.promptBytes).put("prefillTokens", r.metrics?.prefillTokens)
                        .put("decodeTokens", r.metrics?.decodeTokens).put("decodeTokensPerSecond", r.metrics?.decodeTokensPerSecond)
                        .put("maxDecodeTokens", r.metrics?.maxDecodeTokens).put("outputLimitReached", r.metrics?.outputLimitReached))
                    File(folder, "results.json").writeText(JSONObject().put("simulated", true).put("cases", rows).toString(2))
                }
            }
            assertEquals(rounds * presets.size * 2, rows.length())
            assertTrue("All measured answers must be accepted model answers", (0 until rows.length()).all { rows.getJSONObject(it).getBoolean("accepted") })
        } finally {
            compose.runOnIdle {
                vm.changeSensorTrialQuestion(saved.question)
                com.minyook.sllm2.gas.GasChannel.entries.forEach { vm.changeSensorTrialValue(it, saved.input.text(it)) }
            }
        }
    }

    /** Both paths use the unchanged validator. A copied confirmed verdict is not an independent
     * model risk judgment. All runs, including rejected generations, are written before assertions. */
    @Test fun compareIndependentAndGroundedSnapshots() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runGroundedComparison") == "1")
        assumeTrue("Stop the alarm simulator first", !com.minyook.sllm2.gas.GasAlarmDemoHub.state.value.running)
        assumeTrue("Stop actual AP reception first", com.minyook.sllm2.gas.WifiApHub.state.value.phase !in
            setOf(com.minyook.sllm2.gas.ApPhase.STARTING, com.minyook.sllm2.gas.ApPhase.RUNNING))
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        compose.waitUntil(30_000) { vm.uiState.value.documents.isNotEmpty() }
        assumeTrue("Install EXAONE before measuring", vm.uiState.value.modelStatus.phase == ModelPhase.READY)
        compose.runOnIdle { vm.completeOnboarding(); vm.navigate(AppDestination.SENSOR) }
        compose.waitUntil(120_000) { vm.uiState.value.sensorPreparation.let { !it.pending && it.startedAtMillis > 0 } }
        val saved = vm.uiState.value.sensorTrial
        val presets = args.getString("comparisonPresets")?.split(',') ?: com.minyook.sllm2.data.SensorTrialInput.presets.keys.toList()
        val rounds = args.getString("comparisonRounds")?.toInt() ?: 2
        require(rounds in 1..4 && presets.isNotEmpty() && presets.all { it in com.minyook.sllm2.data.SensorTrialInput.presets })
        val folder = File(compose.activity.filesDir, "validation-grounded-comparison").apply { mkdirs() }
        val rows = JSONArray()
        try {
            for (round in 1..rounds) for (preset in presets) {
                for (mode in if (round % 2 == 1) SensorAnswerMode.entries else SensorAnswerMode.entries.reversed()) {
                    compose.runOnIdle {
                        vm.selectSensorTrialPreset(preset)
                        vm.changeSensorTrialQuestion("현재 측정값에서 어떤 가스가 문제인지 이유를 설명하고, 지금 해야 할 조치를 알려 주세요.")
                        vm.runSensorTrialForEvaluation(mode)
                    }
                    compose.waitUntil(240_000) { !vm.uiState.value.sensorTrial.pending }
                    val r = requireNotNull(vm.uiState.value.sensorTrial.result)
                    assertEquals(mode, r.mode)
                    assertEquals("Benchmark must use the requested snapshot", com.minyook.sllm2.data.SensorTrialInput.presets.getValue(preset).values(),
                        r.assessment.channels.associate { it.criterion.channel to it.value })
                    rows.put(JSONObject().put("round", round).put("preset", preset).put("mode", mode.name)
                        .put("independentJudgment", mode == SensorAnswerMode.INDEPENDENT)
                        .put("accepted", r.modelAccepted).put("origin", r.origin).put("rejection", r.rejectionReason)
                        .put("rawRejected", r.rejectedGeneration).put("text", r.text)
                        .put("snapshotValues", JSONObject(r.assessment.channels.associate { it.criterion.channel.name to (it.value ?: JSONObject.NULL) }))
                        .put("searchMs", r.timing.searchMs).put("firstActionMs", r.timing.firstActionMs)
                        .put("generationMs", r.timing.generationMs).put("totalMs", r.timing.totalMs)
                        .put("backend", r.metrics?.backend).put("reusedEngine", r.metrics?.reusedEngine)
                        .put("initializationMs", r.metrics?.initializationMs).put("prefillTokens", r.metrics?.prefillTokens)
                        .put("decodeTokens", r.metrics?.decodeTokens).put("maxDecodeTokens", r.metrics?.maxDecodeTokens)
                        .put("outputLimitReached", r.metrics?.outputLimitReached))
                    File(folder, "results.json").writeText(JSONObject().put("simulated", true).put("cases", rows)
                        .put("groundedIsIndependentJudgment", false).toString(2))
                }
            }
            assertEquals(rounds * presets.size * 2, rows.length())
            val grounded = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { it.getString("mode") == "GROUNDED" }
            assertTrue("Grounded explanation must pass the original validator; inspect every rejected row", grounded.all { it.getBoolean("accepted") })
        } finally {
            compose.runOnIdle {
                vm.changeSensorTrialQuestion(saved.question)
                com.minyook.sllm2.gas.GasChannel.entries.forEach { vm.changeSensorTrialValue(it, saved.input.text(it)) }
            }
        }
    }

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
