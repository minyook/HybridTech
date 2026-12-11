package com.minyook.sllm2.ui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SensorWorkScenarioTest {
    private fun event(id: String, level: String) = JSONObject().put("eventId",id).put("deviceId","test-01")
        .put("level",level).put("summary","시연 데이터 · 산소 기준 확인 · 24쪽 원문")

    @Test fun eightStagesFlowFromRequestToApprovalMonitoringAlarmEvacuationAndClosure() {
        var order=ScenarioOrder("demo",0,"A현장","맨홀","내부 점검","작업자")
        assertEquals(1,order.events.size)
        order=order.transition(WorkView.SUPERVISOR,"save-inspection",JSONObject().put("inspection",JSONObject()
            .put("checked",JSONArray(scenarioInspectionItems.map { it.first }))))
        assertEquals(WorkStatus.REVIEWING,order.status)
        order=order.transition(WorkView.SUPERVISOR,"approve",JSONObject())
        order=order.transition(WorkView.WORKER,"enter",JSONObject().put("acknowledged",true))
        order=order.transition(WorkView.WORKER,"start-ai",JSONObject())
        order=order.transition(WorkView.WORKER,"sensor-event",event("within","WITHIN"))
        order=order.transition(WorkView.WORKER,"sensor-event",event("warning","WARNING"))
        assertEquals(WorkStatus.SUPPORTING,order.status)
        order=order.transition(WorkView.WORKER,"sensor-event",event("danger","DANGER"))
        assertEquals(WorkStatus.ALARM,order.status)
        assertEquals(order,order.transition(WorkView.WORKER,"sensor-event",event("danger","DANGER")))
        order=order.transition(WorkView.WORKER,"sensor-event",event("recovered","WITHIN"))
        assertEquals("수치 복귀로 재진입을 승인하지 않음",WorkStatus.ALARM,order.status)
        order=order.transition(WorkView.WORKER,"evacuate",JSONObject().put("location","외부 집결지"))
        order=order.transition(WorkView.SUPERVISOR,"close",JSONObject())
        assertEquals(WorkStatus.CLOSED,order.status)
        val late=order.transition(WorkView.WORKER,"sensor-event",event("late","DANGER"))
        assertEquals(WorkStatus.CLOSED,late.status)
        assertEquals("외부 집결지",late.exitLocation)
    }
    @Test fun workerCannotApproveAndSensorEventsCannotBypassApprovalOrConfirmEvacuation() {
        val requested=ScenarioOrder("demo",0,"A","B","점검","작업자")
        assertThrows(IllegalArgumentException::class.java) { requested.transition(WorkView.WORKER,"approve",JSONObject()) }
        assertThrows(IllegalArgumentException::class.java) { requested.transition(WorkView.WORKER,"sensor-event",event("danger","DANGER")) }
        val supporting=requested.copy(status=WorkStatus.SUPPORTING)
        assertThrows(IllegalArgumentException::class.java) { supporting.transition(WorkView.SUPERVISOR,"sensor-event",event("danger","DANGER")) }
        assertThrows(IllegalArgumentException::class.java) { supporting.transition(WorkView.WORKER,"sensor-event",event("invalid","SAFE")) }
        assertThrows(IllegalArgumentException::class.java) { supporting.transition(WorkView.WORKER,"evacuate",JSONObject().put("location","집결지")) }
    }
}
