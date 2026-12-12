package com.trydent.files.core.cloud.drive

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

/** Google Play services can't see this app: an app-hiding module hides it (root apps, on a rooted phone). */
class PlayServicesBlind : FsException(
    "Google Play services can't see this app. If an app-hiding module (such as Hide My Applist) hides " +
        "root apps from Play services, let Play services see Trydent Files, or sign in through microG.",
)

/** Google said yes, but only after the user confirms on screen (first use, or the grant lapsed). */
class DriveSignInNeeded(val email: String) :
    FsException("Sign in to Google Drive again to open $email")

/**
 * Access tokens for Drive through Google Play services' Authorization API. Play services
 * matches this app to its Google Cloud OAuth client by package name and signing key, so
 * the app carries no client id or secret. Tokens last an hour; Play services hands out a
 * fresh one silently for as long as the user's grant stands.
 */
class DriveAuth(context: Context) {
    private val app = context.applicationContext
    private val client get() = Identity.getAuthorizationClient(app)
    private val tokens = ConcurrentHashMap<String, Pair<String, Long>>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun request(email: String?, pickAccount: Boolean): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE)))
            .apply {
                if (email != null) setAccount(Account(email, "com.google"))
                if (pickAccount) setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
            }
            .build()

    /**
     * Starts authorizing, for a new account ([email] null: Google shows its account picker) or
     * to renew one. The result either carries a token or a screen to show the user.
     */
    suspend fun begin(email: String?): AuthorizationResult = try {
        client.authorize(request(email, pickAccount = email == null)).await()
    } catch (e: ApiException) {
        if (e.statusCode == CommonStatusCodes.API_NOT_CONNECTED) throw PlayServicesBlind()
        throw FsException(explain(e), e)
    }

    /** Reads what the screen from [begin] returned. */
    fun finish(data: Intent?): AuthorizationResult = try {
        client.getAuthorizationResultFromIntent(data)
    } catch (e: ApiException) {
        throw FsException(explain(e), e)
    }

    /** A token for [email]: cached for most of its hour, renewed silently by Play services after that. */
    suspend fun token(email: String): String {
        cached(email)?.let { return it }
        return locks.getOrPut(email) { Mutex() }.withLock {
            cached(email) ?: run {
                val r = begin(email)
                val token = r.accessToken
                if (r.hasResolution() || token == null) throw DriveSignInNeeded(email)
                remember(email, token)
                token
            }
        }
    }

    private fun cached(email: String) = tokens[email]?.takeIf { System.currentTimeMillis() < it.second }?.first

    fun remember(email: String, token: String) {
        tokens[email] = token to System.currentTimeMillis() + 45 * 60_000L
    }

    /** Tokens for one account. */
    fun source(email: String) = object : TokenSource {
        override suspend fun token() = this@DriveAuth.token(email)
        override suspend fun invalidate(token: String) = this@DriveAuth.invalidate(email, token)
    }

    /** Drive turned [token] down (401): drop it everywhere, so the next call gets a new one. */
    suspend fun invalidate(email: String, token: String) {
        tokens[email]?.let { if (it.first == token) tokens.remove(email, it) }
        runCatching { client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
    }

    /** Takes back this app's access to [email]'s Drive. */
    suspend fun revoke(email: String) {
        tokens.remove(email)?.let { (t, _) -> runCatching { client.clearToken(ClearTokenRequest.builder().setToken(t).build()).await() } }
        runCatching {
            client.revokeAccess(
                RevokeAccessRequest.builder().setAccount(Account(email, "com.google")).setScopes(listOf(Scope(SCOPE))).build(),
            ).await()
        }
    }

    private fun explain(e: ApiException): String = when (e.statusCode) {
        CommonStatusCodes.DEVELOPER_ERROR ->
            "Google doesn't know this app yet. Its OAuth client (Android, package ${app.packageName}, this build's " +
                "signing key) has to be set up in a Google Cloud project with the Drive API turned on."
        CommonStatusCodes.NETWORK_ERROR -> "No connection to Google"
        CommonStatusCodes.CANCELED -> "Sign-in cancelled"
        else -> "Google sign-in failed (${CommonStatusCodes.getStatusCodeString(e.statusCode)})"
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive"
    }
}
