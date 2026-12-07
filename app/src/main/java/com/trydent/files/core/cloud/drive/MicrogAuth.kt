package com.trydent.files.core.cloud.drive

import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Google sign-in through microG (including forks such as ReVanced GmsCore) instead of Google
 * Play services. microG keeps its Google accounts in Android's account manager under its own
 * account type and hands out OAuth tokens to other apps after asking the user. That still works
 * on a rooted phone where an app-hiding module keeps root apps out of Play services' sight.
 * Google checks the same OAuth client (package name + signing key) either way.
 */
class MicrogAuth(context: Context) {
    private val app = context.applicationContext
    private val am = AccountManager.get(app)
    private val tokens = ConcurrentHashMap<String, Pair<String, Long>>()

    /** An installed microG and the account type its Google accounts use. */
    data class Provider(val type: String, val packageName: String, val label: String)

    /** Every installed microG, found by its account authenticator. */
    fun providers(): List<Provider> {
        val pm = app.packageManager
        return pm.queryIntentServices(Intent(AccountManager.ACTION_AUTHENTICATOR_INTENT), PackageManager.GET_META_DATA)
            .mapNotNull { r ->
                val s = r.serviceInfo ?: return@mapNotNull null
                if (!s.name.endsWith(LOGIN_SERVICE)) return@mapNotNull null
                val type = runCatching { s.loadXmlMetaData(pm, AccountManager.AUTHENTICATOR_META_DATA_NAME)?.use { accountType(pm, s.packageName, it) } }
                    .getOrNull() ?: return@mapNotNull null
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(s.packageName, 0)).toString() }.getOrDefault(s.packageName)
                Provider(type, s.packageName, label)
            }
            .distinctBy { it.type }
    }

    fun provider(type: String): Provider? = providers().firstOrNull { it.type == type }

    /** Android's account picker, limited to [type]. Picking an account also lets this app see it. */
    fun chooseAccount(type: String): Intent =
        AccountManager.newChooseAccountIntent(null, null, arrayOf(type), null, null, null, null)

    /** A token, asking the user on screen through [activity] if microG needs their OK. */
    suspend fun tokenInteractive(activity: Activity, account: Account): String = withContext(Dispatchers.IO) {
        val bundle = wrap { am.getAuthToken(account, TOKEN_TYPE, null, activity, null, null).result }
        val token = bundle.getString(AccountManager.KEY_AUTHTOKEN) ?: throw FsException("microG didn't hand over access to Drive")
        remember(account.name, token)
        token
    }

    /** A token without any screen; [DriveSignInNeeded] if the user has to confirm first. */
    suspend fun token(account: Account): String {
        tokens[account.name]?.takeIf { System.currentTimeMillis() < it.second }?.let { return it.first }
        return withContext(Dispatchers.IO) {
            val bundle = wrap { am.getAuthToken(account, TOKEN_TYPE, null, false, null, null).result }
            if (bundle.containsKey(AccountManager.KEY_INTENT)) throw DriveSignInNeeded(account.name)
            val token = bundle.getString(AccountManager.KEY_AUTHTOKEN) ?: throw DriveSignInNeeded(account.name)
            remember(account.name, token)
            token
        }
    }

    fun source(email: String, type: String) = object : TokenSource {
        private val account = Account(email, type)
        override suspend fun token() = this@MicrogAuth.token(account)
        override suspend fun invalidate(token: String) {
            tokens[email]?.let { if (it.first == token) tokens.remove(email, it) }
            am.invalidateAuthToken(type, token)
        }
    }

    fun forget(email: String, type: String) {
        tokens.remove(email)?.let { am.invalidateAuthToken(type, it.first) }
    }

    private fun remember(email: String, token: String) {
        tokens[email] = token to System.currentTimeMillis() + 45 * 60_000L
    }

    private inline fun <T> wrap(block: () -> T): T = try {
        block()
    } catch (e: OperationCanceledException) {
        throw FsException("Sign-in cancelled", e)
    } catch (e: AuthenticatorException) {
        throw FsException(explain(e.message), e)
    } catch (e: IOException) {
        throw FsException("No connection to Google", e)
    } catch (e: SecurityException) {
        throw FsException("microG won't share this account with Trydent Files", e)
    }

    private fun explain(error: String?): String = when {
        error == null -> "microG couldn't sign in"
        error.contains("UNREGISTERED_ON_API_CONSOLE") || error.contains("INVALID_CLIENT") ->
            "Google doesn't know this app yet. Its OAuth client (Android, package ${app.packageName}, this build's " +
                "signing key) has to be set up in a Google Cloud project with the Drive API turned on."
        error.contains("BadAuthentication") || error.contains("NeedsBrowser") ->
            "microG's sign-in for this account has expired. Open microG and sign in to the account again."
        else -> "microG couldn't sign in ($error)"
    }

    /** The accountType attribute of an authenticator's XML (a literal or a string resource). */
    private fun accountType(pm: PackageManager, pkg: String, xml: XmlResourceParser): String? {
        while (xml.next() != XmlResourceParser.END_DOCUMENT) {
            if (xml.eventType != XmlResourceParser.START_TAG || xml.name != "account-authenticator") continue
            val res = xml.getAttributeResourceValue(ANDROID_NS, "accountType", 0)
            return if (res != 0) pm.getResourcesForApplication(pkg).getString(res) else xml.getAttributeValue(ANDROID_NS, "accountType")
        }
        return null
    }

    companion object {
        private const val LOGIN_SERVICE = ".gms.auth.loginservice.GoogleLoginService"
        private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val TOKEN_TYPE = "oauth2:${DriveAuth.SCOPE}"
    }
}
