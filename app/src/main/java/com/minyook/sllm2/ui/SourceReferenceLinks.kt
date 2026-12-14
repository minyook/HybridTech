package com.minyook.sllm2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class SourceReference(val documentId: String, val title: String, val page: Int)

/** Same lightweight source link used in the chat footer and sensor answers. */
@Composable
internal fun WorkspaceSourceLink(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(vertical = 8.dp)) {
        WorkspaceIcon(WorkspaceSymbol.BOOK, Modifier.size(15.dp), WorkspaceDesign.Blue)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 13.sp, color = WorkspaceDesign.Blue)
    }
}

/** One link per document; additional actual pages remain reachable in a small menu. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SourceReferenceLinks(references: List<SourceReference>, onOpen: (String, Int) -> Unit, tagPrefix: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        references.distinctBy { it.documentId to it.page }.groupBy { it.documentId }.forEach { (document, refs) ->
            val pages = refs.sortedBy { it.page }
            val title = when (document) {
                "confined_space_safety_guide_2022" -> "안전작업 가이드"
                "confined_space_checklist_2026" -> "자율점검표"
                else -> refs.first().title
            }
            var expanded by remember(document) { mutableStateOf(false) }
            Box {
                WorkspaceSourceLink(if (pages.size == 1) "$title · ${pages.single().page}쪽" else "$title · ${pages.size}곳",
                    onClick = { if (pages.size == 1) onOpen(document, pages.single().page) else expanded = true },
                    modifier = Modifier.testTag(if (pages.size == 1) "$tagPrefix${pages.single().page}" else "${tagPrefix}Document_$document")
                        .semantics { contentDescription = "${refs.first().title} ${pages.joinToString { "${it.page}쪽" }} 원문 보기" })
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    pages.forEach { page -> DropdownMenuItem(text = { Text("$title · ${page.page}쪽") },
                        modifier = Modifier.testTag("$tagPrefix${page.page}"), onClick = {
                            expanded = false
                            onOpen(document, page.page)
                        }) }
                }
            }
        }
    }
}
