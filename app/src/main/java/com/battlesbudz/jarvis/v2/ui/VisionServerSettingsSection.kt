package com.battlesbudz.jarvis.v2.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.battlesbudz.jarvis.v2.vision.PhoneVisionClient
import com.battlesbudz.jarvis.v2.vision.VisionServerSettings
import kotlinx.coroutines.launch

/**
 * Settings section for the Phone Inference app's localhost vision server.
 * Lives in the Settings dialog in [VoiceCallScreen], next to the other
 * input settings. Turning the server on makes the next chat photo go to
 * the server (POST /detect with the saved X-Vision-Token) instead of the
 * built-in in-process models. Default off.
 */
@Composable
internal fun VisionServerSettingsSection(enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var useServer by remember { mutableStateOf(VisionServerSettings.enabled(context)) }
    var token by remember { mutableStateOf(VisionServerSettings.token(context)) }
    var message by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    Column {
        Text("Serveur Phone Inference", style = MaterialTheme.typography.titleMedium)
        Text(
            "Envoyer les photos de la conversation à l’application Phone Inference de ce téléphone au lieu d’exécuter la vision " +
                "dans Faraday. Démarrez le serveur dans cette application, puis collez ici son jeton X-Vision-Token.",
            style = MaterialTheme.typography.bodySmall
        )
        Text("Source de vision : ${if (useServer) "Serveur Phone Inference" else "Intégrée (sur l’appareil)"}")
        TextButton(
            enabled = enabled,
            modifier = Modifier.testTag("vision_server_toggle"),
            onClick = {
                val next = !useServer
                VisionServerSettings.setEnabled(context, next)
                useServer = next
                message = if (next) {
                    "Le serveur Phone Inference traitera la prochaine photo que vous enverrez."
                } else {
                    "La vision intégrée traitera la prochaine photo que vous enverrez."
                }
            }
        ) { Text(if (useServer) "Utiliser la vision intégrée" else "Utiliser le serveur Phone Inference") }
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            enabled = enabled && !testing,
            label = { Text("X-Vision-Token") },
            modifier = Modifier.testTag("vision_server_token").fillMaxWidth()
        )
        TextButton(
            enabled = enabled && !testing,
            modifier = Modifier.testTag("vision_server_save_token"),
            onClick = {
                VisionServerSettings.setToken(context, token)
                message = "Jeton enregistré. Il sera utilisé lors du prochain envoi d’une photo au serveur."
            }
        ) { Text("Enregistrer le jeton") }
        TextButton(
            enabled = enabled && !testing,
            modifier = Modifier.testTag("vision_server_test"),
            onClick = {
                // Persist the token field first: the health check needs no token,
                // so a passing test was misleading when the token was typed but
                // never saved — the next photo would then fail for a missing token.
                // Use the normalized (trimmed) saved value for the detect test, matching
                // what photo turns read back.
                VisionServerSettings.setToken(context, token)
                val savedToken = VisionServerSettings.token(context)
                testing = true
                scope.launch {
                    try {
                        // Test reachability first: health needs no token. Only after
                        // confirming the server is up do we require the token for /detect.
                        val health = PhoneVisionClient().health()
                        if (savedToken.isBlank()) {
                            message = "Serveur accessible : ${health.model} (version ${health.version}). " +
                                "Le jeton est vide — collez le X-Vision-Token fourni par l’application Phone Inference. " +
                                "Il est nécessaire pour les photos, mais pas pour tester l’accessibilité du serveur."
                            return@launch
                        }
                        // Verify the full detect path with a 1x1 test image, not just /health.
                        // /health needs no token and does no inference; /detect is what photos use.
                        val testImage = android.util.Base64.decode(
                            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
                            android.util.Base64.DEFAULT
                        )
                        val snapshot = PhoneVisionClient().detect(testImage, savedToken)
                        message = "Serveur accessible : ${health.model} (version ${health.version}). " +
                            "Test de détection réussi (${snapshot.detections.size} détections, ${snapshot.totalMs.toLong()} ms). " +
                            "Jeton enregistré." +
                            if (useServer) " Les photos seront envoyées au serveur."
                            else " Activez « Utiliser le serveur Phone Inference » pour lui envoyer les photos."
                    } catch (error: Throwable) {
                        message = "Échec du test du serveur : ${error.message?.take(200) ?: "erreur inconnue"}"
                    } finally {
                        testing = false
                    }
                }
            }
        ) { Text(if (testing) "Test en cours…" else "Tester la connexion") }
        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
    }
}
