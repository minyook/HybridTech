package com.minyook.sllm2.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.minyook.sllm2.data.SensorAnswerResult
import com.minyook.sllm2.data.SensorTrialInput
import com.minyook.sllm2.gas.GasChannel
import com.minyook.sllm2.gas.number
import java.util.Locale

@Composable
internal fun SensorTrialPanel(state: FieldGuardUiState, actions: FieldGuardActions) {
    val trial = state.sensorTrial
    val editable = !trial.pending && !state.isAnswering
    WorkspaceCard(Modifier.testTag("sensorTrialPanel")) {
        Text("센싱 상황 시연", style = MaterialTheme.typography.titleLarge)
        Text("임의의 가스값으로 경보와 행동을 질문해요. 기기·서버 연결 없이 문서 검색부터 EXAONE 답변까지 확인할 수 있어요.", style = MaterialTheme.typography.bodyMedium)
        val preparation = state.sensorPreparation
        if (preparation.pending) {
            SensorPendingStatus(preparation.status, preparation.startedAtMillis)
            Text("지금 실행하면 남은 준비 시간도 전체 응답 시간에 포함해요.", style = MaterialTheme.typography.bodySmall)
        } else Text(preparation.status + preparation.elapsedMillis?.let { " · 준비 ${seconds(it)}" }.orEmpty(), style = MaterialTheme.typography.bodySmall)
        preparation.backend?.let { Text("실행 환경 · $it", style = MaterialTheme.typography.bodySmall) }
        if (preparation.fallbackReason.isNotBlank()) Text(preparation.fallbackReason, style = MaterialTheme.typography.bodySmall)
        SensorTrialInput.presets.keys.toList().chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { preset -> TextButton(onClick = { actions.onSensorTrialPreset(preset) }, enabled = editable,
                    modifier = Modifier.weight(1f).testTag("sensorTrialPreset_$preset")) { Text(preset) } }
            }
        }
        GasChannel.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { channel ->
                    OutlinedTextField(value = trial.input.text(channel), onValueChange = { actions.onSensorTrialValue(channel, it) },
                        label = { Text("${channel.label} (${channel.unit})") }, singleLine = true, enabled = editable,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f).testTag("sensorTrial_${channel.name}"))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text("빈칸은 미측정으로 처리해요. ‘시연 주의’는 별도 시연 설정이에요.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = trial.question, onValueChange = actions.onSensorTrialQuestion,
            label = { Text("상황 질문") }, enabled = editable, minLines = 2,
            modifier = Modifier.fillMaxWidth().testTag("sensorTrialQuestion"))
        trial.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        GasAlarmDemoControls(state, actions)
        WorkspaceButton(if (trial.pending) "상황 판단 중" else if (state.alarmDemo.running) "시연 중인 값으로 질문" else "가스값으로 상황 판단", actions.onRunSensorTrial,
            modifier = Modifier.testTag("runSensorTrial"), enabled = editable && state.documents.isNotEmpty())
        if (trial.pending) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            SensorPendingStatus(trial.status, trial.startedAtMillis)
            if (trial.preview.isNotBlank()) MarkdownText(trial.preview)
            TextButton(onClick = actions.onCancelSensorTrial, modifier = Modifier.testTag("cancelSensorTrial")) { Text("생성 취소") }
        } else if (trial.result == null && trial.status.isNotBlank()) Text(trial.status, style = MaterialTheme.typography.bodySmall)
        trial.result?.let { result ->
            Text(result.notice, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("sensorTrialResultNotice"),
                color = if (result.modelAccepted) WorkspaceDesign.Muted else MaterialTheme.colorScheme.error)
            if (!result.modelAccepted) Text("문서 기준 대체 안내", style = MaterialTheme.typography.titleMedium)
            MarkdownText(result.text)
            SensorRejectedGeneration(result)
            if (result.modelAccepted && result.decision?.explanation.isNullOrBlank()) {
                Text("문서 기준 비교", style = MaterialTheme.typography.titleMedium)
                result.assessment.channels.forEach { row -> Text(row.text + " · 기준 " + row.criterion.description(), style = MaterialTheme.typography.bodySmall) }
                Text("판정·행동은 EXAONE 생성, 수치 비교는 문서 기준 검사 결과예요. 상세 이유는 질문에 ‘이유도 설명해줘’를 추가해 확인할 수 있어요.", style = MaterialTheme.typography.bodySmall)
            }
            Text(result.assessment.channels.joinToString(" · ") { row ->
                "${row.criterion.channel.label} ${row.value?.let(::number) ?: "미측정"}${row.criterion.channel.unit}"
            }, style = MaterialTheme.typography.bodySmall)
            SensorAnswerMeasurements(result)
            result.sources.distinctBy { it.chunk.documentId to it.chunk.pageNumber }.forEach { source ->
                TextButton(onClick = { actions.onOpenGasEvidence(source.chunk.documentId, source.chunk.pageNumber) },
                    modifier = Modifier.testTag("sensorTrialSource${source.chunk.pageNumber}")) {
                    Text("${source.chunk.documentTitle} · ${source.chunk.pageNumber}쪽")
                }
            }
        }
        Text("질문만 실행하면 경보를 울리지 않아요. ‘알림 시연 시작’에서 소리·진동·알림을 시험할 수 있고 실제 작업 기록과는 분리됩니다.", style = MaterialTheme.typography.bodySmall)
    }
    if (trial.runs.size > 1) WorkspaceListGroup("이번 실행의 상황별 측정") {
        trial.runs.take(6).forEach { run ->
            ListItem(headlineContent = { Text(if (run.modelAccepted) "${run.decision?.level?.label} · ${run.metrics?.backend ?: "EXAONE"}" else "대체 안내 · SLM 성공 아님") },
                supportingContent = { Text("첫 조치 ${run.timing.firstActionMs?.let(::seconds) ?: "—"} · 완료 ${seconds(run.timing.totalMs)}") })
        }
    }
}

