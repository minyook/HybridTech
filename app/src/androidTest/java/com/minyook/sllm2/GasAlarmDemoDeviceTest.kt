package com.minyook.sllm2

import android.app.NotificationManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.gas.*
import com.minyook.sllm2.ui.AppDestination
import com.minyook.sllm2.ui.FieldGuardViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Explicit opt-in: this test produces audible simulator alarms. No AP/model is required.
 * Checks notification/widget wiring and lifecycle; human listening is still required for audibility. */
class GasAlarmDemoDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun fiveStagesNotificationsRecoveryAndWidget() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("runGasAlarmDemo") == "1")
        val context = compose.activity
        assumeTrue("Allow notifications first", NotificationManagerCompat.from(context).areNotificationsEnabled())
        assumeTrue("Stop the actual AP before a synthetic alarm test", WifiApHub.state.value.phase !in setOf(ApPhase.STARTING, ApPhase.RUNNING))
        GasAlarmDemoService.stop(context)
        compose.waitUntil(5_000) { !GasAlarmDemoHub.state.value.running }
        val vm = compose.runOnIdle { ViewModelProvider(context)[FieldGuardViewModel::class.java] }
        compose.runOnIdle { vm.completeOnboarding(); vm.navigate(AppDestination.SENSOR) }
        compose.waitUntil(30_000) { vm.uiState.value.documents.isNotEmpty() }
        val saved = GasReadingStore.current(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val rows = JSONArray()
        try {
            for ((preset, expected) in listOf("기준 이내" to 1, "관심" to 2, "시연 주의" to 3, "위험" to 4, "긴급" to 5)) {
                compose.onNodeWithTag("sensorTrialPresetMenu").performScrollTo().performClick()
                compose.onNodeWithTag("sensorTrialPreset_$preset").performClick()
                compose.onNodeWithTag("runSensorDemo").performScrollTo().performClick()
                compose.waitUntil(15_000) { GasAlarmDemoHub.state.value.current?.level?.stage == expected }
                if (expected >= 4) compose.waitUntil(5_000) { GasAlarmHub.state.value.active.values.any { it.level.stage == expected } }
                val widgetText = compose.runOnIdle {
                    val view = GasWidgetProvider.views(context).apply(context, FrameLayout(context))
                    assertEquals("0.04%", view.findViewById<TextView>(R.id.widget_co2).text.toString())
                    view.findViewById<TextView>(R.id.widget_risk).text.toString()
                }
                assertTrue(widgetText, widgetText.contains("$expected 단계"))
                assertTrue(widgetText, widgetText.contains(GasRiskLevel.entries.single { it.stage == expected }.label))
                val notifications = manager.activeNotifications.filter { it.notification.channelId in setOf(GasAlarmAnnouncer.CAUTION, GasAlarmAnnouncer.DANGER, GasAlarmAnnouncer.INFO) }
                if (expected <= 2) assertTrue(notifications.isEmpty())
                if (expected == 3) compose.waitUntil(5_000) { manager.activeNotifications.any { it.notification.channelId == GasAlarmAnnouncer.CAUTION } }
                if (expected >= 4) {
                    compose.waitUntil(8_000) { GasAlarmHub.state.value.active.isNotEmpty() && GasAlarmHub.state.value.cycles > 0 }
                    assertTrue(manager.activeNotifications.any { it.notification.channelId == GasAlarmAnnouncer.DANGER })
                }
                rows.put(JSONObject().put("preset", preset).put("stage", expected).put("widget", widgetText)
                    .put("cycles", GasAlarmHub.state.value.cycles).put("output", GasAlarmHub.state.value.outputStatus))
                compose.waitUntil(240_000) { !vm.uiState.value.sensorTrial.pending }
                assertEquals(expected, vm.uiState.value.sensorTrial.result?.assessment?.level?.stage)
            }
            val cycles = GasAlarmHub.state.value.cycles
            compose.waitUntil(15_000) { GasAlarmHub.state.value.cycles > cycles }
            compose.runOnIdle { vm.selectSensorTrialPreset("미측정 포함"); vm.runSensorDemo() }
            compose.waitUntil(5_000) { GasAlarmDemoHub.state.value.current?.level == GasRiskLevel.UNKNOWN }
            assertTrue(GasAlarmHub.state.value.active.isNotEmpty())
            compose.waitUntil(240_000) { !vm.uiState.value.sensorTrial.pending }
            compose.runOnIdle { vm.selectSensorTrialPreset("기준 이내"); vm.runSensorDemo() }
            compose.waitUntil(10_000) { GasAlarmHub.state.value.active.isEmpty() }
            assertEquals(saved, GasReadingStore.current(context))
            compose.waitUntil(5_000) { manager.activeNotifications.none { it.notification.channelId == GasAlarmAnnouncer.DANGER } }
        } finally {
            File(context.filesDir, "gas-alarm-demo-validation.json").writeText(JSONObject().put("simulated", true).put("cases", rows).toString(2))
            GasAlarmDemoService.stop(context)
        }
    }
}
