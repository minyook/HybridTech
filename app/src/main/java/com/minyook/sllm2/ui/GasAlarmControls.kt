package com.minyook.sllm2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun GasUrgentBanner(state: FieldGuardUiState, actions: FieldGuardActions) {
    val danger = state.gasAlarms.active.values.maxByOrNull { it.level.stage ?: 0 } ?: return
    Surface(color = MaterialTheme.colorScheme.errorContainer, onClick = { actions.onNavigate(AppDestination.SENSOR) },
        modifier = Modifier.fillMaxWidth().testTag("activeGasAlarmBanner")) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
            Text("${if (danger.simulated) "시연 · " else ""}${danger.level.displayLabel} · 대피 안내", style = MaterialTheme.typography.titleMedium)
            Text("작업을 중단하고 즉시 대피하세요. 알림 확인으로 경보가 해제되지 않습니다.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun GasAlarmDemoControls(state: FieldGuardUiState, actions: FieldGuardActions) {
    val demo = state.alarmDemo
    val alarms = state.gasAlarms
    var showPolicy by remember { mutableStateOf(false) }
    HorizontalDivider()
    Text("알림 시연", style = MaterialTheme.typography.titleMedium)
    Text("시작하면 입력값을 반복 전송해 실제 알림·위젯을 시험해요. 위험·긴급은 사이렌과 음성이 울립니다.", style = MaterialTheme.typography.bodySmall)
    WorkspaceButton(if (demo.running) "시연값 전송" else "알림 시연 시작", actions.onStartAlarmDemo,
        modifier = Modifier.testTag("startGasAlarmDemo"), primary = false)
    if (demo.running) {
        Text("값을 수정하면 ‘시연값 전송’을 눌러 반영하세요. 질문은 시연 중인 최신값을 사용해요.", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = actions.onStopAlarmDemo, modifier = Modifier.testTag("stopGasAlarmDemo")) { Text("알림 시연 종료") }
        demo.current?.let { a ->
            Text("시연 · ${a.level.displayLabel}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("alarmDemoLevel"))
            Text(a.summary, style = MaterialTheme.typography.bodySmall)
            if (a.simulated) Text("문서 기준과 별도로 정한 5단계 시연 설정입니다.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { showPolicy = true }) { Text("5단계 시연 구간 보기") }
            if (showPolicy) AlertDialog(onDismissRequest = { showPolicy = false }, title = { Text("5단계 시연 설정") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(a.demoPolicyText, style = MaterialTheme.typography.bodySmall) } },
                confirmButton = { TextButton(onClick = { showPolicy = false }) { Text("닫기") } })
        }
        if (alarms.recovering.isNotEmpty()) Text("새 측정값의 위험 해소를 확인 중 · 5초 동안 안정되면 경보가 멈춰요.", style = MaterialTheme.typography.bodySmall)
        Text("${alarms.outputStatus} · 경보 시도 ${alarms.cycles}회", style = MaterialTheme.typography.bodySmall)
        val explanation = state.sensorExplanation.takeIf { it.eventId == demo.event?.id }
        if (explanation?.pending == true) SensorPendingStatus(explanation.status, explanation.startedAtMillis)
        else explanation?.result?.let { result ->
            Text(result.notice, style = MaterialTheme.typography.bodySmall)
            MarkdownText(result.text)
            SensorAnswerMeasurements(result)
        }
    } else Text(demo.status, style = MaterialTheme.typography.bodySmall)
    Text("관심은 위젯 표시 · 주의는 알림음 1회 · 위험·긴급은 해소 전 반복. 경보는 모델 응답을 기다리지 않아요.", style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = actions.onAlarmSettings) { Text("앱 알림 설정 열기") }
    HorizontalDivider()
}
