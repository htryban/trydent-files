package com.trydent.files.core.net

import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsException
import kotlinx.serialization.Serializable

@Serializable
enum class NetType(val label: String, val defaultPort: Int) {
    Smb("SMB", 445), Sftp("SFTP", 22),
}

@Serializable
enum class SftpAuth { Password, Key }

/** A saved server connection. Secrets (password, key, passphrase) live apart, encrypted: see [NetSecretStore]. */
@Serializable
data class NetConnection(
    val id: String,
    val type: NetType,
    val name: String,
    val host: String,
    val port: Int = type.defaultPort,
    /** SMB: the share to open; null lists the server's shares. */
    val share: String? = null,
    /** Folder to open first, inside the share (SMB) or on the server (SFTP). Empty is the top. */
    val startPath: String = "",
    val username: String = "",
    /** SMB: Windows domain or workgroup. */
    val domain: String = "",
    /** SMB: connect without credentials. */
    val guest: Boolean = false,
    val auth: SftpAuth = SftpAuth.Password,
    /** SFTP: label of the imported key (its file name); the key itself is stored encrypted. */
    val keyName: String? = null,
) {
    /** Where browsing starts in this connection's file system. */
    val rootPath: String
        get() {
            val p = startPath.trim().trim('/')
            return if (p.isEmpty()) "/" else "/$p"
        }

    val fsId: String get() = fsIdFor(type, id)

    companion object {
        fun fsIdFor(type: NetType, id: String) = (if (type == NetType.Smb) "smb:" else "sftp:") + id
        fun isNet(fsId: String) = fsId.startsWith("smb:") || fsId.startsWith("sftp:")
    }
}

/** What's kept encrypted for a connection. Null fields were never set. */
@Serializable
data class NetSecrets(
    val password: String? = null,
    val privateKey: String? = null,
    val passphrase: String? = null,
)

/** A connection problem the user can fix by editing the connection (wrong password, unreachable, changed key). */
open class NetProblem(val connId: String, message: String, cause: Throwable? = null) : FsException(message, cause)

/** The server's SSH key isn't trusted yet ([changed] false) or differs from the trusted one ([changed] true). */
class HostKeyProblem(
    connId: String,
    val host: String,
    val port: Int,
    val keyType: String,
    /** "SHA256:…" as OpenSSH shows it. */
    val fingerprint: String,
    /** The key in SSH wire format, Base64. */
    val keyBase64: String,
    val changed: Boolean,
) : NetProblem(
    connId,
    if (changed) "The server's key changed — check it, then trust the new key in the connection's settings"
    else "This server's key isn't trusted yet. Open the connection's settings and test it to review the key.",
)

/** What a successful test found out. */
data class NetTestResult(val summary: String, val homeDir: String? = null)

/** A [FileSystem] for a network connection: can test itself and release its sockets. */
interface NetFileSystem : FileSystem {
    val connection: NetConnection
    /** Connects now (from scratch) and reports what it found. */
    suspend fun test(): NetTestResult
    fun close()
}
