package com.minyook.sllm2.data

import org.junit.Assert.*
import org.junit.Test

class SensorUrgentActionsTest {
    @Test fun recognizesBothActionsAndCommonParaphrases() {
        for (action in listOf("작업을 중단하고 대피하세요.", "작업을 중지하고 안전하게 대피하세요.",
            "작업을 멈추고 밖으로 나오세요.", "작업을 멈춘 뒤 밀폐공간을 벗어나세요.",
            "작업을 멈춰 외부로 이동하세요.", "작업을 중단하고 지체 없이 대피하세요.",
            "작업을 중단하고 즉시 대피하세요. 산소 또는 유해가스 기준 이탈입니다."))
            assertTrue(action, SensorUrgentActions.missing(action).isEmpty())
    }

    @Test fun missingStopAndMissingEvacuationAreDistinguished() {
        assertEquals(listOf("작업 중단"), SensorUrgentActions.missing("즉시 대피하세요."))
        assertEquals(listOf("대피"), SensorUrgentActions.missing("작업을 중단하고 감시인에게 보고하세요."))
        assertEquals(listOf("작업 중단", "대피"), SensorUrgentActions.missing("환기하고 경보를 확인하세요."))
    }

    @Test fun denialsCannotSatisfyAnActionByMentioningItsName() {
        for (text in listOf("작업을 중단하지 말고 대피하세요.", "작업을 멈추지 마세요. 밖으로 나오세요.",
            "작업 중단 없이 대피하세요.", "작업을 중단하고 대피하지 마세요.",
            "작업을 멈추고 밖으로 나오지 마세요.", "작업을 멈추고 외부로 이동할 필요가 없습니다.")) {
            assertFalse(text, SensorUrgentActions.missing(text).isEmpty())
        }
        assertEquals(listOf("대피"), SensorUrgentActions.missing("작업을 중단하고 밖으로 나오지 마세요."))
    }

    @Test fun eitherActionIsNotBothActions() {
        assertFalse(SensorUrgentActions.missing("작업을 중단하거나 대피하세요.").isEmpty())
        assertFalse(SensorUrgentActions.missing("작업 중단 또는 대피를 선택하세요.").isEmpty())
    }
}
