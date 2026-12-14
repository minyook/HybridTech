package com.minyook.sllm2

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.gas.*
import com.minyook.sllm2.model.ModelPhase
import com.minyook.sllm2.ui.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Opt-in: real phone hotspot/service/TCP/VM/PDF test with an on-device synthetic client.
 * It tests the production receiver, not radio transport from a separate physical detector. */
class LocalSensingDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun realReceiverUpdatesLocalWorkAndExplainsSyntheticConcentrations() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runLocalSensing") == "1" && !BuildConfig.SUPERVISOR_APP)
        val label = requireNotNull(args.getString("testWorkTask"))
        val context = compose.activity.applicationContext
        assumeTrue(WifiApHub.state.value.phase !in setOf(ApPhase.RUNNING, ApPhase.STARTING))
        val store = LocalWorkScenario(context)
        val approved = store.read().single { it.task == label }
        assertEquals(WorkStatus.APPROVED, approved.status)
        val names = listOf("gas_risk_history", "gas_work_binding", "gas_work_outbox")
        val backup = names.associateWith { context.getSharedPreferences(it, Context.MODE_PRIVATE).all.toMap() }
        val prior = GasMonitoringHub.state.value
        val running = AtomicBoolean(true)
        val pause = AtomicBoolean(false)
        val values = AtomicReference(doubleArrayOf(20.9, 0.0, 2.0, 0.04, 0.0))
        val pool = Executors.newFixedThreadPool(2)
        var socket: Socket? = null
        val report = JSONObject().put("transport", "on-device client -> actual AP-bound TCP service")
            .put("simulated", true).put("task", label)
        val stages = JSONArray()
        val folder = File(compose.activity.filesDir, "validation-local-work").apply { mkdirs() }
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[FieldGuardViewModel::class.java] }
        fun screenshot(name: String) {
            val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        fun stage(name: String, expected: GasRiskLevel, next: DoubleArray? = null) {
            val start = SystemClock.elapsedRealtime()
            next?.let { values.set(it) }
            compose.waitUntil(20_000) { GasMonitoringHub.state.value.current[DEVICE]?.level == expected }
            stages.put(JSONObject().put("name", name).put("level", expected.name)
                .put("observedDecisionMs", SystemClock.elapsedRealtime() - start))
            screenshot(name)
            File(folder, "results.json").writeText(report.put("stages", stages).toString(2))
        }
        try {
            names.forEach { check(context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()) }
            val orphan = JSONObject().put("key", "previous-server/demo-orphan").put("order", "previous-server")
                .put("eventId", "demo-orphan").put("level", "DANGER").put("summary", "이전 서버 대기 기록 시연")
            check(context.getSharedPreferences("gas_work_outbox", Context.MODE_PRIVATE).edit()
                .putString("queue", JSONArray().put(orphan).toString()).commit())
            GasMonitoringHub.update { GasMonitoringState() }
            val entered = store.advance(approved, "enter", JSONObject().put("acknowledged", true))
            val supporting = store.advance(entered, "start-ai", JSONObject())
            GasMonitoringHub.bind(context, supporting.id, DEVICE)
            compose.runOnIdle { vm.completeOnboarding(); vm.navigate(AppDestination.SENSOR) }
            GasMonitoringService.start(context)
            compose.waitUntil(30_000) { WifiApHub.state.value.phase in setOf(ApPhase.RUNNING, ApPhase.ERROR) }
            val ap = WifiApHub.state.value
            assertEquals(ap.status, ApPhase.RUNNING, ap.phase)
            val client = Socket().apply { connect(InetSocketAddress(ap.host, ap.port), 5000); soTimeout = 8000 }
            socket = client
            val output = client.getOutputStream()
            fun send(frame: JSONObject) = synchronized(output) {
                output.write((frame.toString() + "\n").toByteArray(Charsets.UTF_8)); output.flush()
            }
            val input = client.getInputStream().buffered()
            send(JSONObject().put("type", "hello").put("protocol", 1).put("token", ap.token)
                .put("deviceId", DEVICE).put("name", "휴대폰 센싱 시연").put("test", true).put("intervalMs", 750))
            assertEquals("welcome", WifiMeterProtocol.json(requireNotNull(WifiMeterProtocol.readFrame(input))).getString("type"))
            pool.submit {
                while (running.get()) {
                    val frame = runCatching { WifiMeterProtocol.readFrame(input) }.getOrNull() ?: break
                    val json = WifiMeterProtocol.json(frame)
                    if (json.optString("type") == "ping") send(JSONObject().put("type", "pong").put("id", json.getString("id")))
                }
            }
            val sequence = AtomicLong()
            pool.submit {
                while (running.get()) {
                    if (!pause.get()) {
                        val v = values.get()
                        val sent = runCatching { send(JSONObject().put("type", "reading").put("seq", sequence.getAndIncrement())
                            .put("sampleAgeMs", 0).put("o2Percent", v[0]).put("h2sPpm", v[1]).put("coPpm", v[2])
                            .put("co2Percent", v[3]).put("lelPercent", v[4]).put("status", "ok").put("alarm", "none")) }
                        if (sent.isFailure) break
                    }
                    Thread.sleep(750)
                }
            }
            stage("within", GasRiskLevel.WITHIN)
            stage("warning", GasRiskLevel.WARNING, doubleArrayOf(19.2, 5.0, 20.0, 0.5, 5.0))
            val dangerRequestedAt = System.currentTimeMillis()
            stage("danger", GasRiskLevel.DANGER, doubleArrayOf(17.5, 12.0, 35.0, 1.6, 12.0))
            val notifications = context.getSystemService(android.app.NotificationManager::class.java)
            compose.waitUntil(10_000) { notifications.activeNotifications.any {
                it.postTime >= dangerRequestedAt && it.notification.channelId == "gas_document_risk_v1" &&
                    it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.contains("위험") == true
            } }
            report.put("systemDangerNotification", true)
            compose.waitUntil(20_000) { store.read().single { it.id == supporting.id }.status == WorkStatus.ALARM }
            val archive = JSONArray(context.getSharedPreferences("gas_work_outbox", Context.MODE_PRIVATE).getString("previous_order_archive", "[]"))
            assertTrue(List(archive.length()) { archive.getJSONObject(it) }.any { it.optString("eventId") == "demo-orphan" })
            report.put("obsoleteServerQueueArchived", true)
            if (vm.uiState.value.modelStatus.phase == ModelPhase.READY) {
                val event = requireNotNull(GasMonitoringHub.state.value.eventFor(DEVICE))
                compose.waitUntil(180_000) { vm.uiState.value.sensorExplanation.let { it.eventId == event.id && !it.pending && it.status.isNotBlank() } }
                val explanation = vm.uiState.value.sensorExplanation
                report.put("explanationStatus", explanation.status).put("explanation", explanation.text)
                    .put("explanationMs", explanation.elapsedMillis).put("inference", vm.uiState.value.lastInference?.toString())
                File(folder, "results.json").writeText(report.put("stages", stages).toString(2))
                assertTrue("EXAONE 설명이 표시되어야 합니다: ${explanation.status}", explanation.text.isNotBlank())
            } else report.put("explanationStatus", "model not installed")
            report.put("voiceStatus", GasMonitoringHub.state.value.voiceStatus)
            screenshot("danger-explanation")
            compose.onNodeWithTag("gasAlarmConfirm").performClick()
            stage("recovered", GasRiskLevel.WITHIN, doubleArrayOf(20.9, 0.0, 2.0, 0.04, 0.0))
            assertEquals(WorkStatus.ALARM, store.read().single { it.id == supporting.id }.status)
            pause.set(true)
            stage("stale", GasRiskLevel.UNKNOWN)
            pause.set(false)
            stage("resumed", GasRiskLevel.WITHIN)
            compose.onNodeWithTag("gasEvidence24").performScrollTo().performClick()
            compose.waitUntil(15_000) { vm.uiState.value.destination == AppDestination.SOURCE && vm.uiState.value.selectedSource?.pageNumber == 24 }
            val source = requireNotNull(vm.uiState.value.selectedSource)
            val pdf = hasContentDescription("${source.documentTitle} 24쪽 PDF 원본")
            compose.waitUntil(20_000) { compose.onAllNodes(pdf).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(pdf).assertIsDisplayed()
            screenshot("source-page-24")
            report.put("pdfPage", 24).put("sourceDocument", source.documentId)
            val alarm = store.read().single { it.id == supporting.id }
            val evacuated = store.advance(alarm, "evacuate", JSONObject().put("location", "시연 집결지"))
            assertEquals(WorkStatus.EVACUATED, evacuated.status)
            report.put("workerStatus", evacuated.status.name).put("orderId", evacuated.id).put("passed", true)
            File(folder, "results.json").writeText(report.put("stages", stages).toString(2))
        } finally {
            running.set(false); runCatching { socket?.close() }; pool.shutdownNow()
            GasMonitoringService.stop(context)
            compose.waitUntil(15_000) { WifiApHub.state.value.phase != ApPhase.RUNNING }
            context.getSystemService(android.app.NotificationManager::class.java)
                .cancel(6000 + DEVICE.hashCode().and(0x0fffffff))
            backup.forEach { (name, data) ->
                val edit = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
                data.forEach { (key, value) -> when (value) {
                    is String -> edit.putString(key, value); is Boolean -> edit.putBoolean(key, value)
                    is Int -> edit.putInt(key, value); is Long -> edit.putLong(key, value); is Float -> edit.putFloat(key, value)
                } }
                check(edit.commit())
            }
            GasMonitoringHub.update { prior.copy(current = emptyMap()) }
        }
    }
    private companion object { const val DEVICE = "test-phone-local" }
}