/** Synthetic trial diagnostics stay collapsed and cannot be mistaken for the accepted answer. */
@Composable
internal fun SensorRejectedGeneration(result: SensorAnswerResult) {
    val raw = result.rejectedGeneration ?: return
    var expanded by remember(result) { mutableStateOf(false) }
    if (result.missingActions.isNotEmpty()) Text("생성문에서 확인하지 못한 조치: ${result.missingActions.joinToString(" · ")}",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sensorMissingActions"))
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("sensorRejectedGenerationToggle")) {
        Text(if (expanded) "생성문 검증 상세 닫기" else "생성문 검증 상세 보기")
    }
    if (expanded) {
        Text("검증을 통과하지 못한 모델 원문입니다. 위 문서 기준 대체 안내와 구분해 확인하세요.", style = MaterialTheme.typography.bodySmall)
        SelectionContainer {
            Text(raw, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sensorRejectedGeneration"))
        }
    }
}

@Composable
internal fun SensorPendingStatus(status: String, started: Long) {
    var now by remember(started) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(started) {
        while (true) { kotlinx.coroutines.delay(250); now = SystemClock.elapsedRealtime() }
    }
    Text("$status · ${seconds((now - started).coerceAtLeast(0))}", style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun SensorAnswerMeasurements(result: SensorAnswerResult) {
    Text("문서 검색 ${seconds(result.timing.searchMs)}${if (result.timing.searchCacheHit) " · 근거 재사용" else ""} · 모델 호출 ${result.timing.generationMs?.let(::seconds) ?: "—"}", style = MaterialTheme.typography.bodySmall)
    Text("입력 → 첫 조치 ${result.timing.firstActionMs?.let(::seconds) ?: "—"} · 전체 ${seconds(result.timing.totalMs)}", style = MaterialTheme.typography.bodySmall)
    result.metrics?.let { metrics ->
        Text("실행 전 대기 ${seconds(result.timing.preparationWaitMs)} · 모델 적재 ${seconds(metrics.initializationMs)}", style = MaterialTheme.typography.bodySmall)
        Text("${metrics.backend} · ${metrics.decodeTokens?.let { "${it}토큰" } ?: "출력 토큰 미집계"} · 엔진 첫 청크 ${metrics.firstChunkMs?.let(::seconds) ?: "—"}",
            style = MaterialTheme.typography.bodySmall)
        if (metrics.fallbackReason.isNotBlank()) Text(metrics.fallbackReason, style = MaterialTheme.typography.bodySmall)
    }
}

private fun seconds(ms: Long) = "%.2f초".format(Locale.ROOT, ms / 1000.0)
