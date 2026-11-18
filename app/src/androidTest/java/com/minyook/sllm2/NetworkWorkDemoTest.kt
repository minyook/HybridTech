package com.minyook.sllm2

import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.ui.NetworkWorkScenario
import com.minyook.sllm2.ui.WorkServerError
import com.minyook.sllm2.ui.WorkSessionRequired
import com.minyook.sllm2.ui.WorkStatus
import com.minyook.sllm2.ui.WorkView
import com.minyook.sllm2.ui.scenarioInspectionItems
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant

/** Uses isolated test records. Run only against a dedicated demo database. */
class NetworkWorkDemoTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args get() = InstrumentationRegistry.getArguments()
    private val context get() = instrumentation.targetContext
    private val label get() = requireNotNull(args.getString("workDemoLabel"))

    @Test fun workerRegistersRequest() {
        val worker = store(WorkView.WORKER)
        val request = worker.create("시연 작업자", "시험 현장", "시험 위치", label)
        assertEquals(WorkStatus.REQUESTED, request.status)
        assertTrue(runCatching { worker.advance(request, "approve", JSONObject()) }.exceptionOrNull() is WorkServerError)
    }

    @Test fun supervisorApprovesRequestFromWorkerDevice() {
        val supervisor = store(WorkView.SUPERVISOR)
        supervisor.lock()
        assertTrue(runCatching { supervisor.read() }.exceptionOrNull() is WorkSessionRequired)
        supervisor.authenticate(requireNotNull(args.getString("workDemoCode")))
        val request = supervisor.read().single { it.task == label }
        val inspection = JSONObject()
            .put("checked", JSONArray(scenarioInspectionItems.map { it.first }))
            .put("gas", JSONObject().put("o2", 20.9).put("co", 0).put("co2", 0.04).put("h2s", 0))
            .put("device", "격리 DB의 합성 측정값")
            .put("measuredAt", Instant.now().minusSeconds(300).toString())
            .put("validUntil", Instant.now().plusSeconds(3600).toString())
            .put("watcher", "시연 감시인").put("contact", "시연 연락 수단").put("note", "계측 테스트")
        val review = supervisor.advance(request, "save-inspection", JSONObject().put("inspection", inspection))
        assertEquals(WorkStatus.APPROVED, supervisor.advance(review, "approve", JSONObject()).status)
    }

    @Test fun workerReceivesApprovalAndRecordsEntry() {
        val worker = store(WorkView.WORKER)
        val approved = worker.read().single { it.task == label }
        assertEquals(WorkStatus.APPROVED, approved.status)
        val entered = worker.advance(approved, "enter", JSONObject().put("acknowledged", true))
        assertEquals(WorkStatus.ENTERED, entered.status)
    }

    private fun store(role: WorkView): NetworkWorkScenario {
        assumeTrue(!args.getString("workDemoLabel").isNullOrBlank())
        assumeTrue(BuildConfig.WORK_SERVER_URL.isNotBlank())
        assumeTrue(BuildConfig.SUPERVISOR_APP == (role == WorkView.SUPERVISOR))
        return NetworkWorkScenario(context, BuildConfig.WORK_SERVER_URL, role)
    }
}
