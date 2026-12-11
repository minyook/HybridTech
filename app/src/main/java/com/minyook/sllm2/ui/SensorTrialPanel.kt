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
import java.util.Locale

/** A single submission applies the values to alarm playback and asks about that snapshot. */
@Composable
internal fun SensorTrialPanel(state: FieldGuardUiState, actions: FieldGuardActions) {
    val trial = state.sensorTrial
    val editable = !trial.pending && !state.isAnswering
    var presetsOpen by remember { mutableStateOf(false) }
    var editingValues by remember { mutableStateOf(false) }
    var editingQuestion by remember { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }
    val selectedPreset = SensorTrialInput.presets.entries.firstOrNull { it.value == trial.input }?.key ?: "직접 입력"
    WorkspaceCard(Modifier.testTag("sensorTrialPanel")) {
        Text("센싱 시연", style = MaterialTheme.typography.titleLarge)
        Text("값을 선택하면 경보와 대응 안내를 한 번에 확인할 수 있어요.", style = MaterialTheme.typography.bodyMedium)
        Box {
            OutlinedButton(onClick = { presetsOpen = true }, enabled = editable,
                modifier = Modifier.fillMaxWidth().testTag("sensorTrialPresetMenu")) {
                Text("$selectedPreset  ▾", style = MaterialTheme.typography.titleMedium)
            }
            DropdownMenu(expanded = presetsOpen, onDismissRequest = { presetsOpen = false }) {
                SensorTrialInput.presets.keys.forEach { preset -> DropdownMenuItem(
                    text = { Text(preset) }, modifier = Modifier.testTag("sensorTrialPreset_$preset"),
                    onClick = { actions.onSensorTrialPreset(preset); presetsOpen = false }) }
            }
        }
        SensorTrialValues(trial.input)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { editingValues = !editingValues }, enabled = editable,
                modifier = Modifier.testTag("sensorTrialEditValues")) { Text(if (editingValues) "입력 접기" else "값 수정") }
            TextButton(onClick = { editingQuestion = !editingQuestion }, enabled = editable,
                modifier = Modifier.testTag("sensorTrialEditQuestion")) { Text(if (editingQuestion) "질문 접기" else "질문 수정") }
        }
        if (editingValues) SensorTrialValueEditor(trial, actions)
        if (editingQuestion) OutlinedTextField(value = trial.question, onValueChange = actions.onSensorTrialQuestion,
            label = { Text("상황 질문") }, enabled = editable, minLines = 2,
            modifier = Modifier.fillMaxWidth().testTag("sensorTrialQuestion"))
        GasAlarmDemoControls(state, actions)
        trial.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sensorTrialError")) }
        WorkspaceButton(if (trial.pending) "상황 확인 중" else if (state.alarmDemo.running) "적용하고 다시 판단" else "시연 시작",
            actions.onRunSensorDemo, modifier = Modifier.testTag("runSensorDemo"),
            enabled = editable && state.documents.isNotEmpty())
        Text("모의 데이터 · 위험·긴급에서는 소리와 진동이 울립니다.",
            style = MaterialTheme.typography.bodySmall, color = WorkspaceDesign.Muted)
    }
    if (trial.pending || trial.result != null || trial.status.isNotBlank()) WorkspaceCard(Modifier.testTag("sensorTrialAnswer")) {
        Text("대응 안내", style = MaterialTheme.typography.titleMedium)
        if (trial.pending) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            SensorPendingStatus(trial.status, trial.startedAtMillis)
            if (trial.preview.isNotBlank()) MarkdownText(trial.preview)
            TextButton(onClick = actions.onCancelSensorTrial, modifier = Modifier.testTag("cancelSensorTrial")) { Text("답변 생성 취소") }
        } else if (trial.result == null) Text(trial.status, style = MaterialTheme.typography.bodySmall)
        trial.result?.let { result -> SensorTrialAnswer(result, actions) }
    }
    TextButton(onClick = { diagnosticsOpen = !diagnosticsOpen }, modifier = Modifier.testTag("sensorTrialDiagnostics")) {
        Text(if (diagnosticsOpen) "시연 설정·진단 접기" else "시연 설정·진단")
    }
    if (diagnosticsOpen) WorkspaceCard {
        val preparation = state.sensorPreparation
        Text("실행 환경", style = MaterialTheme.typography.titleMedium)
        if (preparation.pending) SensorPendingStatus(preparation.status, preparation.startedAtMillis)
        else Text(preparation.status + preparation.elapsedMillis?.let { " · 준비 ${seconds(it)}" }.orEmpty(), style = MaterialTheme.typography.bodySmall)
        preparation.backend?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (preparation.fallbackReason.isNotBlank()) Text(preparation.fallbackReason, style = MaterialTheme.typography.bodySmall)
        GasAlarmDiagnostics(state, actions)
        TextButton(onClick = actions.onRunSensorTrial, enabled = editable && state.documents.isNotEmpty(),
            modifier = Modifier.testTag("runSensorTrial")) { Text("값 전송 없이 답변만 검사") }
        if (trial.runs.size > 1) {
            Text("최근 실행", style = MaterialTheme.typography.titleMedium)
            trial.runs.take(6).forEach { run -> Text(
                "${if (run.modelAccepted) run.decision?.level?.label else "대체 안내"} · 첫 조치 ${run.timing.firstActionMs?.let(::seconds) ?: "—"} · 완료 ${seconds(run.timing.totalMs)}",
                style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun SensorTrialValues(input: SensorTrialInput) {
    GasChannel.entries.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { channel -> Column(Modifier.weight(1f)) {
                Text(channel.label, style = MaterialTheme.typography.bodySmall, color = WorkspaceDesign.Muted)
                Text(input.text(channel).trim().takeIf { it.isNotBlank() }?.let { "$it${channel.unit}" } ?: "미측정",
                    style = MaterialTheme.typography.titleMedium)
            } }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun SensorTrialValueEditor(trial: SensorTrialUi, actions: FieldGuardActions) {
    GasChannel.entries.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { channel ->
                OutlinedTextField(value = trial.input.text(channel), onValueChange = { actions.onSensorTrialValue(channel, it) },
                    label = { Text("${channel.label} (${channel.unit})") }, singleLine = true, enabled = !trial.pending,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f).testTag("sensorTrial_${channel.name}"))
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    Text("빈칸은 미측정으로 처리해요.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SensorTrialAnswer(result: SensorAnswerResult, actions: FieldGuardActions) {
    var detailsOpen by remember(result) { mutableStateOf(false) }
    Text(result.notice, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("sensorTrialResultNotice"),
        color = if (result.modelAccepted) WorkspaceDesign.Muted else MaterialTheme.colorScheme.error)
    if (!result.modelAccepted) Text("문서 기준 대체 안내", style = MaterialTheme.typography.titleMedium)
    MarkdownText(result.text)
    Text("전체 ${seconds(result.timing.totalMs)}${result.metrics?.backend?.let { " · $it" }.orEmpty()}", style = MaterialTheme.typography.bodySmall)
    result.sources.distinctBy { it.chunk.documentId to it.chunk.pageNumber }.forEach { source ->
        TextButton(onClick = { actions.onOpenGasEvidence(source.chunk.documentId, source.chunk.pageNumber) },
            modifier = Modifier.testTag("sensorTrialSource${source.chunk.pageNumber}")) {
            Text("${source.chunk.documentTitle} · ${source.chunk.pageNumber}쪽")
        }
    }
    TextButton(onClick = { detailsOpen = !detailsOpen }, modifier = Modifier.testTag("sensorTrialDetails")) {
        Text(if (detailsOpen) "근거·실행 상세 접기" else "근거·실행 상세")
    }
    if (detailsOpen) {
        result.assessment.channels.forEach { row -> Text(row.text + " · 문서 기준 " + row.criterion.description(), style = MaterialTheme.typography.bodySmall) }
        SensorAnswerMeasurements(result)
        SensorRejectedGeneration(result)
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
