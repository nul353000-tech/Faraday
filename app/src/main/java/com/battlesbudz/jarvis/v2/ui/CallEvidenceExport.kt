package com.battlesbudz.jarvis.v2.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.battlesbudz.jarvis.v2.voice.LiveCallAudioEvidence
import kotlinx.coroutines.*
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Call evidence is supplied by composition; rendering has no authority to locate the runtime. */
internal data class CallEvidenceSnapshot(val report: String, val audio: LiveCallAudioEvidence.Export?)
internal data class CallEvidenceActions(
    val armAudio: () -> Unit,
    val clearAudio: () -> Unit,
    val snapshot: () -> CallEvidenceSnapshot,
)

/** Snapshot the latest call report and optional bounded audio sample before opening the document picker. */
@Composable
internal fun CallEvidenceExport(actions: CallEvidenceActions, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var pendingAudio by remember { mutableStateOf<LiveCallAudioEvidence.Export?>(null) }
    var status by remember { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val report = pending
        val audio = pendingAudio
        pending = null
        pendingAudio = null
        if (uri != null && report != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    writeCallEvidenceZip(CallEvidenceSnapshot(report, audio),
                        checkNotNull(context.contentResolver.openOutputStream(uri)))
                }
                status = "Archive ZIP du test d’appel enregistrée."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { status = "Échec de l’enregistrement : ${error.message}" }
        }
    }
    Text("Le diagnostic audio est désactivé par défaut. L’enregistrement conserve temporairement en mémoire un échantillon limité, y compris les paroles proches : jusqu’à 800 Ko par flux et 4 Mo au total. Les données audio les plus anciennes peuvent être supprimées ; il ne s’agit pas d’un enregistrement intégral de l’appel. L’audio n’est écrit dans un fichier que lors de l’exportation.", style = MaterialTheme.typography.bodySmall)
    TextButton(enabled = enabled, onClick = {
        actions.armAudio()
        pending = null
        pendingAudio = null
        status = "Le prochain appel conservera un échantillon audio limité en mémoire. Exportez-le après avoir terminé l’appel."
    }) { Text("Enregistrer l’audio du prochain appel à des fins de diagnostic") }
    TextButton(enabled = enabled, onClick = {
        actions.clearAudio()
        pending = null
        pendingAudio = null
        status = "Données audio de diagnostic effacées ; enregistrement désactivé."
    }) { Text("Effacer l’audio de diagnostic") }
    TextButton(enabled = enabled, onClick = {
        val snapshot = actions.snapshot()
        pendingAudio = snapshot.audio
        pending = snapshot.report
        try {
            save.launch("jarvis-call-echo-${System.currentTimeMillis()}.zip")
        } catch (error: Exception) {
            pending = null
            pendingAudio = null
            status = "Échec de l’enregistrement : ${error.message}"
        }
    }) { Text("Enregistrer la dernière archive ZIP du test d’appel") }
    if (status.isNotEmpty()) Text(status)
}

/** The export contains only the frozen, explicitly requested sample, never an implicit recording. */
internal fun writeCallEvidenceZip(snapshot: CallEvidenceSnapshot, output: OutputStream) {
    ZipOutputStream(output).use { zip ->
        zip.putNextEntry(ZipEntry("report.txt"))
        zip.write(snapshot.report.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        snapshot.audio?.let { audio ->
            zip.putNextEntry(ZipEntry("audio-evidence.txt"))
            zip.write(audio.report.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            audio.files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
        }
    }
}
