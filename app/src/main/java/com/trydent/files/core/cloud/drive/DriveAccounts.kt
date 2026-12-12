package com.trydent.files.core.cloud.drive

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class DriveAccount(
    val email: String,
    val name: String? = null,
    /** Signed in through microG with this account type; null for Google Play services. */
    val microgType: String? = null,
    /**
     * The microG account it signed in with, when that isn't [email] exactly (Drive may spell the
     * address differently, e.g. googlemail.com). Tokens are asked for under this name.
     */
    val microgName: String? = null,
)

/** How much of an account's storage is used. */
data class DriveStorage(val used: Long, val limit: Long?)

/**
 * The Google accounts whose Drives are connected. The list is a small JSON file read when the
 * app starts, so a Drive folder saved in the back stack can be opened straight away.
 */
class DriveAccounts(context: Context, private val fss: FileSystems, private val scope: CoroutineScope) {
    val auth = DriveAuth(context)
    val microg = MicrogAuth(context)
    private val file = File(context.filesDir, "drive-accounts.json")
    private val thumbs = File(context.cacheDir, "drive-thumbs")
    private val json = Json { ignoreUnknownKeys = true }

    private val _accounts = MutableStateFlow(read())
    val accounts: StateFlow<List<DriveAccount>> = _accounts.asStateFlow()

    /** A Play services sign-in failed because Play services can't see this app (it's hidden from it). */
    val playServicesBlind = MutableStateFlow(false)

    private val _storage = MutableStateFlow<Map<String, DriveStorage>>(emptyMap())
    /** Storage use per account, once [refreshStorage] has fetched it. */
    val storage: StateFlow<Map<String, DriveStorage>> = _storage.asStateFlow()

    init {
        _accounts.value.forEach { fss.register(make(it)) }
        scope.launch(Dispatchers.IO) { trimThumbnails() }
    }

    fun fs(email: String): DriveFileSystem = fss[DriveFileSystem.idFor(email)] as DriveFileSystem

    /** Where browsing an account starts. */
    fun home(email: String) = FsLocation(DriveFileSystem.idFor(email), "/${DriveFileSystem.MY_DRIVE}")

    /**
     * The user granted access: work out whose Drive it is and add it (or refresh it, when they
     * signed in again to an account that was already here).
     */
    suspend fun signedIn(result: AuthorizationResult): DriveAccount {
        val token = result.accessToken ?: throw FsException("Google didn't hand over access to Drive")
        if (result.grantedScopes.none { it == DriveAuth.SCOPE }) {
            throw FsException("Drive access wasn't allowed. Sign in again and tick the box for Google Drive.")
        }
        return connect(token, microgType = null)
    }

    /** Signed in through microG: [token] came from microG for [email]'s account of [type]. */
    suspend fun signedInMicrog(email: String, type: String, token: String): DriveAccount = connect(token, type, email)

    private suspend fun connect(token: String, microgType: String?, microgName: String? = null): DriveAccount {
        val about = DriveApi(TokenSource.fixed(token)).about()
        val email = about.user?.emailAddress ?: throw FsException("Couldn't read which Google account this is")
        if (microgType == null) auth.remember(email, token)
        val account = DriveAccount(email, about.user.displayName, microgType, microgName?.takeIf { it != email })
        val old = _accounts.value.firstOrNull { it.email == email }
        _accounts.update { list -> list.filterNot { it.email == email } + account }
        save()
        // A new account, or one that now signs in the other way: its file system needs the new token source.
        if (old == null || old.microgType != microgType || old.microgName != account.microgName) fss.register(make(account))
        about.storageQuota?.let { q -> _storage.update { it + (email to q.toStorage()) } }
        return account
    }

    suspend fun refreshStorage(email: String) {
        runCatching { fs(email).api.about().storageQuota }.getOrNull()?.let { q ->
            _storage.update { it + (email to q.toStorage()) }
        }
    }

    /** Signs out: forgets the account and takes back the app's access to it. Nothing in Drive changes. */
    suspend fun remove(email: String) {
        val account = _accounts.value.firstOrNull { it.email == email }
        _accounts.update { list -> list.filterNot { it.email == email } }
        _storage.update { it - email }
        save()
        fss.unregister(DriveFileSystem.idFor(email))
        val type = account?.microgType
        if (type == null) auth.revoke(email) else microg.forget(account.microgName ?: email, type)
    }

    /** By the address Drive gives, or by the microG account name (what a microG sign-in error names). */
    fun account(email: String): DriveAccount? =
        _accounts.value.firstOrNull { it.email == email } ?: _accounts.value.firstOrNull { it.microgName == email }

    private fun make(a: DriveAccount): DriveFileSystem {
        val tokens = a.microgType?.let { microg.source(a.microgName ?: a.email, it) } ?: auth.source(a.email)
        return DriveFileSystem(a.email, tokens, thumbs) {
            if (_accounts.value.size > 1) "Google Drive (${a.email})" else "Google Drive"
        }
    }

    private fun StorageQuota.toStorage() = DriveStorage(usage?.toLongOrNull() ?: 0L, limit?.toLongOrNull())

    private fun read(): List<DriveAccount> = runCatching {
        json.decodeFromString(ListSerializer(DriveAccount.serializer()), file.readText())
    }.getOrDefault(emptyList())

    /** Writes run one at a time and each writes the latest list, so the file never goes back to an older one. */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private fun save() {
        scope.launch(writer) {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(ListSerializer(DriveAccount.serializer()), _accounts.value))
            tmp.renameTo(file)
        }
    }

    /** Keeps the thumbnail cache to its newest 3000 files. */
    private fun trimThumbnails() {
        val files = thumbs.listFiles() ?: return
        if (files.size <= 3000) return
        files.sortedByDescending { it.lastModified() }.drop(2000).forEach { it.delete() }
    }
}
