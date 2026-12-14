package com.minyook.sllm2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.minyook.sllm2.data.SensorAnswerResult
import com.minyook.sllm2.data.SensorResponseText
import java.util.Locale

/** Visible content is distinct from diagnostic rejection reasons and model-success accounting. */
@Composable
internal fun SensorResponseContent(result: SensorAnswerResult, actions: FieldGuardActions, sourceTag: String, contentTag: String) {
    var detailsOpen by remember(result) { mutableStateOf(false) }
    Text(if (result.modelAccepted) "문서 기반 상황 안내" else "문서 기준 안내", style = MaterialTheme.typography.bodySmall,
        color = WorkspaceDesign.Muted, modifier = Modifier.testTag("${contentTag}ResultNotice"))
    Text(SensorResponseText.concentrations(result.assessment), style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("${contentTag}Readings"))
    MarkdownText(SensorResponseText.body(result))
    result.evacuationAdvice?.let { advice ->
        MarkdownText("**${advice.title}**\n\n" + advice.steps.mapIndexed { i, step -> "${i + 1}. $step" }.joinToString("\n"))
    }
    val references = result.sources.map { SourceReference(it.chunk.documentId, it.chunk.documentTitle, it.chunk.pageNumber) } +
        (result.assessment.channels.map { it.criterion.evidence } + result.evacuationAdvice?.sources.orEmpty())
            .map { SourceReference(it.documentId, it.title, it.page) }
    SourceReferenceLinks(references, actions.onOpenGasEvidence, sourceTag)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("전체 ${"%.2f초".format(Locale.ROOT, result.timing.totalMs / 1000.0)}${result.metrics?.backend?.let { " · $it" }.orEmpty()}",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 14.dp))
        TextButton(onClick = { detailsOpen = !detailsOpen }, modifier = Modifier.testTag("${contentTag}Details")) {
            Text(if (detailsOpen) "접기" else "자세히")
        }
    }
    if (detailsOpen) {
        result.assessment.channels.forEach { row -> Text(row.text + " · 문서 기준 " + row.criterion.description(), style = MaterialTheme.typography.bodySmall) }
        SensorAnswerMeasurements(result)
    }
}
