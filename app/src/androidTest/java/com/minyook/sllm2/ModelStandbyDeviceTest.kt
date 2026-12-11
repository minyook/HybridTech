package com.minyook.sllm2

import android.os.SystemClock
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.model.ModelPhase
import com.minyook.sllm2.model.ModelStandbyPolicy
import com.minyook.sllm2.ui.AppDestination
import com.minyook.sllm2.ui.FieldGuardViewModel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Opt-in: real model warmup, retained first inference, short resume, then timed release.
 * Never mutates AP/work orders or removes the model/history. */
class ModelStandbyDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun preloadOnModelScreenAndManageBackgroundLifetime() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("runModelStandby") == "1")
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        compose.waitUntil(30_000) { vm.uiState.value.documents.isNotEmpty() }
        assumeTrue(vm.uiState.value.modelStatus.phase == ModelPhase.READY)
        compose.runOnIdle { vm.completeOnboarding(); vm.navigate(AppDestination.MODEL) }
        compose.waitUntil(120_000) { vm.uiState.value.sensorPreparation.ready }
        val initial = vm.uiState.value.sensorPreparation
        val report = JSONObject().put("backend", initial.backend).put("preparationMs", initial.elapsedMillis)
        val path = File(compose.activity.filesDir, "model-standby-validation.json")
        try {
            assertFalse(initial.pending)
            assertNotNull(initial.backend)
            compose.runOnIdle { vm.selectSensorTrialPreset("기준 이내"); vm.runSensorTrial() }
            compose.waitUntil(120_000) { vm.uiState.value.sensorTrial.let { !it.pending && it.result != null } }
            val first = requireNotNull(vm.uiState.value.sensorTrial.result)
            report.put("firstOrigin", first.origin).put("firstText", first.text)
                .put("firstTotalMs", first.timing.totalMs).put("firstGenerationMs", first.timing.generationMs)
                .put("firstActionMs", first.timing.firstActionMs).put("firstMetrics", first.metrics.toString())
            assertTrue("First question should reuse the preloaded engine", first.metrics?.reusedEngine == true)

            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            SystemClock.sleep(2_000)
            assertTrue("Short background must retain the model", vm.uiState.value.sensorPreparation.ready)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.waitUntil(5_000) { vm.uiState.value.sensorPreparation.ready }
            report.put("shortResumeRetained", true)

            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            val deadline = SystemClock.elapsedRealtime() + ModelStandbyPolicy.BACKGROUND_GRACE_MS + 15_000
            while (vm.uiState.value.sensorPreparation.ready && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(500)
            assertFalse("Unused background model should be released", vm.uiState.value.sensorPreparation.ready)
            assertTrue(vm.uiState.value.sensorPreparation.status.contains("60초"))
            report.put("backgroundReleased", true)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.waitUntil(120_000) { vm.uiState.value.sensorPreparation.ready }
            report.put("resumeReprepared", true)
        } finally { path.writeText(report.toString(2)) }
    }
}
