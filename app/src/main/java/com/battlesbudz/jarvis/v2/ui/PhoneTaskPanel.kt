package com.battlesbudz.jarvis.v2.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import com.battlesbudz.jarvis.v2.actions.*

/**
 * The phone-tasks panel carries the journal's non-approval bookkeeping:
 * task status rows, the journal error line, unknown-outcome
 * reconciliation ("J’ai vérifié") and cancelling queued work.
 * Approvals no longer live here — they render inline in the
 * conversation thread (see InlineApprovalCards), so WAITING_APPROVAL
 * attempts are filtered out of this panel entirely.
 */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun PhoneTaskPanel(journal: ToolTaskJournal?, conversationId: String, error: String?,
    onAction: (String, Long, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val groups = journal?.groups.orEmpty().filter { it.conversationId == conversationId }.mapTo(hashSetOf()) { it.id }
    val attempts = journal?.attempts.orEmpty().filter { attempt ->
        attempt.state != ToolTaskState.WAITING_APPROVAL &&
            (attempt.groupId in groups || attempt.groupId == null &&
                attempt.state !in setOf(ToolTaskState.SUCCEEDED, ToolTaskState.FAILED, ToolTaskState.CANCELLED) &&
                !attempt.reconciled)
    }
    val unfinished = attempts.filter { it.state !in setOf(ToolTaskState.SUCCEEDED, ToolTaskState.FAILED, ToolTaskState.CANCELLED) && !it.reconciled }
    if (attempts.isNotEmpty() || error != null) TextButton(onClick = { open = true }, modifier = Modifier.testTag("phone_tasks_open")) {
        Text(if (error != null) "Des tâches nécessitent votre attention" else "Tâches du téléphone · ${unfinished.size} en attente")
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Tâches du téléphone") },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Terminé") } }, text = {
            // Dialog content is a separate semantics root from the activity.
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp).semantics { testTagsAsResourceId = true },
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                items((unfinished + attempts.filterNot { it in unfinished }.takeLast(3)).distinctBy { it.id }, key = { it.id }) { a ->
                    Column(Modifier.fillMaxWidth().testTag("phone_task_${a.id}")) {
                        Text(a.request.description(), style = MaterialTheme.typography.titleSmall)
                        Text(a.result ?: a.state.description(), style = MaterialTheme.typography.bodySmall)
                        if (a.state == ToolTaskState.UNKNOWN_OUTCOME && !a.reconciled) {
                            Text("Vérifiez ce qui s’est passé avant de demander à nouveau cette action.", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { onAction(a.id, a.generation, "checked") }, modifier = Modifier.testTag("task_checked_${a.id}")) { Text("J’ai vérifié") }
                        }
                        if (a.state in setOf(ToolTaskState.QUEUED, ToolTaskState.READY, ToolTaskState.PAUSED)) {
                            TextButton(onClick = { onAction(a.id, a.generation, "cancel") }, modifier = Modifier.testTag("task_cancel_${a.id}")) { Text("Annuler la tâche") }
                        }
                    }
                }
            }
        })
}

internal fun ActionRequest.description() = when (name) {
    "read_battery" -> "Vérifier la batterie"
    "set_volume" -> "Régler le volume multimédia sur ${arguments["level"]}%"
    "open_app" -> "Ouvrir ${arguments["app"] ?: arguments["package"]}"
    "media_control" -> (MediaContrôlerAction.fromVerb(arguments["action"].orEmpty())?.label
        ?.replaceFirstChar { it.uppercase() } ?: "Contrôler") + " les médias"
    "browse_open" -> "Ouvrir ${arguments["url"]?.let { BrowserNavigationPolicy.hostOf(it) ?: it } ?: "la page"} dans le navigateur"
    "browse_read" -> "Lire la page actuelle"
    "browse_click" -> "Suivre le lien ${arguments["target"]}"
    "browse_back" -> "Revenir en arrière"
    "browse_forward" -> "Avancer"
    "browse_fill" -> "Remplir le champ du formulaire"
    "browse_submit" -> "Envoyer le formulaire"
    "browse_handoff" -> "Ouvrir la page dans votre navigateur"
    "browse_login" -> "Remplir les identifiants avec votre gestionnaire de mots de passe"
    // Sandbox Phase 2: the approval card shows the exact command text —
    // Battles approves what he can read, never a paraphrase.
    "run_in_sandbox" -> "Exécuter dans l’environnement isolé : ${arguments["command"] ?: ""}"
    else -> name
}
private fun ToolTaskState.description() = when (this) {
    ToolTaskState.QUEUED, ToolTaskState.READY -> "En attente de son tour"
    ToolTaskState.RUNNING -> "En cours"
    ToolTaskState.WAITING_APPROVAL -> "En attente de votre approbation"
    ToolTaskState.PAUSED -> "En pause. Faites une nouvelle demande si nécessaire."
    ToolTaskState.SUCCEEDED -> "Terminé"
    ToolTaskState.FAILED -> "Échec de l’exécution"
    ToolTaskState.CANCELLED -> "Annulée"
    ToolTaskState.UNKNOWN_OUTCOME -> "Impossible de confirmer la fin de l’exécution"
    else -> "En attente"
}
