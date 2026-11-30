package com.battlesbudz.jarvis.v2.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.battlesbudz.jarvis.v2.memory.*
import kotlinx.coroutines.launch

@Composable
internal fun MemoryArticle(
    page: MemoryWikiPage,
    index: MemoryWikiIndex?,
    allRecords: List<MemoryRecord>,
    onBack: () -> Unit,
    onOpenPage: (String) -> Unit,
    onOpenRecord: (MemoryRecord) -> Unit,
    highlightedId: String?,
) {
    var tab by rememberSaveable(page.id) { mutableStateOf(0) }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val topicPages = index?.pages.orEmpty().filter { it.id.startsWith("topic:") && it.category == page.category }
    LaunchedEffect(page.id, highlightedId) {
        highlightedId?.let { id -> page.records.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { fact ->
            val offset = if (page.id.startsWith("category:")) 3 + topicPages.size else 2
            state.scrollToItem(fact + offset)
        } }
    }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 16.dp).testTag("memory_article_back")) { Text("${page.category.title}  /  ${page.title}") }
        Text(page.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 16.dp))
        Text("${page.records.size} ${if (page.records.size == 1) "fait approuvé" else "faits approuvés"}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        TabRow(tab, modifier = Modifier.padding(horizontal = 16.dp)) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Article") }, modifier = Modifier.testTag("memory_article_tab"))
            Tab(tab == 1, { tab = 1 }, text = { Text("Sources") }, modifier = Modifier.testTag("memory_sources_tab"))
            Tab(tab == 2, { tab = 2 }, text = { Text("Historique") }, modifier = Modifier.testTag("memory_history_article_tab"))
        }
        when (tab) {
            0 -> LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("Sommaire", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { scope.launch { state.animateScrollToItem(if (page.id.startsWith("category:")) 3 + topicPages.size else 2) } }, modifier = Modifier.testTag("memory_article_contents_facts")) { Text("Faits") }
                        if (topicPages.isNotEmpty() && page.id.startsWith("category:")) TextButton(onClick = { scope.launch { state.animateScrollToItem(2) } }, modifier = Modifier.testTag("memory_article_contents_topics")) { Text("Sujets") }
                    }
                }
                if (page.id.startsWith("category:") && topicPages.isNotEmpty()) {
                    item { Text("Sujets", style = MaterialTheme.typography.titleMedium) }
                    items(topicPages, key = { it.id }) { topic -> TextButton(onClick = { onOpenPage(topic.id) }, modifier = Modifier.fillMaxWidth().testTag("memory_topic_row_${topic.id}")) { Text(topic.title, Modifier.weight(1f)); Text("${topic.records.size}") } }
                }
                item { Text("Faits approuvés", style = MaterialTheme.typography.titleMedium) }
                if (page.records.isEmpty()) item { Text("Aucun fait approuvé sur cette page pour le moment.") }
                items(page.records, key = { it.id }) { record -> ArticleFactCard(record, highlighted = record.id == highlightedId, onClick = { onOpenRecord(record) }) }
                if (page.linkedPageIds.isNotEmpty()) { item { Text("Pages liées", style = MaterialTheme.typography.titleMedium) }; items(page.linkedPageIds, key = { "link:$it" }) { id -> index?.pages?.firstOrNull { it.id == id }?.let { linked -> TextButton(onClick = { onOpenPage(id) }) { Text(linked.title) } } } }
                if (page.backlinkPageIds.isNotEmpty()) { item { Text("Liens entrants", style = MaterialTheme.typography.titleMedium) }; items(page.backlinkPageIds, key = { "back:$it" }) { id -> index?.pages?.firstOrNull { it.id == id }?.let { backlink -> TextButton(onClick = { onOpenPage(id) }) { Text(backlink.title) } } } }
            }
            1 -> SourceList(page.records)
            else -> LineageList(page.records, allRecords, onOpenRecord)
        }
    }
}

