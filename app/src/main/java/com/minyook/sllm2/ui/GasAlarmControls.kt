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
    if (!demo.running) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("시연 중 · ${demo.current?.level?.displayLabel ?: "값 적용 중"}",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag("alarmDemoLevel"))
        TextButton(onClick = actions.onStopAlarmDemo, modifier = Modifier.testTag("stopGasAlarmDemo")) { Text("시연 종료") }
    }
    if (alarms.recovering.isNotEmpty()) Text("위험 해소 확인 중 · 5초간 새 비위험 값을 확인해요.", style = MaterialTheme.typography.bodySmall)
    if (alarms.active.isNotEmpty() && alarms.outputStatus.contains("알림 차단")) {
        Text("위험 알림이 꺼져 있어요. 알림 설정을 확인해 주세요.", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = actions.onAlarmSettings) { Text("알림 설정") }
    }
}

@Composable
internal fun GasAlarmDiagnostics(state: FieldGuardUiState, actions: FieldGuardActions) {
    val demo = state.alarmDemo
    val alarms = state.gasAlarms
    var showPolicy by remember { mutableStateOf(false) }
    if (demo.running) {
        demo.current?.let { a ->
            if (a.simulated) Text("문서 기준과 별도로 정한 5단계 시연 설정입니다.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { showPolicy = true }) { Text("5단계 시연 구간 보기") }
            if (showPolicy) AlertDialog(onDismissRequest = { showPolicy = false }, title = { Text("5단계 시연 설정") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(a.demoPolicyText, style = MaterialTheme.typography.bodySmall) } },
                confirmButton = { TextButton(onClick = { showPolicy = false }) { Text("닫기") } })
        }
        Text("${alarms.outputStatus} · 경보 시도 ${alarms.cycles}회", style = MaterialTheme.typography.bodySmall)
    } else Text(demo.status, style = MaterialTheme.typography.bodySmall)
    Text("2단계는 위젯 표시 · 3단계는 알림음 · 4·5단계는 상단 알림과 위젯·반복 경보. 모델 응답을 기다리지 않아요.", style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = actions.onAlarmSettings) { Text("앱 알림 설정 열기") }
}
