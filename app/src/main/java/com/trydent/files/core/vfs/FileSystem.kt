package com.trydent.files.core.vfs

import java.io.InputStream
import java.io.OutputStream

/**
 * One browsable file system: device storage, the whole device as root, an SMB share,
 * an SFTP server, a Google Drive account, ...
 * All suspend functions do their own dispatching; callers may use them from the main thread.
 */
interface FileSystem {
    /** Stable id used in [FsLocation.fsId]. */
    val id: String
    /** Human-readable name, e.g. "Internal storage", "Root", "NAS (smb)". */
    val label: String
    val capabilities: Set<Capability>
    /** Where browsing starts. */
    val rootPath: String get() = "/"
    /** A network or cloud location (searched only when the user asks for "everywhere"). */
    val isRemote: Boolean get() = false

    suspend fun list(path: String): List<FileItem>
    suspend fun stat(path: String): FileItem
    suspend fun exists(path: String): Boolean
    suspend fun mkdir(path: String)
    suspend fun createFile(path: String)
    /** Deletes a file, or a directory with everything in it. */
    suspend fun delete(path: String)
    /** Renames within the same directory; returns the new path. */
    suspend fun rename(path: String, newName: String): String
    /** Moves within this file system. Returns false if that isn't possible (caller falls back to copy+delete). */
    suspend fun move(src: String, dst: String): Boolean = false
    /** Copies within this file system natively (keeps metadata). Returns false if unsupported. */
    suspend fun copyWithin(src: String, dst: String): Boolean = false

    suspend fun openInput(path: String): InputStream
    /** Reads from byte [offset] on (video seeking). File systems that can start there cheaply override this. */
    suspend fun openInput(path: String, offset: Long): InputStream {
        val input = openInput(path)
        if (offset <= 0) return input
        try {
            var left = offset
            val scratch = ByteArray(64 * 1024)
            while (left > 0) {
                val n = input.skip(left)
                if (n > 0) { left -= n; continue }
                val r = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
                if (r < 0) break
                left -= r
            }
        } catch (e: Exception) {
            runCatching { input.close() }
            throw e
        }
        return input
    }
    suspend fun openOutput(path: String): OutputStream

    /** Sets the modified time of a file. True if it was set; false where the file system can't (the default). */
    suspend fun setModified(path: String, millis: Long): Boolean = false

    suspend fun chmod(path: String, mode: Int): Unit = throw UnsupportedOperationException()
    suspend fun chown(path: String, uid: Int, gid: Int): Unit = throw UnsupportedOperationException()
    /** Extra facts for the properties sheet, e.g. SELinux context. */
    suspend fun details(path: String): Map<String, String> = emptyMap()

    /** A java.io path the app process itself can read, if any (for sharing and thumbnails). */
    fun localPath(path: String): String? = null

    /** Deleting moves things to a trash the user can restore from (cloud storage). */
    val deleteGoesToTrash: Boolean get() = false

    /** Whether [trashOrDelete] of [path] goes to a trash (cloud storage always; this device when the setting is on and Android can). */
    fun deletesToTrash(path: String): Boolean = deleteGoesToTrash

    /** [deletesToTrash] holds and the trash is the root one (/data/trydent-trash) rather than Android's or a cloud's. */
    fun trashesToRoot(path: String): Boolean = false

    /**
     * What the user's Delete does: [delete], or a move to the trash where [deletesToTrash]. Internal cleanup
     * (partial copies, the source of a move) keeps calling [delete], which is always permanent here.
     */
    suspend fun trashOrDelete(path: String) = delete(path)

    /** A link to the item on the web, if it has one (cloud storage). */
    suspend fun webLink(path: String): String? = null

    /** Opens in its own app from [webLink] instead of being downloaded (Google Docs, Sheets, ...). */
    fun opensOnWeb(item: FileItem): Boolean = false

    /**
     * Finds items whose names contain all of [terms] (and one of [extensions], if any) on the
     * server, under [under] when given. Null when the file system can't search: the caller walks it.
     */
    suspend fun searchNames(terms: List<String>, extensions: Set<String>, under: String?): List<FileItem>? = null

    /** [searchNames] works (answers, rather than returning null). */
    val searchesNames: Boolean get() = false

    /**
     * Every folder under [root] with its items, by folder path, read all at once: for indexing a
     * server that can list everything in a few requests (Google Drive) instead of folder by folder.
     * Null when it can't. Paths are the ones [list] gives. [progress]: items read so far.
     */
    suspend fun listTree(root: String, progress: (Int) -> Unit = {}): Map<String, List<FileItem>>? = null
}

/** An output stream that can be dropped without saving what was written (a cancelled upload). */
interface Abortable {
    fun abort()
}

suspend fun FileSystem.list(location: FsLocation) = list(location.path)

/**
 * An input stream made of positional reads, for servers that can read from any offset (SMB). It reads
 * in big blocks, so a player asking for a few KB at a time doesn't cost a round trip each.
 */
class BlockInput(
    private var pos: Long,
    private val onClose: () -> Unit,
    private val read: (buf: ByteArray, position: Long) -> Int,
) : InputStream() {
    private val buf = ByteArray(BLOCK)
    private var at = 0
    private var end = 0
    private var eof = false

    private fun fill(): Boolean {
        if (eof) return false
        val n = read(buf, pos)
        if (n <= 0) { eof = true; return false }
        pos += n
        at = 0
        end = n
        return true
    }

    override fun read(): Int {
        if (at >= end && !fill()) return -1
        return buf[at++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (at >= end && !fill()) return -1
        val n = minOf(len, end - at)
        System.arraycopy(buf, at, b, off, n)
        at += n
        return n
    }

    override fun available() = end - at

    override fun close() = onClose()

    private companion object {
        const val BLOCK = 256 * 1024
    }
}