@Composable private fun ArticleFactCard(record: MemoryRecord, highlighted: Boolean, onClick: () -> Unit) = Card(Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("memory_article_fact_${record.id}"), colors = CardDefaults.cardColors(containerColor = if (highlighted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant)) { Column(Modifier.padding(14.dp)) { Text(record.content); Text("${record.placement().first.title} · ${record.placement().second}", style = MaterialTheme.typography.labelSmall); Text("Source · ${record.source.sourceLabel()}", style = MaterialTheme.typography.labelSmall) } }

@Composable private fun SourceList(rows: List<MemoryRecord>) = LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { if (rows.isEmpty()) item { Text("Aucune source approuvée sur cette page.") }; items(rows, key = { it.id }) { record -> Card(Modifier.fillMaxWidth().testTag("memory_source_${record.id}")) { Column(Modifier.padding(14.dp)) { Text(record.content, style = MaterialTheme.typography.bodyMedium); Text("Enregistré depuis ${record.source.sourceLabel()} · ${dateLabel(record.source.createdAtMs)}", style = MaterialTheme.typography.labelSmall); if (record.source.provenance.isEmpty()) Text("Aucune information de provenance supplémentaire n’a été enregistrée.", style = MaterialTheme.typography.labelSmall) else record.source.provenance.forEach { source -> Text("${source.label ?: source.kind} · ${source.id}", style = MaterialTheme.typography.labelSmall) } } } } }

@Composable private fun LineageList(rows: List<MemoryRecord>, all: List<MemoryRecord>, onOpen: (MemoryRecord) -> Unit) {
    val lineage = remember(rows, all) {
        val ids = linkedSetOf<String>()
        fun addBranch(id: String) {
            if (!ids.add(id)) return
            all.firstOrNull { it.id == id }?.correctsMemoryId?.let(::addBranch)
            all.filter { it.correctsMemoryId == id }.forEach { addBranch(it.id) }
        }
        rows.forEach { addBranch(it.id) }
        all.filter { it.id in ids }.sortedBy { it.createdAtMs }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (lineage.isEmpty()) item { Text("Aucun historique sur cette page.") }
        items(lineage, key = { it.id }) { record -> Card(Modifier.fillMaxWidth().clickable { onOpen(record) }.testTag("memory_history_${record.id}")) { Column(Modifier.padding(14.dp)) {
            Text(record.content); Text("${record.reviewStatus.name.lowercase().let { when (it) { "approved" -> "Approuvé"; "pending" -> "En attente"; "rejected" -> "Refusé"; "superseded" -> "Remplacé"; else -> it.replaceFirstChar { ch -> ch.titlecase() } } }} · ${dateLabel(record.updatedAtMs)}", style = MaterialTheme.typography.labelSmall)
            if (record.correctsMemoryId != null) Text("Correction d’un fait enregistré précédemment", style = MaterialTheme.typography.labelSmall)
        } } }
    }
}

@Composable
internal fun MemoryDetail(record: MemoryRecord, allRecords: List<MemoryRecord>, onBack: () -> Unit, onCorrect: (MemoryRecord) -> Unit, onOrganize: (MemoryRecord) -> Unit, onDelete: (MemoryRecord) -> Unit) {
    val placement = record.placement()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { TextButton(onClick = onBack, modifier = Modifier.testTag("memory_detail_back")) { Text("Retour à la mémoire") } }
        item { Text("Détail de la mémoire", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("memory_detail_${record.id}")) }
        item { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { Text(record.content, style = MaterialTheme.typography.bodyLarge); Text("${record.reviewStatus.name.lowercase().let { when (it) { "approved" -> "Approuvé"; "pending" -> "En attente"; "rejected" -> "Refusé"; "superseded" -> "Remplacé"; else -> it.replaceFirstChar { ch -> ch.titlecase() } } }}, ${placement.first.title} · ${placement.second}", style = MaterialTheme.typography.labelSmall) } } }
        item { Text("Source", style = MaterialTheme.typography.titleMedium) }
        item { Text("Enregistré depuis ${record.source.sourceLabel()} le ${dateLabel(record.source.createdAtMs)}") }
        if (record.source.provenance.isNotEmpty()) item { record.source.provenance.forEach { source -> Text("${source.label ?: source.kind} · ${source.id}", style = MaterialTheme.typography.bodySmall) } }
        item { Text("Historique", style = MaterialTheme.typography.titleMedium) }
        item { Text("Créé le ${dateLabel(record.createdAtMs)} · mis à jour le ${dateLabel(record.updatedAtMs)}", style = MaterialTheme.typography.bodySmall); if (record.correctsMemoryId != null) Text("Il s’agit d’une correction d’un fait enregistré précédemment.", style = MaterialTheme.typography.bodySmall); if (allRecords.any { it.correctsMemoryId == record.id }) Text("Ce fait a été corrigé ultérieurement dans l’historique de la mémoire.", style = MaterialTheme.typography.bodySmall) }
        item { DetailActions(record, onCorrect, onOrganize, onDelete) }
    }
}

