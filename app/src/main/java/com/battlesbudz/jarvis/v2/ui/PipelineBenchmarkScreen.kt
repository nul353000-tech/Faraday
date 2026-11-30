package com.battlesbudz.jarvis.v2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.battlesbudz.jarvis.v2.diagnostics.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Metrics are redacted; entering a reference explicitly scores the original ASR output only. */
@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun PipelineBenchmarkScreen(store: AndroidPipelineBenchmarkStore, onClose: () -> Unit, resetEnabled: Boolean = true,
    conversationId: String? = null, callId: String? = null, initialTurnId: String? = null,
    conversationReplies: com.battlesbudz.jarvis.v2.chat.ConversationThread? = null) {
    val scope = rememberCoroutineScope()
    val allSamples by store.samples.collectAsState()
    var scoped by remember(conversationId, callId) { mutableStateOf(conversationId != null || callId != null) }
    val samples = remember(allSamples, scoped, conversationId, callId) {
        PipelineBenchmarkSelection.select(allSamples, conversationId.takeIf { scoped }, callId.takeIf { scoped })
    }
    val storageStatus by store.storageStatus.collectAsState()
    val hypothesisEpoch by store.hypothesisGeneration.collectAsState()
    var status by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf(initialTurnId) }
    LaunchedEffect(initialTurnId, samples) {
        if (initialTurnId != null && selectedId == initialTurnId) {
            PipelineBenchmarkSelection.select(samples, turnId = initialTurnId).firstOrNull()?.let { selectedId = it.turnId }
        }
    }
    var showReset by remember { mutableStateOf(false) }
    var referenceId by remember { mutableStateOf<String?>(null) }
    val report = remember(samples) { PipelineBenchmarkReport(samples, System.currentTimeMillis()) }
    val exportState = rememberBenchmarkExport(report, conversationReplies.takeIf { scoped },
        scopeLabel = if (!scoped) "all retained benchmarks" else
            "conversation=${conversationId ?: "non disponible"}; call=${callId ?: "non disponible"}",
        onStatus = { status = it })
    BenchmarkExportDialog(exportState, onStatus = { status = it })
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).semantics { testTagsAsResourceId = true }.testTag("pipeline_benchmark_screen")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Mesures du pipeline", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onClose, modifier = Modifier.testTag("pipeline_benchmark_close")) { Text("Terminé") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("${samples.size} tentatives conservées · conservation de 90 jours · capacité de 128 Mio / 100 000 tentatives")
                Text("Lorsque la capacité est atteinte, les nouveaux enregistrements sont refusés explicitement : les tentatives existantes ne sont pas supprimées. Les enregistrements expirés sont purgés. Les anciennes exportations ne sont associées à aucune conversation, sauf indication contraire.", style = MaterialTheme.typography.bodySmall)
                if (conversationId != null || callId != null) TextButton(onClick = { scoped = !scoped }, modifier = Modifier.testTag("pipeline_benchmark_scope")) {
                    Text(if (scoped) "Périmètre de l’exportation : cette conversation/cet appel · Tout afficher" else "Périmètre de l’exportation : toutes les mesures · Afficher cette conversation/cet appel")
                }
                Text("Les observations automatiques couvrent toutes les tentatives terminées, annulées ou échouées collectées par cette version. Une conversation réelle constitue une donnée d’observation, pas un corpus de test contrôlé.", style = MaterialTheme.typography.bodySmall)
                Text("Les exportations contiennent les paramètres du modèle, de la version et de l’appareil, les mesures et les évaluations facultatives. Les requêtes, transcriptions, textes de référence et fichiers audio sont exclus.", style = MaterialTheme.typography.bodySmall)
                Text("Les valeurs non observées restent indisponibles. Les estimations de jetons sont distinctes des comptages natifs. La latence de la tête de lecture est une approximation liée à la lecture sur l’appareil ; le début acoustique réel n’est pas mesuré.", style = MaterialTheme.typography.bodySmall)
            }
            item {
                Column {
                    BenchmarkExportControls(exportState)
                    TextButton(onClick = { showReset = true }, enabled = resetEnabled && !exportState.busy,
                        modifier = Modifier.testTag("pipeline_benchmark_reset")) { Text("Réinitialiser les mesures conservées") }
                    if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("pipeline_benchmark_status"))
                    storageStatus?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            item { BenchmarkSummary(report) }
            item { Text("Échantillons récents · les 50 derniers sont affichés ; les exportations incluent tous les échantillons conservés", style = MaterialTheme.typography.titleMedium) }
            if (samples.isEmpty()) item { Text("Aucune mesure du pipeline pour le moment. Effectuez un échange écrit ou vocal, puis revenez ici.") }
            items(PipelineBenchmarkSelection.select(samples, turnId = initialTurnId).takeIf { initialTurnId != null }.orEmpty().plus(samples.takeLast(50)).distinctBy { it.turnId }.asReversed(), key = { it.turnId }) { sample ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { selectedId = if (selectedId == sample.turnId) null else sample.turnId },
                            modifier = Modifier.testTag("pipeline_benchmark_sample_${sample.turnId}")) {
                            Text("${sample.channel} · ${sample.turnId.take(8)} · ${sample.outcome.name.lowercase(Locale.ROOT)}")
                        }
                        Text("Build ${sample.provenance.buildCode} · ${sample.environment.name.lowercase(Locale.ROOT)} · ${sample.provenance.deviceModel ?: "appareil indisponible"}", style = MaterialTheme.typography.bodySmall)
                        Text(sample.provenance.models.entries.joinToString(" · ") { "${it.key}: ${it.value.id}" }.ifEmpty { "Identité du modèle indisponible" }, style = MaterialTheme.typography.bodySmall)
                        sample.accuracy?.let { Text("WER ASR ${percent(it.wer)} · CER ${percent(it.cer)} · ${it.referenceWords} mots de référence", style = MaterialTheme.typography.bodySmall) }
                        if (selectedId == sample.turnId) {
                            Row {
                                PipelineBenchmarkEnvironment.entries.forEach { environment ->
                                    TextButton(onClick = { store.setEnvironment(sample.turnId, environment) }, modifier = Modifier.testTag("benchmark_environment_${environment.name}")) {
                                        Text((if (sample.environment == environment) "✓ " else "") + environment.name.lowercase(Locale.ROOT))
                                    }
                                }
                            }
                            if (sample.asr != null) {
                                val hypothesisAvailable = remember(sample.turnId, hypothesisEpoch) { store.hypothesis(sample.turnId) != null }
                                TextButton(onClick = { referenceId = sample.turnId }, enabled = hypothesisAvailable,
                                    modifier = Modifier.testTag("pipeline_benchmark_reference")) { Text("Saisir la référence ASR vérifiée") }
                                if (!hypothesisAvailable) Text("La transcription d’origine n’est plus conservée en mémoire. L’évaluation de référence est disponible pour les nouveaux échanges vocaux de cette session.", style = MaterialTheme.typography.bodySmall)
                            }
                            BenchmarkQualityReview(sample) { store.setQuality(sample.turnId, it) }
                            BenchmarkMeasuredValues(sample)
                            sample.submissions.forEach { submission ->
                                Text("${submission.purpose} · ${submission.outcome} · ${submission.warmState} · ${submission.modelId ?: "model undisponibles"}", style = MaterialTheme.typography.titleSmall)
                                submission.metrics().forEach { (key, value) -> Text("$key: ${number(value)}", style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
        }
    }
    referenceId?.let { id -> BenchmarkReferenceDialog(id, store, onDismiss = { referenceId = null }) { message -> status = message } }
    if (showReset) AlertDialog(modifier = Modifier.semantics { testTagsAsResourceId = true }, onDismissRequest = { showReset = false }, title = { Text("Réinitialiser les mesures conservées ?") },
        text = { Text("Supprimer les mesures conservées et les évaluations. Exportez d’abord un rapport si vous souhaitez les comparer ultérieurement.") },
        confirmButton = { TextButton(onClick = {
            showReset = false
            scope.launch { store.clear(); selectedId = null; status = if (store.storageStatus.value == null) "Mesures conservées réinitialisées." else "La réinitialisation n’a pas pu être enregistrée. Réessayez avant de fermer Jarvis." }
        }, modifier = Modifier.testTag("pipeline_benchmark_reset_confirm")) { Text("Réinitialiser") } },
        dismissButton = { TextButton(onClick = { showReset = false }) { Text("Annuler") } })
}

/** Detail visibility is local UI state; it never filters retained samples or exports. */
@Composable
private fun BenchmarkMeasuredValues(sample: PipelineBenchmarkTurn) {
    var timingExpanded by remember(sample.turnId) { mutableStateOf(false) }
    val metrics = remember(sample) { sample.metrics() }
    val timingMetrics = remember(metrics) { metrics.filterKeys { it in VoicePreparationTimingMetrics.keys } }
    Text("Temps de préparation et de Smart Turn", style = MaterialTheme.typography.titleSmall)
    TextButton(onClick = { timingExpanded = !timingExpanded },
        modifier = Modifier.testTag("pipeline_benchmark_timing_toggle")) {
        Text(if (timingExpanded) "Masquer les mesures de temps" else
            "Afficher les mesures de temps (${timingMetrics.values.count { it != null }}/${timingMetrics.size} disponibles)")
    }
    Text("Chevauchement de la capture et de la durée de parole, étapes de détection de fin et jusqu’à huit appels Smart Turn. Toutes les valeurs sont incluses dans les exportations ; les valeurs non observées restent indisponibles.",
        style = MaterialTheme.typography.bodySmall)
    if (timingExpanded) {
        Column(Modifier.testTag("pipeline_benchmark_timing_details"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            timingMetrics.forEach { (key, value) -> BenchmarkMeasuredValue(key, value) }
        }
    }
    Text("Valeurs mesurées du pipeline", style = MaterialTheme.typography.titleSmall)
    metrics.filterKeys { it !in VoicePreparationTimingMetrics.keys }.forEach { (key, value) ->
        BenchmarkMeasuredValue(key, value)
    }
}

@Composable
private fun BenchmarkMeasuredValue(key: String, value: Double?) {
    Text("$key: ${number(value)}", style = MaterialTheme.typography.bodySmall)
    PipelineBenchmarkDefinitions.notes[key]?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
}

@Composable
@OptIn(ExperimentalComposeUiApi::class)
private fun BenchmarkReferenceDialog(id: String, store: AndroidPipelineBenchmarkStore, onDismiss: () -> Unit, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val epoch by store.hypothesisGeneration.collectAsState()
    val openedEpoch = remember(id) { store.hypothesisEpoch() }
    var busy by remember(id) { mutableStateOf(false) }
    var reference by remember(id) { mutableStateOf("") }
    var verifiedSilence by remember(id) { mutableStateOf(false) }
    var verified by remember(id) { mutableStateOf(false) }
    var error by remember(id) { mutableStateOf("") }
    LaunchedEffect(epoch) { if (epoch != openedEpoch) onDismiss() }
    AlertDialog(modifier = Modifier.semantics { testTagsAsResourceId = true }, onDismissRequest = onDismiss, title = { Text("Vérifier ce que vous avez réellement dit") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Reconnaissance vocale d’origine : ${store.hypothesis(id).orEmpty()}", style = MaterialTheme.typography.bodySmall)
            Text("Utilisez les mots exacts prononcés dans cet enregistrement. Cette référence sert uniquement à évaluer la reconnaissance ; elle n’est jamais envoyée à un modèle ni conservée comme transcription.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(reference, onValueChange = { reference = it.take(2048) }, enabled = !verifiedSilence && !busy,
                label = { Text("Paroles prononcées vérifiées") }, modifier = Modifier.testTag("pipeline_benchmark_reference_text"))
            Row { Checkbox(verifiedSilence, onCheckedChange = { verifiedSilence = it; verified = false }, enabled = !busy); Text("Je confirme que cet enregistrement ne contient aucune parole", Modifier.weight(1f)) }
            Row { Checkbox(verified, onCheckedChange = { verified = it }, enabled = !busy, modifier = Modifier.testTag("pipeline_benchmark_reference_verify")); Text("J’ai vérifié cette référence en la comparant aux paroles prononcées", Modifier.weight(1f)) }
            if (busy) Text("Évaluation de la reconnaissance vérifiée…", style = MaterialTheme.typography.bodySmall)
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(onClick = {
        busy = true
        scope.launch {
            try {
                val score = store.scoreReferenceAsync(id, if (verifiedSilence) "" else reference)
                onStatus(if (verifiedSilence) "Référence de silence évaluée : ${score.falsePositiveWords} mots détectés à tort ; WER/CER non calculables faute de dénominateur."
                    else "WER ASR vérifié : ${percent(score.wer)} · CER : ${percent(score.cer)}. Les scores sont conservés ; le texte de référence est supprimé.")
                onDismiss()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "Impossible d’évaluer cette référence. Utilisez une transcription vérifiée plus courte issue d’un enregistrement récent." }
            finally { busy = false }
        }
    }, enabled = !busy && verified && (verifiedSilence || reference.isNotBlank()), modifier = Modifier.testTag("pipeline_benchmark_reference_score")) { Text("Évaluer la référence") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } })
}

@Composable
private fun BenchmarkQualityReview(sample: PipelineBenchmarkTurn, onSave: (PipelineBenchmarkQuality?) -> Unit) {
    var task by remember(sample.turnId, sample.quality) { mutableStateOf(sample.quality?.taskVerdict ?: PipelineBenchmarkVerdict.NOT_EVALUATED) }
    var intent by remember(sample.turnId, sample.quality) { mutableStateOf(sample.quality?.intentVerdict ?: PipelineBenchmarkVerdict.NOT_EVALUATED) }
    var factuality by remember(sample.turnId, sample.quality) { mutableStateOf(sample.quality?.factualityVerdict ?: PipelineBenchmarkVerdict.NOT_EVALUATED) }
    var checked by remember(sample.turnId) { mutableStateOf(false) }
    Text("Évaluation humaine de bout en bout", style = MaterialTheme.typography.titleSmall)
    Text("Comparez le résultat réel à un résultat attendu connu indépendamment. Le fait que l’exécution soit terminée et que la formulation soit fluide ne garantit pas l’exactitude.", style = MaterialTheme.typography.bodySmall)
    VerdictSelector("Tâche correctement exécutée", "task", task) { task = it }
    VerdictSelector("Intention correctement comprise", "intent", intent) { intent = it }
    VerdictSelector("Réponse factuellement correcte", "factuality", factuality) { factuality = it }
    Row { Checkbox(checked, onCheckedChange = { checked = it }, modifier = Modifier.testTag("pipeline_benchmark_quality_verify")); Text("J’ai vérifié le résultat à l’aide d’éléments de référence indépendants", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall) }
    TextButton(onClick = {
        onSave(PipelineBenchmarkQuality(task, "user_review_independent_expected_result", System.currentTimeMillis(), intent, factuality))
        checked = false
    }, enabled = checked, modifier = Modifier.testTag("pipeline_benchmark_quality_save")) { Text("Enregistrer l’évaluation humaine") }
    sample.quality?.let { Text("Évaluation humaine enregistrée : tâche ${it.taskVerdict} · intention ${it.intentVerdict} · exactitude ${it.factualityVerdict}", style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun VerdictSelector(label: String, tag: String, selected: PipelineBenchmarkVerdict, onSelect: (PipelineBenchmarkVerdict) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodySmall)
    Row {
        PipelineBenchmarkVerdict.entries.forEach { verdict ->
            TextButton(onClick = { onSelect(verdict) }, modifier = Modifier.testTag("benchmark_quality_${tag}_${verdict.name}")) {
                Text((if (verdict == selected) "✓ " else "") + when (verdict) {
                    PipelineBenchmarkVerdict.PASS -> "Réussi"
                    PipelineBenchmarkVerdict.FAIL -> "Échoué"
                    PipelineBenchmarkVerdict.NOT_EVALUATED -> "Non évalué"
                })
            }
        }
    }
}

@Composable
private fun BenchmarkSummary(report: PipelineBenchmarkReport) {
    Text("Groupes comparables", style = MaterialTheme.typography.titleMedium)
    val aggregate = remember(report) { report.aggregate() }
    Text("Toutes les tentatives conservées : ${aggregate.turnCount} · soumissions natives : ${aggregate.submissionCount}", style = MaterialTheme.typography.bodySmall)
    Text(aggregate.outcomes.entries.joinToString(" · ") { "${it.key.lowercase(Locale.ROOT)} ${it.value}" }, style = MaterialTheme.typography.bodySmall)
    Text("Reconnaissance vérifiée : ${aggregate.evaluatedAsrTurns} échantillons / ${aggregate.referenceWords} mots de référence · WER ${percent(aggregate.corpusWer)} · CER ${percent(aggregate.corpusCer)}", style = MaterialTheme.typography.bodySmall)
    Text("Évaluation humaine des tâches : réussies ${aggregate.humanQualityCounts["task.PASS"] ?: 0} · échouées ${aggregate.humanQualityCounts["task.FAIL"] ?: 0} · non évaluées ${aggregate.humanQualityCounts["task.NOT_EVALUATED"] ?: 0}", style = MaterialTheme.typography.bodySmall)
    if (aggregate.emptyReferenceTurns > 0) Text("Enregistrements vérifiés sans parole : ${aggregate.emptyReferenceTurns} · mots détectés à tort : ${aggregate.falsePositiveWords}", style = MaterialTheme.typography.bodySmall)
    val groups = remember(report) { report.turns.groupBy(PipelineBenchmarkReport::comparableGroupKey).values.sortedByDescending { it.last().capturedAtEpochMs } }
    Text("${groups.size} groupes distincts selon la compilation, l’appareil, le modèle, le moteur, la configuration, l’environnement et l’état observé (à chaud/à froid). Les six plus récents sont affichés ; tous les groupes figurent dans le fichier JSON.", style = MaterialTheme.typography.bodySmall)
    groups.take(6).forEach { turns ->
        val sample = turns.last()
        val completed = remember(turns) { PipelineBenchmarkReport(turns.filter { it.outcome == PipelineBenchmarkOutcome.COMPLETE }, report.exportedAtEpochMs).aggregate() }
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Build ${sample.provenance.buildCode} · ${sample.channel} · ${sample.environment} · ASR ${sample.asr?.warmState ?: PipelineBenchmarkWarmState.UNKNOWN} · TTS ${sample.tts?.warmState ?: PipelineBenchmarkWarmState.UNKNOWN}", style = MaterialTheme.typography.titleSmall)
            Text(sample.provenance.models.entries.joinToString(" · ") { "${it.key}: ${it.value.id}" }.ifEmpty { "Identité du modèle indisponible" }, style = MaterialTheme.typography.bodySmall)
            Text("${completed.turnCount} terminés / ${turns.size} tentatives · statistiques des tours terminés ci-dessous", style = MaterialTheme.typography.bodySmall)
            for ((metric, label) in listOf("speech_end_to_first_answer_playback_ms" to "Fin de parole → lecture de la réponse (ms)",
                "endpoint_to_first_answer_playback_ms" to "Résultat ASR final → lecture de la réponse (ms)",
                "asr_realtime_factor" to "Facteur temps réel du décodage ASR", "tts_realtime_factor" to "Facteur temps réel de la synthèse TTS")) {
                completed.turnMetrics[metric]?.let { Distribution(label, it) }
            }
            turns.flatMap { it.submissions }.groupBy { Triple(it.purpose, it.warmState, it.outcome) }.forEach { (identity, submissions) ->
                Text("${identity.first} · ${identity.second} · ${identity.third} · ${submissions.size} submissions", style = MaterialTheme.typography.bodySmall)
                Distribution("Premier texte brut / TTFT (ms)", PipelineBenchmarkStatistics.from(submissions.map { it.firstTokenMs?.toDouble() }))
                Distribution("Jetons/s du décodage natif", PipelineBenchmarkStatistics.from(submissions.map { it.exactDecodeTokensPerSecond }))
                Distribution("Jetons/s estimés du décodage", PipelineBenchmarkStatistics.from(submissions.map { it.estimatedDecodeTokensPerSecond }))
            }
        }
    }
}

@Composable
private fun Distribution(label: String, statistics: PipelineBenchmarkStatistics) {
    Text("$label: n=${statistics.n}, undisponibles=${statistics.missing}, p50=${number(statistics.p50)}, p95=${number(statistics.p95)}" +
        if (statistics.n in 1..19) " (p95 exploratory: fewer than 20 samples)" else "", style = MaterialTheme.typography.bodySmall)
}

private fun number(value: Double?): String = value?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "non disponible"
private fun percent(value: Double?): String = value?.let { String.format(Locale.ROOT, "%.1f%%", it * 100.0) } ?: "non disponible"
