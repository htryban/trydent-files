package com.trydent.files.core.cloud.oauth

import com.trydent.files.BuildConfig

/** The OAuth cloud providers. Everything that differs between them on the sign-in side lives here. */
enum class CloudKind(
    val key: String,
    val label: String,
    val authorizeUrl: String,
    val tokenUrl: String,
    /** Redirect URI the user registers; Dropbox's is a loopback address, Microsoft's a private-use scheme. */
    val redirectUri: String,
    val scopes: String,
    val extraAuthParams: Map<String, String>,
    val keyName: String,
    val builtInId: String,
) {
    Dropbox(
        "dropbox", "Dropbox",
        "https://www.dropbox.com/oauth2/authorize", "https://api.dropboxapi.com/oauth2/token",
        "http://localhost:53139/", "",
        mapOf("token_access_type" to "offline"),
        "app key", BuildConfig.DROPBOX_APP_KEY,
    ),
    OneDrive(
        "onedrive", "OneDrive",
        "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
        "https://login.microsoftonline.com/common/oauth2/v2.0/token",
        "trydentfiles://oauth/onedrive", "offline_access Files.ReadWrite.All User.Read",
        mapOf("prompt" to "select_account"),
        "client id", BuildConfig.ONEDRIVE_CLIENT_ID,
    );

    /** Dropbox takes http://localhost redirects; the loopback port, or null for a scheme redirect. */
    val loopbackPort: Int? get() = if (redirectUri.startsWith("http://localhost:")) 53139 else null

    /** Short steps for the "needs an app key" dialog. */
    val setupSteps: List<String>
        get() = when (this) {
            Dropbox -> listOf(
                "Open dropbox.com/developers/apps and tap Create app.",
                "Choose Scoped access, then Full Dropbox, and give it any name.",
                "Permissions tab: tick account_info.read, files.metadata.read, files.metadata.write, files.content.read and files.content.write, then Submit.",
                "Settings tab: under Redirect URIs add $redirectUri and press Add.",
                "Copy the App key from the Settings tab and paste it below.",
            )
            OneDrive -> listOf(
                "Open entra.microsoft.com › App registrations › New registration.",
                "Accounts: choose personal Microsoft accounts and any organizational directory.",
                "Redirect URI: platform Mobile and desktop applications (Public client), custom URI $redirectUri.",
                "API permissions: Microsoft Graph, delegated: Files.ReadWrite.All, User.Read, offline_access.",
                "Copy the Application (client) ID from the Overview page and paste it below.",
            )
        }

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

/** Debug hook: a provider whose sign-in the Network screen should start ("cloudsignin:<provider>"). */
object CloudDebug {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<CloudKind?>(null)
}
