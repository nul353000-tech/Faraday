package com.battlesbudz.jarvis.v2.actions

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.SystemClock
import android.view.KeyEvent
import com.battlesbudz.jarvis.v2.vision.NativeVisionScreenshotAnalyzer
import kotlin.math.round

class AndroidMobileActionExecutor(
    private val context: Context,
    private val canLaunchDirectly: () -> Boolean = { false },
    private val onDiagnostic: (String) -> Unit = {},
    private val screenBridge: ScreenBridge = ScreenControlService.bridge(context),
    val screenSession: ScreenControlSession = ScreenControlService.sharedSession,
    /**
     * Scheduling bridge behind create_reminder/show_schedule. Defaults to the
     * context itself when it implements [ReminderScheduling] (JarvisRuntime
     * does), so production call sites need no changes; journeys pass an
     * explicit coordinator over a scratch store.
     */
    reminderScheduling: ReminderScheduling? = null,
    /**
     * Sandbox Phase 2 bridge behind run_in_sandbox. Supplied by the runtime
     * composition root (JarvisRuntime) and backed by the Phase 1
     * SandboxRunner; it blocks for the run's duration and returns the
     * shaped receipt (exit code + capped output). Null means the sandbox
     * path is not installed in this executor and the action fails closed
     * with an honest receipt, exactly like the browse actions below.
     */
    private val sandboxRun: ((String) -> ExecutionResult)? = null,
    private val webReadTools: WebReadTools = WebReadTools(),
    /**
     * Background-launch seams (finding 3): injectable so the route matrix
     * and the visibility observation are unit-testable. Defaults are the
     * production Android checks.
     */
    private val assistantBindingAvailable: () -> Boolean = {
        com.battlesbudz.jarvis.v2.assistant.JarvisInteractionService.isSelected(context)
    },
    private val assistantLaunch: (Intent, String) -> ExecutionResult? = { intent, label ->
        com.battlesbudz.jarvis.v2.assistant.JarvisInteractionService.launch(context, intent, label)
    },
    private val overlayExempt: () -> Boolean = {
        android.provider.Settings.canDrawOverlays(context)
    },
    /**
     * Screenshot+vision launch verification (Battles 2026-10-15). Default
     * is the production verifier: foreground package + screenshot from
     * the accessibility-service bridge, analyzed by the existing
     * NativeVision stack. Tests inject their own verifier (e.g. UiDevice
     * capture + the same analyzer). There is no clean-return heuristic:
     * a clean startActivity return never verifies a launch.
     */
    private val launchVerifier: LaunchVerifier = ScreenshotLaunchVerifier(
        observationAvailable = { screenBridge.isAvailable() },
        foregroundPackage = { screenBridge.foregroundPackage() },
        captureScreenshot = { screenBridge.captureScreenshot() },
        analyzeScreenshot = { bytes -> NativeVisionScreenshotAnalyzer(context.assets).analyze(bytes) },
        onDiagnostic = onDiagnostic
    ),
) : MobileActionExecutor {
    private val scheduling: ReminderScheduling? = reminderScheduling ?: (context as? ReminderScheduling)
    private val appResolver = InstalledAppResolver(context)
    override fun execute(action: MobileAction): ExecutionResult = when (action) {
        MobileAction.ReadBattery -> {
            val batteryManager = context.getSystemService(BatteryManager::class.java)
            val percent = batteryManager?.getIntProperty(
                BatteryManager.BATTERY_PROPERTY_CAPACITY
            )
            if (percent == null || percent !in 0..100) {
                ExecutionResult(false, "L’état de la batterie est indisponible.")
            } else {
                ExecutionResult.battery(percent)
            }
        }
        is MobileAction.SetVolume -> {
            val audioManager = context.getSystemService(AudioManager::class.java)
            val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
            if (max == 0) {
                ExecutionResult(false, "Le volume multimédia est indisponible.")
            } else {
                val target = round(max * action.level / 100.0).toInt()
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                val actual = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (actual != target) {
                    ExecutionResult(false, "Android n’a pas appliqué le niveau de volume multimédia demandé.")
                } else {
                    ExecutionResult(true, "Volume multimédia réglé à ${action.level} %.")
                }
            }
        }
        is MobileAction.OpenApp -> when (val resolution = appResolver.resolve(
            action.appName,
            action.packageNameHint
        )) {
            is AppResolution.NotFound ->
                ExecutionResult(false, "Je n’ai trouvé aucune application installée nommée ${resolution.requestedName}.")
            is AppResolution.Ambiguous ->
                ExecutionResult(
                    false,
                    "Plusieurs applications correspondent à ${resolution.requestedName} : " +
                        resolution.matches.joinToString { it.label } +
                        ". Veuillez préciser laquelle vous souhaitez ouvrir."
                )
            is AppResolution.Found -> {
                val launchIntent = Intent().setClassName(
                    resolution.app.packageName,
                    resolution.app.activityName
                )
                // Background-launch reporting (finding 3): the route,
                // refusal, platform verdict and foreground observation are
                // reported distinctly — never an inferred "Android blocked"
                // diagnosis.
                launchViaRoute(launchIntent, resolution.app.label, resolution.app.packageName)
            }
        }
        is MobileAction.MediaControl -> {
            val audioManager = context.getSystemService(AudioManager::class.java)
            if (audioManager == null) {
                ExecutionResult(false, "Le contrôle multimédia est indisponible.")
            } else {
                val keyCode = when (action.action) {
                    MediaControlAction.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
                    MediaControlAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
                    MediaControlAction.TOGGLE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    MediaControlAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                    MediaControlAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                }
                val eventTime = SystemClock.uptimeMillis()
                audioManager.dispatchMediaKeyEvent(
                    KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0)
                )
                audioManager.dispatchMediaKeyEvent(
                    KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0)
                )
                // The key event is dispatched to the active media session; Android does
                // not report whether a session consumed it, so the receipt describes the
                // dispatch honestly rather than claiming a playback state change.
                ExecutionResult(
                    true,
                    "Commande « ${action.action.label} » envoyée à la session multimédia active."
                )
            }
        }
        is MobileAction.OpenWebsite -> dispatchViewIntent(
            Intent(Intent.ACTION_VIEW, Uri.parse(action.url)),
            label = action.url
        )
        is MobileAction.WebFetch -> {
            onDiagnostic("web_fetch url_host=${runCatching { java.net.URI(action.url).host }.getOrNull() ?: "invalid"}")
            ExecutionResult(true, webReadTools.fetch(action.url))
        }
        is MobileAction.WebSearch -> {
            onDiagnostic("web_search query_chars=${action.query.length}")
            ExecutionResult(true, webReadTools.search(action.query))
        }
        is MobileAction.OpenSettings -> dispatchViewIntent(
            Intent(action.screen.intentAction),
            label = "Paramètres : ${action.screen.label}"
        )
        is MobileAction.Navigate -> dispatchViewIntent(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://www.google.com/maps/dir/?api=1&destination=" +
                        Uri.encode(action.destination)
                )
            ),
            label = action.destination
        )
        MobileAction.ScreenObserve -> observeScreen()
        is MobileAction.ScreenTap -> dispatchScreenMutation(
            verb = "tap",
            targetId = action.targetId,
            token = action.token,
            requireNode = { node ->
                if (!node.clickable) "Cible ${node.id} (\"${node.label}\") ne peut pas être activée. " +
                    "Choisissez un bouton dans le dernier résultat de screen_observe." else null
            },
            perform = { bridge, node -> bridge.tap(node) },
            successText = { node -> "Élément « ${node.label} » activé." }
        )
        is MobileAction.ScreenScroll -> dispatchScreenMutation(
            verb = "scroll ${action.direction.key}",
            targetId = action.targetId,
            token = action.token,
            requireNode = { node ->
                if (!node.scrollable) "Cible ${node.id} (\"${node.label}\") ne peut pas défiler. " +
                    "Choisissez une liste dans le dernier résultat de screen_observe." else null
            },
            perform = { bridge, node -> bridge.scroll(node, action.direction) },
            successText = { node -> "Défilement effectué : \"${node.label}\" ${action.direction.key}." }
        )
        is MobileAction.ScreenType -> dispatchScreenMutation(
            verb = "type into",
            targetId = action.targetId,
            token = action.token,
            requireNode = { node ->
                if (!node.editable) "La cible ${node.id} (\"${node.label}\") n’est pas un champ modifiable. " +
                    "Choisissez un champ dans le dernier résultat de screen_observe." else null
            },
            perform = { bridge, node -> bridge.type(node, action.text) },
            successText = { node -> "Texte saisi dans \"${node.label}\"." }
        )
        is MobileAction.CreateReminder -> {
            val bridge = scheduling
            if (bridge == null) {
                onDiagnostic("create_reminder result=unavailable reason=no_scheduling_bridge")
                ExecutionResult(false, "Les rappels sont indisponibles pour le moment ; rien n’a été programmé.")
            } else {
                val result = bridge.createReminder(action.message, action.atMs)
                onDiagnostic("create_reminder result=${result.succeeded} message=${result.message.take(80)}")
                result
            }
        }
        is MobileAction.ShowSchedule -> {
            val bridge = scheduling
            if (bridge == null) {
                onDiagnostic("show_schedule result=unavailable reason=no_scheduling_bridge")
                ExecutionResult(false, "Je n’ai pas pu consulter le planning pour le moment.")
            } else {
                bridge.describeSchedule()
            }
        }
        is MobileAction.RunInSandbox -> {
            val bridge = sandboxRun
            if (bridge == null) {
                onDiagnostic("run_in_sandbox result=unavailable reason=no_sandbox_bridge")
                ExecutionResult(false, "L’environnement isolé n’est pas relié à ce parcours d’action ; aucune commande n’a été exécutée.")
            } else {
                // Blocking run (up to the D4 timeout); the pipeline invokes
                // the executor off the main thread.
                val result = bridge(action.command)
                onDiagnostic("run_in_sandbox result=${result.succeeded} message=${result.message.take(80)}")
                result
            }
        }
        is MobileAction.PostNotification -> {
            val posted = ReminderNotification.post(context, action.title, action.text)
            onDiagnostic("post_notification result=$posted title=${action.title.take(40)}")
            if (posted) ExecutionResult(true, "Notification de rappel affichée.")
            else ExecutionResult(false,
                "Je n’ai pas pu afficher la notification de rappel : les notifications sont désactivées ou l’autorisation a été refusée.")
        }
        // Browse actions are owned by AndroidBrowserExecutor, which decorates this
        // executor in the runtime composition root. Reaching here means the decorator
        // is absent, so fail closed with an honest receipt instead of dropping the action.
        else -> ExecutionResult(
            false,
            "Le navigateur intégré n’est pas relié à ce parcours d’action ; je n’ai pas pu effectuer cette opération."
        )
    }

    /**
     * One background-launch decision for app and view intents. The four
     * outcomes are reported distinctly: local refusal (Jarvis never asked
     * Android), submitted/unverified request (handed to the platform, never
     * promoted to success), platform rejection (startActivity threw), and
     * screenshot+vision verification (opening confirmed by foreground
     * observation, screenshot capture, and vision analysis — the only
     * verified launch).
     */
    private fun launchViaRoute(intent: Intent, label: String, observePackage: String?): ExecutionResult {
        val visible = canLaunchDirectly()
        val bindingAvailable = assistantBindingAvailable()
        val route = resolveBackgroundLaunchRoute(visible, bindingAvailable, overlayExempt())
        onDiagnostic("App launch route=${route.name.lowercase()} visible=$visible binding=$bindingAvailable label=$label")
        return when (route) {
            BackgroundLaunchRoute.SELECTED_ASSISTANT -> {
                val result = assistantLaunch(intent, label)
                if (result != null) return result
                // The binding was unavailable after all: fall through to the
                // remaining routes rather than misreporting a refusal.
                onDiagnostic("App launch route=assistant_binding_unavailable label=$label")
                launchDirectOrRefuse(intent, label, observePackage, visible)
            }
            BackgroundLaunchRoute.DIRECT, BackgroundLaunchRoute.OVERLAY_EXEMPT ->
                submitLaunch(intent, label, observePackage, route)
            BackgroundLaunchRoute.NONE -> {
                onDiagnostic("App launch result=local_refusal visible=$visible label=$label")
                backgroundLaunchRefusal(label)
            }
        }
    }

    /** Non-assistant routes after the binding proved unavailable: direct, overlay-exempt, or local refusal. */
    private fun launchDirectOrRefuse(
        intent: Intent,
        label: String,
        observePackage: String?,
        visible: Boolean
    ): ExecutionResult {
        val route = resolveBackgroundLaunchRoute(visible, assistantBindingAvailable = false, overlayExempt = overlayExempt())
        return when (route) {
            BackgroundLaunchRoute.DIRECT, BackgroundLaunchRoute.OVERLAY_EXEMPT ->
                submitLaunch(intent, label, observePackage, route)
            else -> {
                onDiagnostic("App launch result=local_refusal visible=$visible label=$label")
                backgroundLaunchRefusal(label)
            }
        }
    }

    /**
     * Fire a NEW_TASK launch and verify it with screenshot+vision
     * (Battles 2026-10-15). Callers must only reach this when the launch
     * is eligible: the activity is visible or a background-activity-start
     * exemption applies. startActivity returns void, so a clean return is
     * only a submitted request — the launch counts as verified only when
     * the injected verifier confirms it (foreground package observed, a
     * real post-launch screenshot captured, NativeVision analysis ran
     * over non-blank pixels). An unverified launch stays unknown
     * completion: the journal records it as unconfirmed, the workflow
     * engine stops without repeating it, and success-dependent steps never
     * inherit its success. Only the caught rejections are reported as
     * platform rejections; silent background drops surface as
     * submitted-but-unconfirmed, never as success.
     */
    private fun submitLaunch(
        intent: Intent,
        label: String,
        observePackage: String?,
        route: BackgroundLaunchRoute
    ): ExecutionResult = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        onDiagnostic("App launch route=${route.name.lowercase()} label=$label result=submitted")
        // A clean return verifies nothing. The verifier is the only path
        // to a verified launch: wait ~1s, screenshot, vision analysis.
        // When capture/observation is unavailable it reports unconfirmed,
        // never a false success.
        val verification = launchVerifier.verify(observePackage, label)
        onDiagnostic("App launch route=${route.name.lowercase()} label=$label verification=$verification")
        verifiedLaunchReceipt(label, route, platformError = null, verification = verification)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: android.content.ActivityNotFoundException) {
        onDiagnostic("App launch result=platform_rejected type=ActivityNotFoundException label=$label")
        verifiedLaunchReceipt(label, route,
            platformError = error.message ?: "Android a refusé le lancement.")
    } catch (error: SecurityException) {
        onDiagnostic("App launch result=platform_rejected type=SecurityException label=$label")
        verifiedLaunchReceipt(label, route,
            platformError = error.message ?: "Android a refusé le lancement.")
    }

    /**
     * Dispatch a view intent through the same launch path as OpenApp: the
     * assistant service when the activity is not visible, otherwise a direct
     * or exemption-backed startActivity. A background launch with no
     * supported route is a local refusal, never an optimistic "requested"
     * success.
     *
     * A verified launch proves only that the handler opened, never that the
     * requested URL, settings screen, or destination opened — so the result
     * goes through [viewIntentReceipt], which keeps a verified handler-open
     * at UNKNOWN_COMPLETION instead of reporting "Opening/Showing
     * directions" as a completed destination.
     */
    private fun dispatchViewIntent(
        intent: Intent,
        label: String
    ): ExecutionResult {
        val observePackage = intent.resolveActivity(context.packageManager)?.packageName
        val result = launchViaRoute(intent, label, observePackage)
        return viewIntentReceipt(result, label)
    }

    /**
     * M1c screen observation. Read-only: needs no session grant, but every
     * observation rotates the token that later mutations must present.
     */
    private fun observeScreen(): ExecutionResult {
        if (!screenBridge.isAvailable()) {
            onDiagnostic("screen_observe result=unavailable")
            return ExecutionResult(
                false,
                "L’observation de l’écran est indisponible. Activez le contrôle de l’écran de Jarvis " +
                    "dans les paramètres d’accessibilité Android, puis réessayez."
            )
        }
        val observation = screenBridge.observe()
        if (observation == null) {
            onDiagnostic("screen_observe result=empty")
            return ExecutionResult(false, "Je n’ai pas pu lire l’écran actuel. Aucun appui ni aucune saisie n’a été effectué.")
        }
        val token = screenSession.recordObservation(observation)
        onDiagnostic("screen_observe result=observed nodes=${observation.nodes.size} pkg=${observation.packageName}")
        return ExecutionResult(true, observation.compactText(token))
    }

    /**
     * M1c screen mutation with verified targets. The session gate enforces the
     * grant (D23), user-touch pause with re-observe resume (T06), and the stop
     * request; [ScreenControlSession.verifyTarget] rejects stale tokens/targets
     * and the bridge re-verifies the live node before dispatching.
     */
    private fun dispatchScreenMutation(
        verb: String,
        targetId: String,
        token: String,
        requireNode: (ScreenNode) -> String?,
        perform: (ScreenBridge, ScreenNode) -> Boolean,
        successText: (ScreenNode) -> String
    ): ExecutionResult {
        val verbLabel = when (verb) {
            "tap" -> "appuyer sur un élément"
            "scroll up" -> "faire défiler vers le haut"
            "scroll down" -> "faire défiler vers le bas"
            "type into" -> "saisir du texte"
            else -> verb
        }
        when (screenSession.dispatchGate()) {
            DispatchGate.Stopped ->
                return ExecutionResult(false, "La tâche de contrôle de l’écran a été arrêtée.")
            DispatchGate.NeedsAdmission ->
                return ExecutionResult(
                    false,
                    "Le contrôle de l’écran nécessite votre approbation avant que je puisse effectuer cette action : $verbLabel. " +
                        "Approuvez d’abord la tâche."
                )
            DispatchGate.Paused ->
                return ExecutionResult(
                    false,
                    "En pause pendant que vous touchez l’écran. Je l’observerai à nouveau " +
                        "et reprendrai lorsque vous aurez terminé."
                )
            DispatchGate.ResumeReobserve -> {
                // Idle resume re-observes the changed screen without a countdown
                // (T06). The token rotates, so the caller's token is now stale by
                // design and the mutation below is rejected as stale.
                val fresh = screenBridge.observe()
                if (fresh == null) {
                    return ExecutionResult(false, "Je n’ai pas pu lire l’écran après que vous avez cessé de le toucher.")
                }
                screenSession.recordObservation(fresh)
                onDiagnostic("screen_$verb result=reobserved nodes=${fresh.nodes.size} pkg=${fresh.packageName}")
            }
            DispatchGate.Allowed -> Unit
        }
        val liveWindowIdentity = screenBridge.currentWindowIdentity()
        // The approval binds to the observed content generation: the live
        // generation must still match, or the window's content changed since
        // the observation and the dispatch fails closed. Verified.node also
        // carries this expected generation to the bridge's final same-root
        // check; this preliminary read can never authorize a later root.
        val node = when (val verified = screenSession.verifyTarget(
            targetId, token, liveWindowIdentity, screenBridge.currentContentFingerprint(), requireNode
        )) {
            is TargetVerification.Verified -> verified.node
            is TargetVerification.Rejected -> {
                onDiagnostic("screen_$verb result=rejected reason=${verified.reason.take(80)}")
                return ExecutionResult(false, verified.reason)
            }
        }
        onDiagnostic("screen_$verb target=$targetId label=\"${node.label}\"")
        val completed = try {
            perform(screenBridge, node)
        } catch (_: SecurityException) {
            return ExecutionResult(
                ExecutionResult.Outcome.DENIED_PERMISSION,
                "Android a refusé l’action sur l’écran : $verbLabel."
            )
        }
        // performAction returns whether Android performed the action, so the
        // receipt reports the real outcome instead of claiming success.
        return if (completed) ExecutionResult(true, successText(node))
        else ExecutionResult(
            false,
            "Je n’ai pas pu effectuer cette action sur « ${node.label} » (action : $verbLabel) — l’écran a peut-être changé. " +
                "Appelez à nouveau screen_observe pour obtenir les nouvelles cibles."
        )
    }
}
