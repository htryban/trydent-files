package com.trydent.files.core.cloud.oauth

import android.content.Context
import com.trydent.files.core.cloud.drive.TokenSource
import com.trydent.files.core.net.NetSecretStore
import com.trydent.files.core.net.NetSecrets
import com.trydent.files.core.vfs.FileSystem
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** A connected account. [id] is the provider's own stable id (not the email, which can change). */
@Serializable
data class CloudAccount(val id: String, val name: String? = null, val email: String? = null) {
    /** What to call it in lists: the email, else the name. */
    val display: String get() = email ?: name ?: id
}

data class CloudStorage(val used: Long, val limit: Long?)

/** What a provider adds to the shared account handling. */
interface CloudBackend {
    /** Who the token belongs to. */
    suspend fun profile(tokens: TokenSource): CloudAccount
    fun create(fsId: String, account: CloudAccount, tokens: TokenSource, thumbDir: File, label: () -> String): FileSystem
    suspend fun storage(fs: FileSystem): CloudStorage?
    /** Takes back the app's access at the provider, where it can be done (best effort). */
    suspend fun revoke(tokens: TokenSource) {}
}

/**
 * The accounts of one OAuth provider; registers one file system per account. Like the Drive
 * accounts, the list is a small JSON file read at startup so a saved screen can open at once.
 */
class CloudAccounts(
    val kind: CloudKind,
    context: Context,
    private val fss: FileSystems,
    private val scope: CoroutineScope,
    private val oauth: CloudOAuth,
    private val secrets: NetSecretStore,
    private val backend: CloudBackend,
) {
    private val file = File(context.filesDir, "${kind.key}-accounts.json")
    private val thumbs = File(context.cacheDir, "${kind.key}-thumbs")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(CloudAccount.serializer())

    private val _accounts = MutableStateFlow(read())
    val accounts: StateFlow<List<CloudAccount>> = _accounts.asStateFlow()
    private val _storage = MutableStateFlow<Map<String, CloudStorage>>(emptyMap())
    val storage: StateFlow<Map<String, CloudStorage>> = _storage.asStateFlow()

    init {
        _accounts.value.forEach { fss.register(make(it)) }
        scope.launch(Dispatchers.IO) { trimThumbnails() }
    }

    fun fsId(accountId: String) = kind.key + "-" + accountId.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    fun home(accountId: String) = FsLocation(fsId(accountId), "/")

    fun account(id: String) = _accounts.value.firstOrNull { it.id == id }

    /** The account whose file system id is [fsId], if it is this provider's. */
    fun accountOf(fsId: String) = _accounts.value.firstOrNull { fsId(it.id) == fsId }

    /** Signing in finished: find out whose account it is and add it (or renew it). */
    suspend fun signedIn(r: TokenResponse): CloudAccount {
        val refresh = r.refresh ?: throw FsException("${kind.label} didn't allow staying signed in")
        val account = backend.profile(CloudTokens.once(r.access))
        withContext(Dispatchers.IO) { secrets.set(CloudTokens.key(kind, account.id), NetSecrets(password = refresh)) }
        _accounts.update { list -> list.filterNot { it.id == account.id } + account }
        save()
        fss.register(make(account, r))
        refreshStorage(account.id)
        return account
    }

    suspend fun refreshStorage(id: String) {
        val fs = fss.find(fsId(id)) ?: return
        runCatching { backend.storage(fs) }.getOrNull()?.let { s -> _storage.update { it + (id to s) } }
    }

    /** Signs out: forgets the account and its refresh token. Nothing in the cloud changes. */
    suspend fun remove(id: String) {
        val tokens = CloudTokens(kind, id, oauth, secrets)
        runCatching { backend.revoke(tokens) }
        _accounts.update { list -> list.filterNot { it.id == id } }
        _storage.update { it - id }
        save()
        fss.unregister(fsId(id))
        withContext(Dispatchers.IO) { secrets.remove(CloudTokens.key(kind, id)) }
    }

    private fun make(a: CloudAccount, first: TokenResponse? = null): FileSystem =
        backend.create(fsId(a.id), a, CloudTokens(kind, a.id, oauth, secrets, first), thumbs) {
            if (_accounts.value.size > 1) "${kind.label} (${_accounts.value.firstOrNull { it.id == a.id }?.display ?: a.display})" else kind.label
        }

    private fun read(): List<CloudAccount> = runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private val writer = Dispatchers.IO.limitedParallelism(1)

    private fun save() {
        scope.launch(writer) {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(serializer, _accounts.value))
            tmp.renameTo(file)
        }
    }

    private fun trimThumbnails() {
        val files = thumbs.listFiles() ?: return
        if (files.size <= 3000) return
        files.sortedByDescending { it.lastModified() }.drop(2000).forEach { it.delete() }
    }
}
