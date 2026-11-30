package com.battlesbudz.jarvis.v2.actions

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * M4 browser tasks: Android dispatch for the browse_* tools.
 *
 * Decorates any [MobileActionExecutor]: browse actions are handled here
 * against the [BrowserSession] and [BrowserBridge]; everything else
 * delegates untouched. Receipts stay honest: loads are reported as handed
 * off (never as verified reads), unavailability is reported instead of
 * claimed, and secret field values are never echoed.
 *
 * The D11 submission gate lives in [BrowserSession.confirmSubmit]: without
 * a live admission bound to the exact destination and field set,
 * browse_submit returns a needs-approval receipt naming the destination.
 * The approval UI calls [BrowserSession.admitSubmit]; that wiring is the
 * same seam as ScreenControlSession.admit (M1c/M1d).
 */
class AndroidBrowserExecutor(
    private val context: Context,
    private val delegate: MobileActionExecutor,
    private val session: BrowserSession = BrowserSession(),
    private val bridge: BrowserBridge = UnavailableBrowserBridge,
    private val onDiagnostic: (String) -> Unit = {},
) : MobileActionExecutor, SecretAwareExecutor {

    override fun execute(action: MobileAction): ExecutionResult = when (action) {
        is MobileAction.BrowseOpen -> browseOpen(action)
        is MobileAction.BrowseRead -> browseRead()
        is MobileAction.BrowseClick -> browseClick(action)
        is MobileAction.BrowseBack -> browseBack()
        is MobileAction.BrowseForward -> browseForward()
        is MobileAction.BrowseFill -> browseFill(action)
        is MobileAction.BrowseSubmit -> browseSubmit(action)
        is MobileAction.BrowseHandoff -> browseHandoff()
        is MobileAction.BrowseLogin -> browseLogin(action)
        else -> delegate.execute(action)
    }

    /** Reconcile a manual takeover before dispatch; non-null stops dispatch. */
    private fun reconcileTakeover(verb: String): ExecutionResult? {
        if (!session.isPausedForTakeover()) return null
        // The user was interacting: re-extract before comparing, so a DOM
        // the user changed is detected even without a page load.
        runCatching { bridge.refreshSnapshot() }
        return when (session.resumeTakeover(bridge.currentUrl(), bridge.snapshotFingerprint())) {
            TakeoverResume.Unchanged -> null
            TakeoverResume.NoPage -> null
            TakeoverResume.Changed -> {
                onDiagnostic("browse_$verb result=takeover_changed")
                reconcileSnapshot()
                ExecutionResult(
                    false,
                    "La page a changé pendant votre navigation. Je l’ai relue et écarté les anciennes cibles. " +
                        "Appelez browse_read pour obtenir la page à jour avant de continuer."
                )
            }
        }
    }

    /** Pull the bridge's latest snapshot into the session when it is new. */
    private fun reconcileSnapshot(): BrowserPage? = reconcileSnapshot(bridge.snapshot())

    /**
     * Pull [snapshot] into the session when it is new. The mutating path
     * passes the freshly extracted snapshot; reads reconcile the cached one.
     */
    private fun reconcileSnapshot(snapshot: BrowserPageSnapshot?): BrowserPage? {
        snapshot ?: return session.currentPage()
        val current = session.currentPage()
        if (current != null && current.url == snapshot.url &&
            session.fingerprintFor(current.pageToken) == snapshot.contentFingerprint
        ) {
            // Same URL and same contents: the page the model saw is still live.
            return current
        }
        return if (current != null && current.url == snapshot.url) {
            // Same URL, changed contents (SPA DOM replacement, takeover):
            // never reuse the stale page. The token rotates so approvals and
            // fills bound to the old DOM die; history is untouched because
            // the user did not navigate.
            session.adoptSnapshot(
                url = snapshot.url,
                title = snapshot.title,
                textExcerpt = snapshot.textExcerpt,
                links = snapshot.links,
                forms = snapshot.forms,
                fingerprint = snapshot.contentFingerprint
            )
        } else {
            val page = session.openPage(
                url = snapshot.url,
                title = snapshot.title,
                textExcerpt = snapshot.textExcerpt,
                links = snapshot.links,
                forms = snapshot.forms
            )
            session.noteFingerprint(snapshot.contentFingerprint)
            page
        }
    }

    /**
     * Mutating dispatches reconcile against a freshly extracted snapshot:
     * the approval gate must see the DOM it is about to act on.
     *
     * Fails closed: when the backend cannot re-extract (missing activity,
     * timeout), this returns null and the dispatch refuses — acting on the
     * cached snapshot would let a stale approval hit a replaced document.
     * The dispatch-time token check then validates the approved target
     * identity against the freshly reconciled page, atomically with the
     * dispatch decision: a document that no longer matches refuses.
     */
    private fun freshPage(): BrowserPage? {
        val fresh = runCatching { bridge.refreshSnapshot() }.getOrNull() ?: return null
        return reconcileSnapshot(fresh)
    }

    /** The backend could not re-read the live page: refuse the dispatch. */
    private fun refreshFailed(verb: String): ExecutionResult {
        onDiagnostic("browse_$verb result=refresh_failed")
        return ExecutionResult(
            false,
            "Le navigateur n’a pas pu relire la page actuelle ; aucune action n’a été effectuée. " +
                "Appelez browse_read pour obtenir la page à jour avant de continuer."
        )
    }

    /**
     * Pre-journal credential boundary: a browse_fill whose target field is
     * secret (or not yet known to the session) names its text argument, so
     * the pipeline journals the redacted copy and the secret never lands
     * on disk.
     *
     * The classification binds to the request's page token — the snapshot
     * the request was written against. Field ids are recycled across
     * documents, so a stale request (its token no longer matches the cached
     * page) must redact even when the NEW document's same-id field is
     * non-secret. Dispatch rejects the stale token afterwards, but the
     * journal write happens first — so fail closed here.
     */
    override fun secretArgumentKeys(request: ActionRequest): Set<String> {
        if (request.name != "browse_fill") return emptySet()
        val fieldId = request.arguments["field"] ?: return setOf("text")
        val page = session.currentPage() ?: return setOf("text")
        if (request.arguments["token"] != page.pageToken) return setOf("text")
        val field = page.findField(fieldId)
        // Redact unless the session positively knows the field is not secret.
        return if (field?.secret != false) setOf("text") else emptySet()
    }

    private fun bridgeUnavailable(verb: String): ExecutionResult {
        onDiagnostic("browse_$verb result=unavailable")
        return ExecutionResult(
            false,
            "Le navigateur intégré est indisponible pour le moment ; je n’ai pas pu effectuer l’action : $verb."
        )
    }

    private fun browseOpen(action: MobileAction.BrowseOpen): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("open")
        reconcileTakeover("open")?.let { return it }
        if (!bridge.open(action.url)) {
            onDiagnostic("browse_open result=rejected url=${action.url.take(80)}")
            return ExecutionResult(false, "Je n’ai pas pu ouvrir ${action.url}.")
        }
        // The load is handed off; the snapshot arrives asynchronously and the
        // next browse_read reconciles it. Report the handoff, never a read.
        val host = BrowserNavigationPolicy.hostOf(action.url) ?: action.url
        onDiagnostic("browse_open result=submitted host=$host")
        return ExecutionResult(true, "Ouverture de $host dans le navigateur intégré. Appelez browse_read pour lire la page.")
    }

    private fun browseRead(): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("read")
        reconcileTakeover("read")?.let { return it }
        val page = reconcileSnapshot()
            ?: return ExecutionResult(false, "Aucune page n’est encore ouverte dans le navigateur intégré.")
        onDiagnostic("browse_read result=page url=${page.url.take(80)} links=${page.links.size} forms=${page.forms.size}")
        return ExecutionResult(true, page.compactText())
    }

    private fun browseClick(action: MobileAction.BrowseClick): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("click")
        reconcileTakeover("click")?.let { return it }
        // The click dispatches against the live DOM, not the last read.
        // A refresh that cannot re-extract refuses: never click on stale data.
        freshPage() ?: return refreshFailed("click")
        return when (val outcome = session.clickLink(action.linkId, action.token)) {
            is ClickOutcome.Navigating -> {
                if (!bridge.clickLink(action.linkId)) {
                    onDiagnostic("browse_click result=bridge_rejected")
                    ExecutionResult(false, "Le navigateur n’a pas pu suivre ce lien.")
                } else {
                    onDiagnostic("browse_click result=submitted url=${outcome.url.take(80)}")
                    val host = BrowserNavigationPolicy.hostOf(outcome.url) ?: outcome.url
                    ExecutionResult(
                        true,
                        "Ouverture du lien vers $host. Appelez browse_read pour lire la nouvelle page."
                    )
                }
            }
            ClickOutcome.StaleToken ->
                ExecutionResult(false, "La page a changé ; la cible du lien n’est plus valide. Appelez browse_read pour obtenir les nouvelles cibles.")
            ClickOutcome.NoSuchLink ->
                ExecutionResult(false, "Le lien ${action.linkId} n’existe pas sur la page actuelle. Appelez browse_read pour obtenir les nouvelles cibles.")
            ClickOutcome.NoPage ->
                ExecutionResult(false, "Aucune page n’est encore ouverte dans le navigateur intégré.")
            ClickOutcome.Paused ->
                ExecutionResult(false, "En pause pendant que vous utilisez le navigateur.")
            is ClickOutcome.RejectedUrl ->
                ExecutionResult(ExecutionResult.Outcome.REJECTED_VALIDATION, outcome.reason)
        }
    }

    private fun browseBack(): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("back")
        reconcileTakeover("back")?.let { return it }
        val page = session.goBack()
            ?: return ExecutionResult(false, "Il n’y a pas de page précédente dans l’historique du navigateur.")
        bridge.open(page.url)
        onDiagnostic("browse_back result=page url=${page.url.take(80)}")
        return ExecutionResult(true, "Retour à ${page.title.ifBlank { page.url }}.")
    }

    private fun browseForward(): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("forward")
        reconcileTakeover("forward")?.let { return it }
        val page = session.goForward()
            ?: return ExecutionResult(false, "Il n’y a pas de page suivante dans l’historique du navigateur.")
        bridge.open(page.url)
        onDiagnostic("browse_forward result=page url=${page.url.take(80)}")
        return ExecutionResult(true, "Avance vers ${page.title.ifBlank { page.url }}.")
    }

    private fun browseFill(action: MobileAction.BrowseFill): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("fill")
        reconcileTakeover("fill")?.let { return it }
        // The fill dispatches against the live DOM, not the last read.
        // A refresh that cannot re-extract refuses: never fill on stale data.
        freshPage() ?: return refreshFailed("fill")
        return when (val outcome = session.fillField(action.fieldId, action.text, action.token)) {
            is FillOutcome.Filled -> {
                if (!bridge.fillField(action.fieldId, action.text)) {
                    onDiagnostic("browse_fill result=bridge_rejected")
                    ExecutionResult(false, "Le navigateur n’a pas pu remplir ce champ.")
                } else {
                    val page = session.currentPage()
                    val field = page?.findField(action.fieldId)
                    val label = if (field?.secret == true) "le champ du mot de passe"
                    else "\"${field?.label?.ifBlank { action.fieldId } ?: action.fieldId}\""
                    // Filling alone submits nothing; secret values are never echoed.
                    onDiagnostic("browse_fill result=filled field=${action.fieldId}")
                    ExecutionResult(true, "Champ « $label » rempli. Rien n’a été envoyé.")
                }
            }
            FillOutcome.StaleToken ->
                ExecutionResult(false, "La page a changé ; la cible du champ n’est plus valide. Appelez browse_read pour obtenir les nouvelles cibles.")
            FillOutcome.NoSuchField ->
                ExecutionResult(false, "Le champ ${action.fieldId} n’existe pas sur la page actuelle. Appelez browse_read pour obtenir les nouvelles cibles.")
            FillOutcome.NoPage ->
                ExecutionResult(false, "Aucune page n’est encore ouverte dans le navigateur intégré.")
            FillOutcome.Paused ->
                ExecutionResult(false, "En pause pendant que vous utilisez le navigateur.")
        }
    }

    private fun browseSubmit(action: MobileAction.BrowseSubmit): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("submit")
        reconcileTakeover("submit")?.let { return it }
        // The approval is verified against the live DOM, not the last read:
        // a same-URL replacement between approval and dispatch rotates the
        // token, so a stale approval can never submit. A refresh that cannot
        // re-extract refuses outright.
        freshPage() ?: return refreshFailed("submit")
        return when (val confirmation = session.confirmSubmit(action.token)) {
            is SubmitConfirmation.Confirmed -> {
                // Bind the approved target to the mutation dispatch: the
                // approved form's id and the document fingerprint the
                // approval saw. The backend validates both in-page before
                // touching the DOM; a replacement between the refresh and
                // the dispatch refuses with zero submission.
                val page = session.currentPage()
                val formId = page?.forms?.firstOrNull()?.id
                val fingerprint = page?.let { session.fingerprintFor(it.pageToken) }
                if (formId == null || fingerprint == null) {
                    onDiagnostic("browse_submit result=unverifiable_target")
                    return ExecutionResult(
                        false,
                        "Le navigateur n’a pas pu vérifier le formulaire approuvé ; rien n’a été envoyé."
                    )
                }
                if (!bridge.submitForm(BrowserSubmitTarget(formId, fingerprint))) {
                    onDiagnostic("browse_submit result=bridge_rejected")
                    ExecutionResult(false, "Le navigateur n’a pas pu envoyer le formulaire.")
                } else {
                    // The receipt names the destination and field summary;
                    // secret values are never echoed.
                    onDiagnostic("browse_submit result=submitted dest=${confirmation.destination.take(80)}")
                    ExecutionResult(true, "Formulaire envoyé (${confirmation.summary}).")
                }
            }
            is SubmitConfirmation.NeedsApproval -> {
                val proposal = confirmation.proposal
                val dest = proposal.destHostNote
                    ?: BrowserNavigationPolicy.hostOf(proposal.destination).toString()
                onDiagnostic("browse_submit result=needs_approval dest=${proposal.destination.take(80)}")
                ExecutionResult(
                    false,
                    "L’envoi de ce formulaire transmettrait ${proposal.fieldNames.joinToString()} " +
                        "à $dest. Approuvez l’envoi pour continuer ; aucune donnée n’a été transmise."
                )
            }
            SubmitConfirmation.StaleToken ->
                ExecutionResult(false, "La page a changé ; la demande d’envoi a expiré. Appelez browse_read pour relire la page.")
            SubmitConfirmation.NoForm ->
                ExecutionResult(false, "Cette page ne contient aucun formulaire à envoyer.")
            SubmitConfirmation.NoPage ->
                ExecutionResult(false, "Aucune page n’est encore ouverte dans le navigateur intégré.")
            SubmitConfirmation.Paused ->
                ExecutionResult(false, "En pause pendant que vous utilisez le navigateur.")
        }
    }

    private fun browseHandoff(): ExecutionResult {
        val url = session.currentPage()?.url ?: bridge.currentUrl()
            ?: return ExecutionResult(false, "Aucune page n’est ouverte à transférer.")
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            val host = BrowserNavigationPolicy.hostOf(url) ?: url
            onDiagnostic("browse_handoff result=submitted host=$host")
            ExecutionResult(true, "Ouverture de $host dans votre navigateur.")
        } catch (_: android.content.ActivityNotFoundException) {
            ExecutionResult(false, "Aucune application de navigateur n’est disponible pour ouvrir cette page.")
        }
    }

    private fun browseLogin(action: MobileAction.BrowseLogin): ExecutionResult {
        if (!bridge.isAvailable()) return bridgeUnavailable("login")
        reconcileTakeover("login")?.let { return it }
        // The login handoff targets the live DOM, not the last read.
        // A refresh that cannot re-extract refuses: never hand off stale data.
        freshPage() ?: return refreshFailed("login")
        val page = session.currentPage()
            ?: return ExecutionResult(false, "Aucune page n’est encore ouverte dans le navigateur intégré.")
        if (page.pageToken != action.token) {
            return ExecutionResult(
                false,
                "La page a changé ; la cible de connexion n’est plus valide. Appelez browse_read pour relire la page."
            )
        }
        val host = BrowserNavigationPolicy.hostOf(page.url)
        return when (val decision = BrowserCredentialPolicy.decide(host, page.hasLoginForm())) {
            is CredentialHandoffDecision.Rejected -> ExecutionResult(false, decision.reason)
            is CredentialHandoffDecision.Allowed -> when (bridge.requestCredentialFill(decision.host)) {
                CredentialFillOutcome.FILLED -> {
                    onDiagnostic("browse_login result=filled host=${decision.host}")
                    ExecutionResult(true, "Formulaire de connexion de ${decision.host} rempli.")
                }
                CredentialFillOutcome.NO_CREDENTIALS -> ExecutionResult(
                    // Neutral: the backend cannot tell "aucun identifiant enregistré" from
                    // "l’utilisateur a fermé la demande" — both leave the field
                    // empty, so neither may be claimed.
                    false, "Le gestionnaire de mots de passe n’a pas rempli les identifiants pour ${decision.host}."
                )
                CredentialFillOutcome.CANCELLED -> ExecutionResult(
                    false, "Le remplissage par le gestionnaire de mots de passe a été annulé ; aucun champ n’a été rempli."
                )
                CredentialFillOutcome.UNAVAILABLE -> ExecutionResult(
                    false, "Le gestionnaire de mots de passe est indisponible pour le moment."
                )
            }
        }
    }

    companion object {
        /** Honest unavailable backend: every call reports it instead of claiming effects. */
        val UnavailableBrowserBridge: BrowserBridge = object : BrowserBridge {
            override fun isAvailable(): Boolean = false
            override fun open(url: String): Boolean = false
            override fun snapshot(): BrowserPageSnapshot? = null
            override fun snapshotFingerprint(): String? = null
            override fun clickLink(id: String): Boolean = false
            override fun goBack(): Boolean = false
            override fun goForward(): Boolean = false
            override fun fillField(id: String, text: String): Boolean = false
            override fun submitForm(target: BrowserSubmitTarget): Boolean = false
            override fun requestCredentialFill(host: String): CredentialFillOutcome =
                CredentialFillOutcome.UNAVAILABLE
            override fun currentUrl(): String? = null
        }
    }
}
