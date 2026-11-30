package com.battlesbudz.jarvis.v2.actions

/**
 * M3 settings projection for ecosystem providers (D36, T16, T17): every
 * known provider is listed with an honest availability state and a
 * plain-language explanation. Unavailable providers explain why — the UI
 * never implies a provider works when it does not.
 *
 * Provider exposure to the model stays disabled until M7; that boundary is
 * stated on the rows themselves.
 */
data class ProviderSettingsRow(
    val id: String,
    val displayName: String,
    val kind: String,
    /** available, connected, unavailable, denied, disabled, not configured, blocked. */
    val state: String,
    val explanation: String
)

object ProviderSettings {
    fun rows(
        appFunctions: ProviderRegistry,
        mcp: McpRegistry,
        platform: AppFunctionPlatformStatus?
    ): List<ProviderSettingsRow> {
        val rows = arrayListOf<ProviderSettingsRow>()
        if (platform != null) {
            val accessLabel = if (platform.accessMethod == DiscoveryAccessMethod.ORDINARY_APP) "application ordinaire" else "ADB"
            rows += ProviderSettingsRow(
                id = "appfunctions-platform",
                displayName = "AppFunctions",
                kind = "AppFunctions",
                state = if (platform.providersFound > 0) "available" else "unavailable",
                explanation =  "${platform.note} (Découverte via l’accès $accessLabel.) " +
                    "Les outils de ce fournisseur resteront masqués au modèle jusqu’à une prochaine étape.")
        }
        for (provider in appFunctions.providerIds()) {
            val functions = appFunctions.functionsOf(provider)
            rows += ProviderSettingsRow(
                id = "provider:${provider.id}",
                displayName = provider.id,
                kind = "AppFunctions",
                state = if (functions.isEmpty()) "unavailable" else "available",
                explanation = if (functions.isEmpty())
                    "Aucune fonction détectée pour ce fournisseur."
                else
                    "${functions.size} fonction(s) détectée(s). L’accès du modèle restera désactivé jusqu’à une prochaine étape.")
        }
        val servers = mcp.all()
        if (servers.isEmpty()) {
            rows += ProviderSettingsRow(
                id = "mcp",
                displayName = "Serveurs MCP",
                kind = "MCP",
                state = "not configured",
                explanation = "Aucun serveur MCP n’est connecté. Ajoutez une adresse de serveur ci-dessous pour vous connecter ; " +
                    "seuls les outils gratuits sont activés par défaut, et un tarif inconnu n’est jamais considéré comme gratuit.")
        }
        for (server in servers) {
            rows += ProviderSettingsRow(
                id = "mcp:${server.config.id}",
                displayName = server.config.name,
                kind = "MCP",
                state = server.state.name.lowercase(),
                explanation = server.explanation
            )
        }
        return rows
    }
}
