package com.battlesbudz.jarvis.v2.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import com.battlesbudz.jarvis.v2.ai.LocalModelSpec
import com.battlesbudz.jarvis.v2.ai.ModelCatalog
import com.battlesbudz.jarvis.v2.ai.PhoneCheck
import com.battlesbudz.jarvis.v2.ai.storage.downloadProgressLabel
import com.battlesbudz.jarvis.v2.ai.storage.formatBytes
import com.battlesbudz.jarvis.v2.eval.AndroidReliabilityReportStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Model browsing/storage UI reused by first-run setup and conversation settings.
 * [simplified] is the Settings-dialog variant (2026-10-22 simplification): it
 * omits the Mémoire shortcut and the tool reliability check, which stay on the
 * first-run setup surface only.
 */
@Composable
internal fun ModelSelectionSection(
    state: ModelSetupState,
    enabled: Boolean,
    benchmarkStore: com.battlesbudz.jarvis.v2.diagnostics.AndroidPipelineBenchmarkStore,
    onOpenMémoire: () -> Unit,
    simplified: Boolean = false
) {
    val phoneContext = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var phone by remember { mutableStateOf(PhoneCheck.read(phoneContext)) }
    Column {
        Text("Modèle d’IA", style = MaterialTheme.typography.titleMedium)
        var expanded by remember { mutableStateOf(false) }
        var confirmingSupprimer by remember { mutableStateOf(false) }
        var discardTarget by remember { mutableStateOf<LocalModelSpec?>(null) }
        var detailsOpen by remember(state.selectedModel.id) { mutableStateOf(false) }
        var storageRevision by remember { mutableStateOf(0) }
        val reliabilityStore = remember(phoneContext) { AndroidReliabilityReportStore(phoneContext) }
        var reliabilityRunning by remember { mutableStateOf(false) }
        var reliabilityProgress by remember { mutableStateOf<String?>(null) }
        var reliabilityRevision by remember { mutableStateOf(0) }
        // reliabilityRevision is read to refresh scores after a run completes.
        val toolCapableInstalled = rememberToolCapableInstalled(state, storageRevision, reliabilityRevision)
        val canBrowse = !state.modelImportRunning
        val canManage = enabled && !state.smokeTestRunning && !state.modelImportRunning
        val storedBytes = remember(state.selectedModel, storageRevision, state.modelImportRunning, state.modelDownloadRunning) {
            state.store.storedBytes(state.selectedModel)
        }
        LaunchedEffect(canBrowse, canManage) {
            if (!canBrowse) expanded = false
            if (!canManage) { confirmingSupprimer = false; discardTarget = null }
        }
        OutlinedButton(
            enabled = canBrowse,
            onClick = { phone = PhoneCheck.read(phoneContext); expanded = true },
            modifier = Modifier.fillMaxWidth().testTag("model_browse")
        ) { Text("Parcourir les familles de modèles · ${com.battlesbudz.jarvis.v2.ai.ModelGuide.family(state.selectedModel)}") }
        Text(state.selectedModel.id, style = MaterialTheme.typography.titleSmall)
        ModelCompatibilityLabel(state.selectedModel)
        if (expanded && canBrowse) ModelBrowser(
            phone = phone, selectedId = state.selectedModel.id,
            isInstalled = { state.store.hasModel(it) },
            benchmarkStore = benchmarkStore,
            selectionEnabled = canManage,
            downloadingId = state.downloadingModelId,
            downloadBytes = state.downloadBytes,
            downloadTotalBytes = state.downloadTotalBytes,
            downloadSpeedBytesPerSec = state.downloadSpeedBytesPerSec,
            downloadNotice = state.downloadNotice,
            onDownload = state::download,
            onDismiss = { expanded = false },
            onSelect = state::select,
            reliabilityStore = reliabilityStore,
            reliabilityFingerprint = { state.store.modelFingerprint(it) }
        )
        Text(if (state.store.hasModel(state.selectedModel)) "Installé" else "Non installé")
        if (state.downloadingModelId != null) {
            Text("Téléchargement de ${state.downloadingModelId}", style = MaterialTheme.typography.bodySmall)
            Text(state.downloadNotice, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            Text(
                downloadProgressLabel(state.downloadBytes, state.downloadTotalBytes, state.downloadSpeedBytesPerSec),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("model_download_progress_detail")
            )
            if (state.downloadTotalBytes > 0L) androidx.compose.material3.LinearProgressIndicator(
                progress = { (state.downloadBytes.toFloat() / state.downloadTotalBytes).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
            Row {
                androidx.compose.material3.TextButton(onClick = state::pauseDownload,
                    modifier = Modifier.testTag("model_pause_download")) { Text("Mettre en pause") }
                androidx.compose.material3.TextButton(onClick = {
                    discardTarget = ModelCatalog.resolve(state.downloadingModelId)
                }, modifier = Modifier.testTag("model_cancel_download")) { Text("Annuler le téléchargement") }
            }
            Text("Mettre en pause conserve la progression sur ce téléphone. Annuler la supprime.",
                style = MaterialTheme.typography.bodySmall)
        } else {
            if (state.downloadNotice.isNotBlank()) Text(state.downloadNotice, style = MaterialTheme.typography.bodySmall)
            if (state.selectedDownloadMettre en paused) {
                Text("Téléchargement en pause · ${formatBytes(state.partialDownloadBytes)} enregistrés sur ce téléphone",
                    style = MaterialTheme.typography.bodySmall)
                Row {
                    androidx.compose.material3.TextButton(onClick = { state.download(state.selectedModel) },
                        modifier = Modifier.testTag("model_resume_download")) { Text("Reprendre le téléchargement") }
                    androidx.compose.material3.TextButton(onClick = { discardTarget = state.selectedModel },
                        modifier = Modifier.testTag("model_discard_download")) { Text("Annuler le téléchargement") }
                }
            }
        }
        discardTarget?.let { target ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { discardTarget = null },
                title = { Text("Annuler le téléchargement de ${target.id} ?") },
                text = { Text("Cela arrête le téléchargement et supprime la progression déjà enregistrée sur ce téléphone. Vous pourrez recommencer le téléchargement plus tard. La mise en pause conserve la progression.") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        discardTarget = null
                        state.discardDownload(target)
                    }) { Text("Annuler le téléchargement") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { discardTarget = null }) { Text("Conserver") }
                }
            )
        }
        if (!simplified) OutlinedButton(
            enabled = !state.modelImportRunning,
            onClick = onOpenMémoire,
            modifier = Modifier.fillMaxWidth().testTag("memory_open")
        ) { Text("Mémoire") }
        if (storedBytes > 0L) {
            OutlinedButton(enabled = canManage && !state.modelDownloadRunning, onClick = { confirmingSupprimer = true }) {
                Text("Supprimer le modèle et le cache · %.2f Go".format(java.util.Locale.US, storedBytes / 1_000_000_000.0))
            }
        }
        if (confirmingSupprimer && canManage) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmingSupprimer = false },
                title = { Text("Supprimer ${state.selectedModel.id} ?") },
                text = { Text("Supprimer ce modèle et son cache de Jarvis pour libérer de l’espace sur le téléphone. Vous pourrez le télécharger à nouveau. Tout fichier original présent dans Téléchargements sera conservé.") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        confirmingSupprimer = false
                        val deletedId = state.selectedModel.id
                        state.deleteSelectedModel()
                        if (state.selectionError == null) {
                            // Deleting the weights invalidates its bound score.
                            reliabilityStore.clear(deletedId)
                            storageRevision++
                        }
                    }) { Text("Supprimer") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { confirmingSupprimer = false }) { Text("Annuler") }
                }
            )
        }
        if (state.selectedModel.requiresAccess) {
            Text("L’approbation de l’éditeur est nécessaire. Acceptez les conditions du modèle dans votre navigateur, téléchargez son fichier, puis utilisez Importer ci-dessous.",
                style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.TextButton(onClick = {
                state.selectedModel.downloadUrl?.substringBefore("/resolve/")?.let { url ->
                    runCatching { uriHandler.openUri(url) }.onFailure { state.selectionError = "Impossible d’ouvrir la page de l’éditeur." }
                }
            }) { Text("Ouvrir la page de l’éditeur") }
        }
        Text(com.battlesbudz.jarvis.v2.ai.ModelGuide.quickUse(state.selectedModel), style = MaterialTheme.typography.bodyMedium)
        Text(com.battlesbudz.jarvis.v2.ai.ModelGuide.inputsLabel(state.selectedModel), style = MaterialTheme.typography.labelSmall)
        com.battlesbudz.jarvis.v2.ai.ModelGuide.visibleLimitation(state.selectedModel)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        if (!state.store.hasModel(state.selectedModel)) state.selectedModel.downloadBytes?.let {
            Text("Télécharger : ${com.battlesbudz.jarvis.v2.ai.ModelGuidance.gb(it)}", style = MaterialTheme.typography.bodySmall)
        }
        com.battlesbudz.jarvis.v2.ai.ModelGuidance.storageNotice(state.selectedModel, phone, state.store.hasModel(state.selectedModel))?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        androidx.compose.material3.TextButton(onClick = { detailsOpen = true }, modifier = Modifier.testTag("selected_model_details")) {
            Text("Détails du modèle")
        }
        if (detailsOpen) ModelDetails(state.selectedModel, phone, benchmarkStore, state.store.hasModel(state.selectedModel), reliabilityStore,
            reliabilityFingerprint = { state.store.modelFingerprint(it) }) { detailsOpen = false }
        // Tool-call reliability check (M8 early enabler). User-triggered only:
        // never runs on launch. Scores persist per model in the reliability
        // store and surface in the model browser cards and details above.
        // The check runs through the ModelSetupOperations ownership path:
        // exclusive admission, the idle chat engine closed before the
        // benchmark allocates its own native engine, model-file integrity
        // verified, gate released afterwards.
        if (!simplified) {
        OutlinedButton(
            enabled = canManage && !state.modelDownloadRunning && !reliabilityRunning && toolCapableInstalled.isNotEmpty(),
            onClick = {
                reliabilityRunning = true
                reliabilityProgress = "Démarrage du contrôle de fiabilité…"
                state.runReliabilityCheck(
                    toolCapableInstalled,
                    reliabilityStore,
                    onProgress = { progress ->
                        withContext(Dispatchers.Main) {
                            reliabilityProgress =
                                "Vérification de ${progress.modelId}… ${progress.finishedFixtures}/${progress.totalFixtures} requêtes " +
                                    "(modèle ${progress.finishedModels + 1} sur ${progress.totalModels})"
                        }
                    },
                    onFinished = { result ->
                        result
                            .onSuccess { benchmarkResult ->
                                reliabilityProgress = buildString {
                                    append("Terminé : ")
                                    append(benchmarkResult.reports.entries.joinToString { (_, report) ->
                                        "${report.modelId} ${report.percent.roundToInt()}%"
                                    })
                                    if (benchmarkResult.skipped.isNotEmpty()) {
                                        append(" · ignorés (modèle occupé) : ${benchmarkResult.skipped.joinToString()}")
                                    }
                                }
                                reliabilityRevision++
                            }
                            .onFailure { error ->
                                reliabilityProgress =
                                    "Échec du contrôle de fiabilité : ${(error.message ?: "unknown error").take(120)}"
                            }
                        reliabilityRunning = false
                    }
                )
            },
            modifier = Modifier.fillMaxWidth().testTag("tool_reliability_run")
        ) { Text(if (reliabilityRunning) "Contrôle de fiabilité en cours…" else "Lancer le contrôle de fiabilité des outils") }
        reliabilityProgress?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "Exécute 32 requêtes pour chaque modèle installé compatible avec les outils et mesure la correspondance exacte avec le jeu de tests " +
                "et au schéma des outils — cela ne prouve pas qu’une action demandée sur le téléphone réussirait. " +
                "Cela prend plusieurs minutes ; gardez l’application ouverte.",
            style = MaterialTheme.typography.bodySmall
        )
        }
        state.selectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/**
 * Installed tool-capable models: a pure function of current installation
 * state, so download/import completion events refresh the list.
 */
internal fun toolCapableInstalledSpecs(
    specs: List<LocalModelSpec>,
    isInstalled: (LocalModelSpec) -> Boolean
): List<LocalModelSpec> = specs.filter { it.supportsTools && isInstalled(it) }

/**
 * Installed tool-capable models, recomputed whenever installation state may
 * have changed. Download/import completion flips
 * [ModelSetupState.downloadingModelId] and [ModelSetupState.modelImportRunning],
 * so newly installed models appear in the check's target list without a
 * manual refresh — they can no longer be silently skipped.
 */
@Composable
internal fun rememberToolCapableInstalled(
    state: ModelSetupState,
    storageRevision: Int,
    reliabilityRevision: Int
): List<LocalModelSpec> = remember(
    state.selectedModel, storageRevision, reliabilityRevision,
    state.downloadingModelId, state.modelImportRunning
) {
    toolCapableInstalledSpecs(ModelCatalog.all, state.store::hasModel)
}
