package com.battlesbudz.jarvis.v2.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * First-run screen: one "Installer et démarrer" button that downloads the default
 * model (stock Gemma-4-E2B-it) and hands off to the normal app flow once it is
 * installed and its automatic check passes. Shown only when no usable model
 * exists on the device, so there is nothing to configure before the tap.
 *
 * While the transfer runs, the user owns it: Mettre en pause stops the work and keeps
 * the downloaded progress on the phone (the paused state below offers
 * Resume), and Cancel — behind a confirmation, because it is destructive —
 * stops the work and removes that saved progress. Neither control existed
 * here before; the only way out of a download was waiting for it to finish.
 */
@Composable
internal fun OneTapInstall(
    downloading: Boolean,
    testing: Boolean,
    importing: Boolean,
    downloadBytes: Long,
    downloadTotalBytes: Long,
    status: String,
    paused: Boolean,
    partialBytes: Long,
    onInstall: () -> Unit,
    onChooseDifferentModel: () -> Unit,
    onMettre en pause: () -> Unit,
    onResume: () -> Unit,
    onDiscard: () -> Unit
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
                        "${oneTapMegabytes(savedBytes)} Mo déjà enregistrés sur ce téléphone. " +
                        "En le mettant en pause, vous conservez la progression et pourrez reprendre où vous en étiez."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { confirmingDiscard = false; onDiscard() },
                    modifier = Modifier.testTag("one_tap_confirm_discard")
                ) { Text("Annuler le téléchargement") }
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
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Faraday", style = MaterialTheme.typography.headlineLarge)
        Text(
            "Votre assistant privé, directement sur votre téléphone. Appuyez ci-dessous pour télécharger le modèle d’IA et commencer.",
            modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
            textAlign = TextAlign.Center
        )
        if (downloading || testing) {
            if (downloadTotalBytes > 0L) {
                val progress = (downloadBytes.toFloat() / downloadTotalBytes.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "${oneTapMegabytes(downloadBytes)} / ${oneTapMegabytes(downloadTotalBytes)} Mo " +
                        "(${(progress * 100).toInt()}%)",
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (status.isNotBlank()) {
                Text(status, modifier = Modifier.padding(top = 20.dp), textAlign = TextAlign.Center)
            }
            if (downloading) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onMettre en pause,
                        modifier = Modifier.weight(1f).testTag("one_tap_pause")
                    ) { Text("Mettre en pause") }
                    TextButton(
                        onClick = { confirmingDiscard = true },
                        modifier = Modifier.weight(1f).testTag("one_tap_cancel_download")
                    ) { Text("Annuler le téléchargement") }
                }
                Text(
                    "Mettre en pause conserve la progression sur ce téléphone. Annuler la supprime.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                    textAlign = TextAlign.Center
                )
            }
        } else if (paused) {
            Text("Téléchargement en pause", style = MaterialTheme.typography.titleMedium)
            Text(
                "${oneTapMegabytes(partialBytes)} Mo sont enregistrés sur ce téléphone. " +
                    "Reprenez pour continuer le téléchargement, ou annulez pour supprimer la progression.",
                modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onResume,
                enabled = !importing,
                modifier = Modifier.fillMaxWidth().testTag("one_tap_resume")
            ) {
                Text("Reprendre le téléchargement")
            }
            TextButton(
                onClick = { confirmingDiscard = true },
                enabled = !importing,
                modifier = Modifier.fillMaxWidth().testTag("one_tap_cancel_download")
            ) {
                Text("Annuler le téléchargement")
            }
            if (status.isNotBlank()) {
                Text(status, modifier = Modifier.padding(top = 20.dp), textAlign = TextAlign.Center)
            }
        } else {
            // Same gating as the ModelSetup screen: never start a transfer while
            // another model operation (download / test / import) is in progress.
            Button(
                onClick = onInstall,
                enabled = !downloading && !testing && !importing,
                modifier = Modifier.fillMaxWidth().testTag("one_tap_install")
            ) {
                Text("Installer et démarrer")
            }
            // Escape hatch to the full setup screen (model browser / import)
            // for anyone who does not want the default model. Idle state
            // only: this branch is not composed while a transfer runs.
            TextButton(
                onClick = onChooseDifferentModel,
                enabled = !downloading && !testing && !importing,
                modifier = Modifier.fillMaxWidth().testTag("one_tap_choose_model")
            ) {
                Text("Choisir ou importer un autre modèle")
            }
            if (status.isNotBlank()) {
                Text(status, modifier = Modifier.padding(top = 20.dp), textAlign = TextAlign.Center)
            }
        }
    }
}

private fun oneTapMegabytes(bytes: Long): String =
    if (bytes < 0L) "—" else String.format(java.util.Locale.US, "%.1f", bytes / (1024.0 * 1024.0))
