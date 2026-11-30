package com.battlesbudz.jarvis.v2.ui

import com.battlesbudz.jarvis.v2.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.items


@Composable
internal fun ModelSetup(
    modelSelector: @Composable (Boolean) -> Unit,
    ready: Boolean,
    gemmaReady: Boolean,
    downloadAvailable: Boolean,
    testing: Boolean,
    importing: Boolean,
    downloading: Boolean,
    downloadBytes: Long,
    downloadTotalBytes: Long,
    status: String,
    elapsedSeconds: Long,
    paused: Boolean,
    partialBytes: Long,
    onDownload: () -> Unit,
    onPickGemma: () -> Unit,
    onTest: () -> Unit,
    onMettre en pauseDownload: () -> Unit,
    onDiscardDownload: () -> Unit
) {
    var confirmingDiscard by remember { mutableStateOf(false) }
    if (confirmingDiscard) {
        val savedBytes = if (downloading) downloadBytes else partialBytes
        AlertDialog(
            onDismissRequest = { confirmingDiscard = false },
            title = { Text("Annuler ce téléchargement ?") },
            text = {
                Text(
                    "Cela arrête le téléchargement et supprime les " +
                        "${formatMegabytes(savedBytes)} Mo déjà enregistrés sur ce téléphone. " +
                        "La mise en pause conserve cette progression et permet de reprendre au même endroit."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmingDiscard = false; onDiscardDownload() }) { Text("Annuler le téléchargement") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDiscard = false }) { Text("Conserver") }
            }
        )
    }
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Configuration de Jarvis", style = MaterialTheme.typography.headlineMedium)
        modelSelector(!testing && !importing)
        Text(
            if (gemmaReady) {
                "Le modèle d’IA sélectionné est installé. Vérifiez-le ci-dessous pour commencer à discuter."
            } else {
                "Choisissez un modèle d’IA pour votre téléphone. Téléchargez-le ici ou importez son fichier. Les modèles vocaux sont préparés séparément."
            },
            modifier = Modifier.padding(top = 12.dp, bottom = 20.dp)
        )
        Button(
            onClick = onDownload,
            modifier = Modifier.fillMaxWidth(),
            enabled = downloadAvailable && !gemmaReady && !testing && !importing && !downloading
        ) {
            Text(
                when {
                    downloading -> "Téléchargement et installation…"
                    !downloadAvailable -> "Télécharger depuis l’éditeur puis importer"
                    gemmaReady -> "Modèle installé"
                    paused -> "Reprendre le téléchargement"
                    else -> "Télécharger le modèle sélectionné et configurer la voix"
                }
            )
        }
        if (downloading && downloadTotalBytes > 0L) {
            val progress = (downloadBytes.toFloat() / downloadTotalBytes.toFloat()).coerceIn(0f, 1f)
            androidx.compose.material3.LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
            )
            Text(
                "${setupPhase(status)} · ${formatMegabytes(downloadBytes)} / ${formatMegabytes(downloadTotalBytes)} Mo " +
                    "(${(progress * 100).toInt()}%) · ${elapsedSeconds}s écoulées",
                modifier = Modifier.padding(top = 8.dp)
            )
        } else if (downloading) {
            androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
            )
            Text(
                "${setupPhase(status)} · " +
                    (if (downloadBytes > 0L) "${formatMegabytes(downloadBytes)} Mo traités · " else "") +
                    "${elapsedSeconds}s écoulées",
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        if (status.isNotBlank() && downloading) {
            Text(status, modifier = Modifier.padding(top = 20.dp))
        } else if (status.isNotBlank()) {
            Text(status, modifier = Modifier.padding(top = 20.dp))
        }
        if (downloading) {
            // The transfer's controls live where its progress does: Mettre en pause
            // stops the work and keeps the saved progress; Cancel (behind
            // the confirmation above) stops it and removes that progress.
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onMettre en pauseDownload,
                    modifier = Modifier.weight(1f).testTag("model_setup_pause")
                ) { Text("Mettre en pause") }
                TextButton(
                    onClick = { confirmingDiscard = true },
                    modifier = Modifier.weight(1f).testTag("model_setup_cancel_download")
                ) { Text("Annuler le téléchargement") }
            }
        } else if (paused) {
            Text(
                "Téléchargement en pause · ${formatMegabytes(partialBytes)} Mo enregistrés sur ce téléphone. " +
                    "La reprise continue là où le téléchargement s’est arrêté.",
                modifier = Modifier.padding(top = 12.dp)
            )
            TextButton(
                onClick = { confirmingDiscard = true },
                modifier = Modifier.testTag("model_setup_cancel_download")
            ) { Text("Annuler le téléchargement et supprimer la progression enregistrée") }
        }
        OutlinedButton(
            onClick = onPickGemma,
            enabled = !testing && !importing && !downloading,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        ) {
            Text("Importer un modèle téléchargé")
        }
        Button(
            onClick = onTest,
            enabled = ready && !testing && !importing && !downloading,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).testTag("model_check")
        ) {
            Text(if (testing) "Vérification du modèle sélectionné…" else "Vérifier le modèle sélectionné")
        }
    }
}

private fun setupPhase(status: String): String = when {
    status.contains("app storage", ignoreCase = true) -> "Étape 1 sur 5 : vérification du stockage de l’application"
    status.contains("Downloads", ignoreCase = true) || status.contains("exact filename", ignoreCase = true) ->
        "Étape 2 sur 5 : vérification du dossier Téléchargements"
    status.contains("Importing", ignoreCase = true) -> "Étape 3 sur 5 : importation du modèle existant"
    status.contains("Verifying", ignoreCase = true) -> "Étape 4 sur 5 : vérification du modèle"
    status.contains("Assembling", ignoreCase = true) -> "Étape 3 sur 5 : préparation du modèle téléchargé"
    status.contains("Downloading", ignoreCase = true) -> "Téléchargement du modèle"
    status.contains("Loading ", ignoreCase = true) || status.contains("initializing", ignoreCase = true) ->
        "Étape 5 sur 5 : initialisation du modèle sélectionné"
    status.contains("Downloading the local Jarvis voice model", ignoreCase = true) ->
        "Étape 2 sur 5 : téléchargement de Piper"
    status.contains("Installing Piper", ignoreCase = true) || status.contains("Piper unpack", ignoreCase = true) ->
        "Étape 3 sur 5 : extraction de Piper"
    else -> "Préparation de Jarvis"
}

private fun formatMegabytes(bytes: Long): String =
    if (bytes < 0L) "—" else String.format(java.util.Locale.US, "%.1f", bytes / (1024.0 * 1024.0))
