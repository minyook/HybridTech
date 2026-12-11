package com.minyook.sllm2

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.gas.*
import com.minyook.sllm2.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Rendering/callback fixtures, separate from the physical AP/TTS/two-device acceptance test. */
class GasScenarioUiTest {
    @get:Rule val compose = createComposeRule()
    private fun fixture(): Pair<FieldGuardUiState, GasRiskEvent> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val policy = GasRiskPolicy.fromDocuments(app.assets.open("knowledge/seed_chunks_v1.json").bufferedReader().use { it.readText() },
            app.assets.open("knowledge/gas-monitoring-policy-v1.json").bufferedReader().use { it.readText() })
        val meter = WifiMeterView("test-01","시연 감지기",true,1000,MeterLink.RECEIVING,
            MeterSample(3,0,17.5,12.0,35.0,12.0,true,"none",1.6),System.currentTimeMillis())
        val assessment = policy.evaluate(meter)
        val event = GasRiskEvent("ui-fixture",System.currentTimeMillis(),assessment)
        return FieldGuardUiState(wifiAp = WifiApUiState(phase=ApPhase.RUNNING,selectedDeviceId=meter.deviceId,meters=listOf(meter)),
            gasMonitoring=GasMonitoringState(current=mapOf(meter.deviceId to assessment),events=listOf(event))) to event
    }
    @Test fun riskPanelShowsExactValuesAndLinksToTheActualDocumentPage() {
        val (state, _) = fixture()
        var source: Pair<String,Int>? = null
        val actions=actions().copy(onOpenGasEvidence={ document,page -> source=document to page })
        compose.setContent { FieldGuardTossTheme { WorkspacePage { GasRiskPanel(state,actions) } } }
        compose.onNode(hasText("시연 · 5 단계 · 고위험·비상 대응") and hasAnyAncestor(hasTestTag("gasRiskPanel"))).assertIsDisplayed()
        compose.onNodeWithText("산소 17.5% · 시연 5 단계 · 고위험·비상 대응 · 문서 기준도 이탈").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("gasEvidenceDocument_confined_space_safety_guide_2022").performScrollTo().performClick()
        compose.onNodeWithTag("gasEvidence24").performClick()
        compose.runOnIdle { assertEquals("confined_space_safety_guide_2022" to 24, source) }
    }
    @Test fun acknowledgingAlarmOpensMeterWithoutRecordingEvacuation() {
        val (state,event) = fixture()
        var acknowledged: String?=null;var selected: String?=null;var destination: AppDestination?=null
        val actions=actions().copy(onAcknowledgeGas={acknowledged=it},onSelectMeter={selected=it},onNavigate={destination=it})
        compose.setContent { FieldGuardTossTheme { GasAlarmDialog(state,actions) } }
        compose.onNodeWithText("시연 · 위험 경보").assertIsDisplayed()
        compose.onNodeWithTag("gasAlarmConfirm").performClick()
        compose.runOnIdle {
            assertEquals(event.id,acknowledged)
            assertEquals("test-01",selected)
            assertEquals(AppDestination.SENSOR,destination)
        }
    }
    private fun actions() = FieldGuardActions(
        onNavigate={},onNewChat={},onLoadChat={},onInputChange={},onSubmit={},onPreset={},onDownloadModel={},
        onContextTokens={},onResponseTokens={},onSaveSettings={},onStartAp={},onSelectMeter={},onStopAp={},
        onVoiceClick={},onVoiceLongClick={},
    )
}
