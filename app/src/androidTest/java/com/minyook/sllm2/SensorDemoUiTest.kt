package com.minyook.sllm2

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.minyook.sllm2.data.SensorTrialInput
import com.minyook.sllm2.data.SensorAnswerResult
import com.minyook.sllm2.data.SensorEvacuationGuide
import com.minyook.sllm2.gas.GasRiskPolicy
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.gas.GasAlarmDemoState
import com.minyook.sllm2.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Rendering/callback fixtures only: these do not start services, make noise or run a model. */
class SensorDemoUiTest {
    @get:Rule val compose = createComposeRule()
    private fun state() = FieldGuardUiState(documents = listOf(DocumentUi("fixture", "시연 문서", 1)))

    @Test fun responseShowsFiveConcentrationsAndOneSourceLinkWithoutDeveloperNotice() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val seed = assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() }
        val policy = GasRiskPolicy.fromDocuments(seed, assets.open("knowledge/gas-monitoring-policy-v1.json").bufferedReader().use { it.readText() })
        val assessment = SensorTrialInput.presets.getValue("긴급").assess(policy, 1000)
        val result = SensorAnswerResult(assessment, "표시하면 안 되는 생성 원문", origin = "rejected",
            notice = "생성 답변 검증 보류", evacuationAdvice = SensorEvacuationGuide.fromDocuments(seed).forAssessment(assessment))
        var opened: Pair<String, Int>? = null
        compose.setContent { FieldGuardTossTheme { WorkspacePage {
            SensorResponseContent(result, actions().copy(onOpenGasEvidence = { document, page -> opened = document to page }), "fixtureSource", "fixture")
        } } }
        compose.onNodeWithTag("fixtureReadings").assertTextEquals("O₂ 20.9% · H₂S 0ppm · CO 220ppm · CO₂ 0.04% · LEL 0%LEL")
        compose.onNodeWithText("생성 답변 검증 보류", substring = true).assertDoesNotExist()
        compose.onNodeWithText("표시하면 안 되는 생성 원문", substring = true).assertDoesNotExist()
        compose.onAllNodesWithTag("fixtureSourceDocument_confined_space_safety_guide_2022").assertCountEquals(1)
        compose.onNodeWithTag("fixtureSourceDocument_confined_space_safety_guide_2022").performScrollTo().performClick()
        compose.onNodeWithTag("fixtureSource44").performClick()
        compose.runOnIdle { assertEquals("confined_space_safety_guide_2022" to 44, opened) }
    }

    @Test fun oneSubmissionReplacesSeparateSendAndQuestionControls() {
        var state by mutableStateOf(state())
        val submitted = mutableListOf<SensorTrialInput>()
        var diagnosticRuns = 0
        val actions = actions().copy(
            onSensorTrialPreset = { preset -> state = state.copy(sensorTrial = state.sensorTrial.copy(input = SensorTrialInput.presets.getValue(preset))) },
            onRunSensorDemo = { submitted += state.sensorTrial.input },
            onRunSensorTrial = { diagnosticRuns++ },
        )
        compose.setContent { FieldGuardTossTheme { WifiApSensorScreen(state, actions) } }
        compose.onNodeWithTag("runSensorDemo").assertIsEnabled()
        compose.onNodeWithTag("runSensorTrial").assertDoesNotExist()
        compose.onNodeWithTag("startWifiAp").assertDoesNotExist()
        compose.onNodeWithTag("sensorTrial_OXYGEN").assertDoesNotExist()
        compose.onNodeWithTag("sensorTrialQuestion").assertDoesNotExist()
        compose.onNodeWithTag("sensorTrialPresetMenu").performScrollTo().performClick()
        compose.onNodeWithTag("sensorTrialPreset_위험").performClick()
        compose.onNodeWithTag("runSensorDemo").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(SensorTrialInput.presets.getValue("위험")), submitted)
            assertEquals(0, diagnosticRuns)
        }
    }

    @Test fun meterConnectionIsAnExplicitSeparateView() {
        compose.setContent { FieldGuardTossTheme { WifiApSensorScreen(state(), actions()) } }
        compose.onNodeWithTag("showMeterConnection").performScrollTo().performClick()
        compose.onNodeWithTag("sensorTrialPanel").assertDoesNotExist()
        compose.onNodeWithTag("startWifiAp").assertExists()
        compose.onNodeWithTag("showSensorDemo").performScrollTo().performClick()
        compose.onNodeWithTag("sensorTrialPanel").assertExists()
        compose.onNodeWithTag("startWifiAp").assertDoesNotExist()
    }

    @Test fun cancellingAnAnswerAndEndingPlaybackRemainDistinct() {
        var cancelled = 0
        var stopped = 0
        val state = state().copy(sensorTrial = SensorTrialUi(pending = true), alarmDemo = GasAlarmDemoState(running = true))
        compose.setContent { FieldGuardTossTheme { WorkspacePage { SensorTrialPanel(state,
            actions().copy(onCancelSensorTrial = { cancelled++ }, onStopAlarmDemo = { stopped++ })) } } }
        compose.onNodeWithTag("runSensorDemo").assertIsNotEnabled()
        compose.onNodeWithTag("cancelSensorTrial").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, cancelled); assertEquals(0, stopped) }
        compose.onNodeWithTag("stopGasAlarmDemo").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, stopped) }
    }

    private fun actions() = FieldGuardActions(
        onNavigate = {}, onNewChat = {}, onLoadChat = {}, onInputChange = {}, onSubmit = {}, onPreset = {},
        onDownloadModel = {}, onContextTokens = {}, onResponseTokens = {}, onSaveSettings = {},
        onStartAp = {}, onSelectMeter = {}, onStopAp = {}, onVoiceClick = {}, onVoiceLongClick = {},
    )
}
