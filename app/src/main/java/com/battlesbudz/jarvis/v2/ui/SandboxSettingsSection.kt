package com.battlesbudz.jarvis.v2.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.battlesbudz.jarvis.v2.sandbox.SandboxManager
import com.battlesbudz.jarvis.v2.sandbox.SandboxRunner
import com.battlesbudz.jarvis.v2.sandbox.SandboxSettings
import io.github.sylirre.terminal.term.UserlandRootfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Settings section for the on-device Linux sandbox (Phase 1 scope §11).
 * Lives in the Settings dialog in [VoiceCallScreen], next to the other
 * sections. Everything here is user-operated: installing, the networking
 * toggle (decision D3 — settings-only, default off, never per-command and
 * never model-controlled), Reset (the rootfs is wiped and reinstalled
 * fresh in place; the workspace survives), and the separate Clear
 * workspace action (decision D2).
 */
@Composable
internal fun SandboxSettingsSection(enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { SandboxManager(context.applicationContext) }
    val runner = remember { SandboxRunner(context.applicationContext, manager) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var proofRunning by remember { mutableStateOf(false) }
    var proofResults by remember { mutableStateOf("") }
    var commandText by remember { mutableStateOf("") }

    // Read on every recomposition; `refresh` bumps after each action.
    val state = manager.installState
    val networkOn = SandboxSettings.networkEnabled(context)
    val storageMb = remember(refresh) { manager.store.storageBytes() / (1024.0 * 1024.0) }

    Column {
        Text("Environnement Linux isolé", style = MaterialTheme.typography.titleMedium)
        Text(
            "Un environnement Alpine Linux exécuté sur ce téléphone (moteur chroot-ng). " +
                "Les commandes sont exécutées localement ; les fichiers conservés dans l’espace de travail survivent à une réinitialisation.",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            "État : ${when (state) {
                SandboxManager.InstallState.NOT_INSTALLED -> "non installé"
                SandboxManager.InstallState.INSTALLING -> "installation…"
                SandboxManager.InstallState.READY -> "installé et prêt"
                SandboxManager.InstallState.BUSY -> "session en cours"
                SandboxManager.InstallState.FAILED -> "échec : ${manager.lastInstallError ?: "erreur inconnue"}"
            }}",
            modifier = Modifier.testTag("sandbox_status")
        )
        Text("Stockage : ${"%.1f".format(storageMb)} Mo")
        Text("Réseau : ${if (networkOn) "activé" else "désactivé"}")
        if (state == SandboxManager.InstallState.NOT_INSTALLED ||
            state == SandboxManager.InstallState.FAILED
        ) {
            TextButton(
                enabled = enabled && !busy,
                modifier = Modifier.testTag("sandbox_install"),
                onClick = {
                    busy = true
                    message = "Installation de l’environnement isolé…"
                    scope.launch(Dispatchers.IO) {
                        manager.ensureInstalled()
                        busy = false
                        refresh++
                        message = if (manager.installState == SandboxManager.InstallState.READY) {
                            "Environnement isolé installé."
                        } else {
                            "Échec de l’installation : ${manager.lastInstallError ?: "erreur inconnue"}"
                        }
                    }
                }
            ) { Text("Installer l’environnement isolé") }
        }
        TextButton(
            enabled = enabled && !busy,
            modifier = Modifier.testTag("sandbox_network_toggle"),
            onClick = {
                val next = !networkOn
                SandboxSettings.setNetworkEnabled(context, next)
                scope.launch(Dispatchers.IO) {
                    // Apply the guest-side default (DNS config) to match.
                    UserlandRootfs.applyNetworkingDefaults(context, next)
                }
                refresh++
                message = if (next) {
                    "Réseau activé : les nouvelles sessions isolées peuvent accéder au réseau."
                } else {
                    "Réseau désactivé : le moteur bloque l’accès réseau des nouvelles sessions isolées."
                }
            }
        ) { Text(if (networkOn) "Désactiver le réseau" else "Activer le réseau") }
        if (!confirmReset) {
            TextButton(
                enabled = enabled && !busy,
                modifier = Modifier.testTag("sandbox_reset"),
                onClick = { confirmReset = true }
            ) { Text("Réinitialiser l’environnement") }
        } else {
            Text(
                "La réinitialisation remplace immédiatement le système Linux par une nouvelle installation. Les fichiers de votre espace de travail sont conservés.",
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(
                enabled = enabled && !busy,
                modifier = Modifier.testTag("sandbox_reset_confirm"),
                onClick = {
                    confirmReset = false
                    busy = true
                    scope.launch(Dispatchers.IO) {
                        manager.reset()
                        busy = false
                        refresh++
                        message = if (manager.installState == SandboxManager.InstallState.READY ||
                            manager.installState == SandboxManager.InstallState.BUSY
                        ) {
                            "Environnement réinitialisé : nouveau système installé. L’espace de travail a été conservé."
                        } else {
                            "Environnement réinitialisé, mais la nouvelle installation a échoué : " +
                                (manager.lastInstallError ?: "erreur inconnue")
                        }
                    }
                }
            ) { Text("Réinitialiser — conserver l’espace de travail") }
            TextButton(
                enabled = enabled && !busy,
                onClick = { confirmReset = false }
            ) { Text("Annuler") }
        }
        if (!confirmClear) {
            TextButton(
                enabled = enabled && !busy,
                modifier = Modifier.testTag("sandbox_clear_workspace"),
                onClick = { confirmClear = true }
            ) { Text("Vider l’espace de travail") }
        } else {
            Text(
                "Vider l’espace de travail supprime tous les fichiers qu’il contient, y compris tous les projets de code " +
                    "et leurs versions enregistrées. Le système Linux est conservé.",
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(
                enabled = enabled && !busy,
                modifier = Modifier.testTag("sandbox_clear_workspace_confirm"),
                onClick = {
                    confirmClear = false
                    busy = true
                    scope.launch(Dispatchers.IO) {
                        manager.clearWorkspace()
                        busy = false
                        refresh++
                        message = "Espace de travail vidé."
                    }
                }
            ) { Text("Vider — supprimer les fichiers de l’espace de travail") }
            TextButton(
                enabled = enabled && !busy,
                onClick = { confirmClear = false }
            ) { Text("Annuler") }
        }
        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
        if (state == SandboxManager.InstallState.READY || state == SandboxManager.InstallState.BUSY) {
            // The free-form console (scope §12): type a command, run it,
            // read the raw output. The §14 proof list is executed through
            // this field; the fixed sequence below is a one-tap subset.
            OutlinedTextField(
                value = commandText,
                onValueChange = { commandText = it },
                enabled = enabled && !busy && !proofRunning,
                label = { Text("Commande à exécuter dans l’environnement isolé") },
                modifier = Modifier.testTag("sandbox_command_field").fillMaxWidth()
            )
            TextButton(
                enabled = enabled && !busy && !proofRunning && commandText.isNotBlank(),
                modifier = Modifier.testTag("sandbox_command_run"),
                onClick = {
                    val script = commandText
                    proofRunning = true
                    proofResults = "Exécution…"
                    scope.launch(Dispatchers.IO) {
                        val r = runner.runShellCommand(script)
                        proofResults = buildString {
                            appendLine("— $script")
                            appendLine(when {
                                r.error != null -> "échec du démarrage : ${r.error}"
                                r.timedOut -> "DÉLAI DÉPASSÉ après ${r.durationMs} ms (surveillance)"
                                else -> "code de sortie ${r.exitCode} en ${r.durationMs} ms"
                            })
                            append(r.output.trim().ifEmpty { "(aucune sortie)" })
                            if (r.truncated) append("\n(output truncated)")
                        }
                        proofRunning = false
                        refresh++
                    }
                }
            ) { Text("Exécuter la commande") }
            TextButton(
                enabled = enabled && !busy && !proofRunning,
                modifier = Modifier.testTag("sandbox_proof_run"),
                onClick = {
                    proofRunning = true
                    proofResults = "Vérification des tests…"
                    scope.launch(Dispatchers.IO) {
                        proofResults = runSandboxProofs(runner)
                        proofRunning = false
                        refresh++
                    }
                }
            ) { Text(if (proofRunning) "Vérification des tests…" else "Lancer les tests de validation") }
            if (proofResults.isNotBlank()) {
                Text(
                    proofResults,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("sandbox_proof_results")
                )
            }
        }
    }
}

/**
 * The Phase 1 proof console (scope §14): a fixed sequence of runs whose
 * results are shown verbatim — the checks a human verifies on the phone
 * (echo, workspace persistence, exit codes, the timeout watchdog, the
 * inherited-fd hygiene from review M-4, multi-exec pipelines from review
 * M-6, and the état du réseau under the current toggle). Nothing here
 * interprets beyond labeling: the output is the evidence.
 */
private fun runSandboxProofs(runner: SandboxRunner): String {
    fun line(label: String, script: String, timeoutMs: Long = SandboxRunner.DEFAULT_TIMEOUT_MS): String {
        val r = runner.runShellCommand(script, timeoutMs)
        val outcome = when {
            r.error != null -> "échec du démarrage : ${r.error}"
            r.timedOut -> "DÉLAI DÉPASSÉ après ${r.durationMs} ms (surveillance)"
            else -> "code de sortie ${r.exitCode} en ${r.durationMs} ms"
        }
        val body = r.output.trim().ifEmpty { "(aucune sortie)" }
        return "— $label: $outcome\n$body"
    }
    return listOf(
        line("echo", "echo sandbox-ok"),
        line("écriture et lecture dans l’espace de travail", "echo proof-line > /workspace/proof.txt && cat /workspace/proof.txt"),
        line("code de sortie 3", "exit 3"),
        line("surveillance du délai (limite de 2 s pour une attente de 30 s)", "sleep 30", timeoutMs = 2_000),
        line("descripteurs de fichiers ouverts dans l’environnement isolé (M-4 : uniquement PTY/entrée-sortie standard)", "ls /proc/self/fd"),
        line("chaîne de commandes multiples (M-6)", "echo a b c | tr ' ' '\\n' | wc -l && ls /bin | wc -l"),
        line("état du réseau", "ping -c 1 -W 2 1.1.1.1 2>&1 | head -2 || echo ping-failed")
    ).joinToString("\n")
}
