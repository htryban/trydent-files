package com.trydent.files.core.search

import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetType
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CancellationException

/** What a typed path (or smb:// or sftp:// address) turned up. */
data class PathLookup(
    /** The path as it was resolved, for the "Go to" card. */
    val target: FileItem? = null,
    /** Entries whose names continue what was typed, folders first. */
    val suggestions: List<FileItem> = emptyList(),
    /** What was typed up to and including the last "/": a folder suggestion completes to this + name + "/". */
    val prefix: String = "",
    /** The part of the last segment that [suggestions] were matched on. */
    val segment: String = "",
    /** Why nothing could be looked up ("No saved connection for host"). */
    val note: String? = null,
)

/**
 * Searching by a pasted path: "/storage/emulated/0/Download/x.pdf", "~/Download/", or a network
 * address as "Copy address" gives it. Resolves it in the right file system and completes the last part.
 */
class PathSearch(
    private val fss: FileSystems,
    private val connections: () -> List<NetConnection>,
    private val primaryPath: String,
    private val rootGranted: () -> Boolean,
) {
    private class Resolved(val fs: List<FileSystem>, val path: String, val prefix: String, val note: String? = null)

    suspend fun lookup(raw: String): PathLookup {
        val text = clean(raw)
        val r = resolve(text) ?: return PathLookup(note = "Can't read this path")
        if (r.note != null) return PathLookup(prefix = r.prefix, note = r.note)
        val endsWithSlash = text.endsWith("/") && text.length > 1
        val path = r.path
        var fs: FileSystem? = null
        var target: FileItem? = null
        for (candidate in r.fs) {
            val item = safe { if (candidate.exists(path)) candidate.stat(path) else null }
            if (item != null) { fs = candidate; target = item; break }
        }
        if (target != null && !endsWithSlash && !target.isDirectory) return PathLookup(target = target, prefix = r.prefix)
        // The folder to list: the typed one when it ends with "/", else the deepest existing parent.
        var dir: String
        var segment: String
        if (target != null && target.isDirectory) {
            if (!endsWithSlash) return PathLookup(target = target, prefix = r.prefix)
            dir = path; segment = ""
        } else {
            dir = path; segment = ""
            var found: FileSystem? = null
            while (true) {
                val up = parentOf(dir) ?: break
                segment = path.removePrefix(up.trimEnd('/')).trim('/').substringBefore('/')
                dir = up
                found = r.fs.firstOrNull { f -> safe { f.exists(dir) && f.stat(dir).isDirectory } == true }
                if (found != null) break
            }
            fs = found ?: return PathLookup(prefix = r.prefix)
        }
        val listed = safe { fs!!.list(dir) } ?: return PathLookup(target = target, prefix = r.prefix)
        val seg = SearchText.normalize(segment)
        val showHidden = segment.startsWith(".")
        val starts = ArrayList<FileItem>(); val contains = ArrayList<FileItem>()
        for (item in listed) {
            if (item.isHidden && !showHidden) continue
            val n = SearchText.normalize(item.name)
            if (n.startsWith(seg)) starts += item else if (n.contains(seg)) contains += item
        }
        val order = compareByDescending<FileItem> { it.isDirectory }.thenBy { it.name.lowercase() }
        // Folders first; within them (and the files), names that start with it before names that contain it.
        val out = (starts.sortedWith(order) + contains.sortedWith(order)).sortedWith(compareByDescending { it.isDirectory })
        return PathLookup(
            target = target?.takeIf { endsWithSlash },
            suggestions = out.take(MAX_SUGGESTIONS),
            prefix = r.prefix,
            segment = segment,
        )
    }

    private fun parentOf(p: String): String? {
        val t = p.trimEnd('/')
        if (t.isEmpty()) return null
        return t.substringBeforeLast('/').ifEmpty { "/" }
    }

    private suspend fun <T> safe(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun resolve(text: String): Resolved? {
        val lower = text.lowercase()
        if (NET_SCHEMES.any { lower.startsWith(it) }) return resolveNetwork(text)
        val prefix = text.substring(0, text.lastIndexOf('/') + 1)
        var p = text
        if (p == "~" || p.startsWith("~/")) p = primaryPath + p.removePrefix("~")
        for (alias in ALIASES) {
            if (p == alias || p.startsWith("$alias/")) { p = primaryPath + p.removePrefix(alias); break }
        }
        if (!p.startsWith("/")) return null
        p = p.replace(Regex("/{2,}"), "/").let { if (it.length > 1) it.trimEnd('/') else it }
        val systems = listOfNotNull(
            fss.find(LocalFileSystem.ID),
            fss.find(RootFileSystem.ID)?.takeIf { rootGranted() },
        )
        return Resolved(systems, p, prefix)
    }

    private fun resolveNetwork(text: String): Resolved {
        val prefix = text.substring(0, text.lastIndexOf('/') + 1)
        val scheme = text.substringBefore("://").lowercase()
        val smb = scheme == "smb"
        val rest = text.substring(text.indexOf("://") + 3)
        val authority = rest.substringBefore('/')
        val after = rest.substringAfter('/', "").replace(Regex("/{2,}"), "/").trim('/')
        val user = authority.substringBefore('@', "").takeIf { '@' in authority }
        val hostPort = authority.substringAfter('@')
        val host = hostPort.substringBefore(':')
        val port = hostPort.substringAfter(':', "").toIntOrNull()
        val type = when (scheme) {
            "smb" -> NetType.Smb
            "ftp", "ftps" -> NetType.Ftp
            "dav", "davs", "http", "https" -> NetType.WebDav
            else -> NetType.Sftp
        }
        val secure = scheme == "davs" || scheme == "https"
        val candidates = connections().filter {
            it.type == type && it.host.equals(host, ignoreCase = true) &&
                // WebDAV without a port means the scheme's own (80 or 443).
                (port ?: if (type == NetType.WebDav) (if (secure) 443 else 80) else null).let { p -> p == null || it.port == p } &&
                (type != NetType.WebDav || it.https == secure) &&
                (type != NetType.Ftp || (scheme == "ftps") == (it.tls != com.trydent.files.core.net.FtpTls.None)) &&
                (user == null || it.username.equals(user, ignoreCase = true))
        }
        if (candidates.isEmpty()) return Resolved(emptyList(), "/", prefix, "No saved connection for $host")
        val first = after.substringBefore('/')
        // A connection fixed to the typed share beats one that lists all shares of the server.
        val conn = candidates.firstOrNull { smb && it.share.equals(first, ignoreCase = true) }
            ?: candidates.firstOrNull { it.share.isNullOrBlank() }
            ?: candidates.first()
        val inside = if (smb && !conn.share.isNullOrBlank() && conn.share.equals(first, ignoreCase = true)) {
            after.substringAfter('/', "")
        } else after
        // A WebDAV address includes the server's DAV root, which paths here are relative to.
        val root = conn.basePath.trim('/')
        val rel = if (type == NetType.WebDav && root.isNotEmpty() && (inside == root || inside.startsWith("$root/"))) inside.removePrefix(root) else inside
        val path = "/" + rel.trim('/')
        val fs = fss.find(conn.fsId) ?: return Resolved(emptyList(), "/", prefix, "This connection isn't available")
        return Resolved(listOf(fs), path, prefix)
    }

    companion object {
        const val MAX_SUGGESTIONS = 50
        private val NET_SCHEMES = listOf("smb://", "sftp://", "ftp://", "ftps://", "dav://", "davs://", "http://", "https://")
        private val ALIASES = listOf("/sdcard", "/mnt/sdcard", "/storage/self/primary")

        /** Surrounding whitespace and quotes (pasted from a shell or a document) removed. */
        fun clean(raw: String): String {
            var s = raw.trim()
            while (s.length >= 2 && (s.first() == '"' && s.last() == '"' || s.first() == '\'' && s.last() == '\'' ||
                    s.first() == '“' && s.last() == '”')) s = s.substring(1, s.length - 1).trim()
            return s
        }

        fun isPath(raw: String): Boolean {
            val s = clean(raw)
            if (s.startsWith("/") || s.startsWith("~/")) return true
            val l = s.lowercase()
            return NET_SCHEMES.any { l.startsWith(it) }
        }
    }
}
