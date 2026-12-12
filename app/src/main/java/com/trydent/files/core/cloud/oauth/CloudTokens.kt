package com.trydent.files.core.cloud.oauth

import com.trydent.files.core.cloud.drive.TokenSource
import com.trydent.files.core.net.NetSecretStore
import com.trydent.files.core.net.NetSecrets
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One account's tokens: the refresh token lives in [secrets] (encrypted), the access token in
 * memory until shortly before it expires. A refresh token the provider turns down becomes
 * [CloudSignInNeeded].
 */
class CloudTokens(
    private val kind: CloudKind,
    private val accountId: String,
    private val oauth: CloudOAuth,
    private val secrets: NetSecretStore,
    first: TokenResponse? = null,
) : TokenSource {
    private val mutex = Mutex()
    @Volatile private var access: String? = first?.access
    @Volatile private var expires: Long = first?.let { System.currentTimeMillis() + it.expiresInSec * 1000 - 120_000 } ?: 0L

    override suspend fun token(): String {
        access?.takeIf { System.currentTimeMillis() < expires }?.let { return it }
        return mutex.withLock {
            access?.takeIf { System.currentTimeMillis() < expires } ?: renew()
        }
    }

    override suspend fun invalidate(token: String) {
        if (access == token) { access = null; expires = 0 }
    }

    private suspend fun renew(): String {
        val refresh = withContext(Dispatchers.IO) { secrets.get(key(kind, accountId))?.password } ?: throw CloudSignInNeeded(kind, accountId)
        val r = try {
            oauth.refresh(kind, refresh)
        } catch (e: OAuthException) {
            if (e.error == "invalid_grant" || e.error == "invalid_request" || e.error == "interaction_required") throw CloudSignInNeeded(kind, accountId)
            throw e
        }
        // Microsoft rotates refresh tokens: the new one replaces the old.
        r.refresh?.let { n -> withContext(Dispatchers.IO) { secrets.set(key(kind, accountId), NetSecrets(password = n)) } }
        access = r.access
        expires = System.currentTimeMillis() + r.expiresInSec * 1000 - 120_000
        return r.access
    }

    companion object {
        fun key(kind: CloudKind, accountId: String) = "oauth:${kind.key}:$accountId"

        /** The first token after signing in, before the account is known: no refresh. */
        fun once(token: String) = object : TokenSource {
            override suspend fun token() = token
            override suspend fun invalidate(token: String) = throw FsException("The new sign-in was turned down")
        }
    }
}