@Composable private fun DetailActions(record: MemoryRecord, onCorrect: (MemoryRecord) -> Unit, onOrganize: (MemoryRecord) -> Unit, onDelete: (MemoryRecord) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { if (record.reviewStatus == MemoryReviewStatus.APPROVED) TextButton(onClick = { onCorrect(record) }, modifier = Modifier.testTag("memory_correct")) { Text("Corriger") }; if (record.reviewStatus in setOf(MemoryReviewStatus.PENDING, MemoryReviewStatus.APPROVED)) TextButton(onClick = { onOrganize(record) }, modifier = Modifier.testTag("memory_organize")) { Text("Organiser") }; TextButton(onClick = { onDelete(record) }, modifier = Modifier.testTag("memory_delete")) { Text("Supprimer") } }

@Composable
internal fun HistoryList(rows: List<MemoryRecord>, busy: Boolean, onCorrect: (MemoryRecord) -> Unit, onOrganize: (MemoryRecord) -> Unit, onDelete: (MemoryRecord) -> Unit, onOpen: (MemoryRecord) -> Unit, onEraseAll: () -> Unit) = LedgerList(rows.sortedByDescending { it.updatedAtMs }, "Aucun historique de mémoire pour le moment.", busy, onCorrect, onOrganize, onDelete, onOpen, onEraseAll = onEraseAll)

@Composable
private fun LedgerList(
    rows: List<MemoryRecord>, empty: String, busy: Boolean,
    onCorrect: (MemoryRecord) -> Unit, onOrganize: (MemoryRecord) -> Unit,
    onDelete: (MemoryRecord) -> Unit, onOpen: (MemoryRecord) -> Unit,
    onEraseAll: () -> Unit = {},
) = LazyColumn(
    modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    if (rows.isEmpty()) item { Text(empty) }
    else item {
        TextButton(onClick = onEraseAll, enabled = !busy, modifier = Modifier.testTag("memory_erase_all")) {
            Text("Effacer toute la mémoire")
        }
    }
    items(rows, key = { it.id }) { record ->
        Card(Modifier.fillMaxWidth().clickable { onOpen(record) }) {
            Column(Modifier.padding(14.dp)) {
                Text(record.content)
                val placement = record.placement()
                Text("${record.reviewStatus.name.lowercase().let { when (it) { "approved" -> "Approuvé"; "pending" -> "En attente"; "rejected" -> "Refusé"; "superseded" -> "Remplacé"; else -> it.replaceFirstChar { ch -> ch.titlecase() } } }} · ${placement.first.title} · ${placement.second}", style = MaterialTheme.typography.labelSmall)
                Text("Enregistré depuis ${record.source.sourceLabel()} · ${dateLabel(record.source.createdAtMs)}", style = MaterialTheme.typography.labelSmall)
                if (record.reviewStatus == MemoryReviewStatus.APPROVED)
                    TextButton(onClick = { onCorrect(record) }, enabled = !busy, modifier = Modifier.testTag("memory_correct")) { Text("Corriger") }
                if (record.reviewStatus in setOf(MemoryReviewStatus.PENDING, MemoryReviewStatus.APPROVED))
                    TextButton(onClick = { onOrganize(record) }, enabled = !busy, modifier = Modifier.testTag("memory_organize")) { Text("Organiser") }
                TextButton(onClick = { onDelete(record) }, enabled = !busy, modifier = Modifier.testTag("memory_delete")) { Text("Supprimer") }
            }
        }
    }
}

private fun MemorySource.sourceLabel(): String = when { eventSource.contains("voice", true) -> "Conversation vocale"; eventSource.contains("manual", true) -> "Saisie manuelle"; eventSource.contains("text", true) -> "Conversation écrite"; else -> eventSource }
