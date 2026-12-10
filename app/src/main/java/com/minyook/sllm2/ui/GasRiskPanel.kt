package com.minyook.sllm2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.minyook.sllm2.gas.GasRiskLevel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.os.SystemClock

@Composable
internal fun GasRiskPanel(state: FieldGuardUiState, actions: FieldGuardActions) {
    val monitor = state.gasMonitoring
    val id = state.wifiAp.selectedDeviceId
    val assessment = monitor.current[id]
    val event = monitor.eventFor(id)
    monitor.policyError?.let { WorkspaceNotice(it, warning = true) }
    WorkspaceCard(Modifier.testTag("gasRiskPanel")) {
        Text("센싱 상태와 행동 안내", style = MaterialTheme.typography.titleLarge)
        if (assessment == null) {
            Text("최신 측정 대기 · 현재 위험도를 확인할 수 없어요.")
        } else {
            val label = (if (assessment.simulated) "시연 · " else "") + assessment.level.displayLabel
            if (assessment.urgent) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                Text(label, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.titleMedium)
            } else WorkspaceBadge(label, blue = assessment.level == GasRiskLevel.WITHIN)
            Text("${assessment.deviceName} · ${assessment.deviceId}", style = MaterialTheme.typography.bodySmall)
            Text(assessment.action, style = MaterialTheme.typography.bodyLarge)
            assessment.channels.forEach { channel ->
                Text(channel.text, color = when (channel.level) {
                    GasRiskLevel.DANGER, GasRiskLevel.CRITICAL -> MaterialTheme.colorScheme.error
                    else -> WorkspaceDesign.Ink
                }, style = MaterialTheme.typography.bodyMedium)
                Text("문서 기준 ${channel.criterion.description()}", style = MaterialTheme.typography.bodySmall, color = WorkspaceDesign.Muted)
            }
            assessment.issues.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("측정 ${gasTime(assessment.measuredAtMillis)} · seq ${assessment.sequence ?: "—"}", style = MaterialTheme.typography.bodySmall)
            assessment.channels.map { it.criterion.evidence }.distinctBy { it.documentId to it.page }.forEach { source ->
                TextButton(onClick = { actions.onOpenGasEvidence(source.documentId, source.page) },
                    modifier = Modifier.testTag("gasEvidence${source.page}")) { Text("${source.title} · ${source.page}쪽 열기") }
            }
        }
        if (event != null) {
            Text("최근 상태 변경 ${gasTime(event.atMillis)}", style = MaterialTheme.typography.bodySmall)
            if (!event.acknowledged && event.assessment.level != GasRiskLevel.WITHIN) {
                WorkspaceButton("안내 확인", { actions.onAcknowledgeGas(event.id) },
                    Modifier.testTag("acknowledgeGasEvent"), primary = false)
            }
            val explanation = state.sensorExplanation.takeIf { it.eventId == event.id }
            if (explanation != null) {
                Text("설명 기준은 ${gasTime(event.assessment.measuredAtMillis)}에 기록한 상태입니다.", style = MaterialTheme.typography.bodySmall)
                if (explanation.pending) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    SensorPendingStatus(explanation.status, explanation.startedAtMillis)
                } else Text(explanation.status + (explanation.elapsedMillis?.let { " · %.1f초".format(Locale.ROOT, it / 1000.0) } ?: ""),
                    style = MaterialTheme.typography.bodySmall)
                if (explanation.text.isNotBlank()) MarkdownText(explanation.text)
                explanation.result?.let { result ->
                    SensorAnswerMeasurements(result)
                    result.sources.distinctBy { it.chunk.documentId to it.chunk.pageNumber }.forEach { source ->
                        TextButton(onClick = { actions.onOpenGasEvidence(source.chunk.documentId, source.chunk.pageNumber) }) {
                            Text("검색 근거 · ${source.chunk.documentTitle} ${source.chunk.pageNumber}쪽")
                        }
                    }
                }
            }
            TextButton(onClick = actions.onExplainGas, enabled = !state.isAnswering && !state.sensorTrial.pending && state.sensorExplanation.pending.not()) {
                Text("현재 상황 다시 판단")
            }
        }
        Text(monitor.voiceStatus, style = MaterialTheme.typography.bodySmall)
        Text(monitor.delivery, style = MaterialTheme.typography.bodySmall)
        Text("농도 기준 참고 판정 · 작업 승인과 재진입은 현장 절차에 따라 별도로 확인합니다.",
            style = MaterialTheme.typography.bodySmall, color = WorkspaceDesign.Muted)
    }
    if (monitor.events.isNotEmpty()) WorkspaceListGroup("센싱 상태 변경 기록") {
        monitor.events.take(6).forEach { item ->
            ListItem(headlineContent = { Text("${if (item.assessment.simulated) "시연 · " else ""}${item.assessment.level.label}") },
                supportingContent = { Text("${gasTime(item.atMillis)} · ${item.assessment.deviceName}\n${item.assessment.summary}") })
        }
    }
}

@Composable
internal fun GasAlarmDialog(state: FieldGuardUiState, actions: FieldGuardActions) {
    val event = state.gasMonitoring.events.firstOrNull { it.assessment.urgent && !it.acknowledged } ?: return
    val a = event.assessment
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (a.simulated) "시연 · 위험 경보" else "위험 경보", color = MaterialTheme.colorScheme.error) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${a.deviceName} · ${a.deviceId}")
            Text("경보 기록 ${gasTime(event.atMillis)} · 측정 ${gasTime(a.measuredAtMillis)}", style = MaterialTheme.typography.bodySmall)
            Text(a.summary)
            Text(a.action)
            Text("안내 확인은 대피 완료 기록과 별도입니다.", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton(onClick = {
            actions.onAcknowledgeGas(event.id)
            actions.onSelectMeter(a.deviceId)
            actions.onNavigate(AppDestination.SENSOR)
        }, modifier = Modifier.testTag("gasAlarmConfirm")) { Text("경보 확인 · 측정 화면") } },
    )
}

private fun gasTime(millis: Long) = if (millis > 0) SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date(millis)) else "미수신"
