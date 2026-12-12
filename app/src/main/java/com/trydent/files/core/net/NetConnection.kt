package com.trydent.files.core.net

import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsException
import kotlinx.serialization.Serializable

@Serializable
enum class NetType(val label: String, val defaultPort: Int) {
    Smb("SMB", 445), Sftp("SFTP", 22), WebDav("WebDAV", 443), Ftp("FTP", 21),
}

/** FTP over TLS: off, upgraded on the normal port with AUTH TLS (explicit), or TLS from the first byte (implicit). */
@Serializable
enum class FtpTls(val label: String, val port: Int) {
    None("None", 21), Explicit("Explicit TLS", 21), Implicit("Implicit TLS", 990),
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
    /** WebDAV: https:// rather than http://. [host] and [port] are the server, [basePath] the URL path of the DAV root. */
    val https: Boolean = false,
    /** WebDAV: the URL path the server's DAV root is under, e.g. "/remote.php/dav/files/me" (decoded, no trailing slash). */
    val basePath: String = "",
    /** FTP: whether and how the connection is encrypted. */
    val tls: FtpTls = FtpTls.None,
    /** WebDAV over HTTPS and FTPS: SHA-256 of the one certificate the user trusted although the system doesn't. */
    val pinnedCert: String? = null,
    /** A second address (Tailscale IP or name) tried when [host] can't be reached. Empty means none. */
    val altHost: String = "",
) {
    /** "FTPS" for FTP with TLS, otherwise the type's name. */
    val typeLabel: String get() = if (type == NetType.Ftp && tls != FtpTls.None) "FTPS" else type.label

    /** The connection is sent without encryption (http:// or plain FTP). */
    val plainText: Boolean get() = (type == NetType.WebDav && !https) || (type == NetType.Ftp && tls == FtpTls.None)

    /** Where browsing starts in this connection's file system. */
    val rootPath: String
        get() {
            val p = startPath.trim().trim('/')
            return if (p.isEmpty()) "/" else "/$p"
        }

    val fsId: String get() = fsIdFor(type, id)

    companion object {
        fun fsIdFor(type: NetType, id: String) = when (type) {
            NetType.Smb -> "smb:"
            NetType.Sftp -> "sftp:"
            NetType.WebDav -> "dav:"
            NetType.Ftp -> "ftp:"
        } + id
        fun isNet(fsId: String) = PREFIXES.any { fsId.startsWith(it) }
        private val PREFIXES = listOf("smb:", "sftp:", "dav:", "ftp:")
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

/**
 * The server's TLS certificate isn't one the system trusts ([changed] false) or differs from the one the user
 * pinned ([changed] true). [fingerprint] is SHA-256 as colon-separated hex.
 */
class CertProblem(
    connId: String,
    val host: String,
    val port: Int,
    val fingerprint: String,
    val subject: String,
    val expires: Long,
    val changed: Boolean,
) : NetProblem(
    connId,
    if (changed) "The server's certificate changed — check it, then trust the new one in the connection's settings"
    else "This server's certificate isn't trusted yet. Open the connection's settings and test it to review the certificate.",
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

/** [src] and [dst] differ only in letter case (IMG.JPG -> IMG.jpg): on a case-insensitive server they're one item. */
internal fun caseOnly(src: String, dst: String): Boolean = src != dst && src.equals(dst, ignoreCase = true)
