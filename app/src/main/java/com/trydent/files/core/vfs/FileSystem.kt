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
    suspend fun openOutput(path: String): OutputStream

    suspend fun chmod(path: String, mode: Int): Unit = throw UnsupportedOperationException()
    suspend fun chown(path: String, uid: Int, gid: Int): Unit = throw UnsupportedOperationException()
    /** Extra facts for the properties sheet, e.g. SELinux context. */
    suspend fun details(path: String): Map<String, String> = emptyMap()

    /** A java.io path the app process itself can read, if any (for sharing and thumbnails). */
    fun localPath(path: String): String? = null
}

suspend fun FileSystem.list(location: FsLocation) = list(location.path)
