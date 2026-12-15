package com.trydent.files.core.vfs

import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.nio.FileSystemManager
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.storage.RootTrash
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels

/** The whole device, as root, through the root process. */
class RootFileSystem(
    private val root: RootManager,
    private val rootTrash: RootTrash? = null,
    /** "Use the trash" and its "Root trash" sub-option. */
    private val rootTrashEnabled: () -> Boolean = { false },
) : FileSystem {
    override val id = ID
    override val label = "Root"
    override val capabilities = setOf(Capability.Posix, Capability.Chmod, Capability.Chown, Capability.SELinux)

    override suspend fun list(path: String): List<FileItem> = io {
        val base = FsLocation(id, path)
        root.fs().list(path).map { it.toItem(base.child(it.name)) }
    }

    override suspend fun stat(path: String) = io { root.fs().stat(path).toItem(FsLocation(id, path)) }
    override suspend fun exists(path: String) = io { root.fs().exists(path) }
    override suspend fun mkdir(path: String) = io { root.fs().mkdir(path) }
    override suspend fun createFile(path: String) = io { root.fs().createFile(path) }
    override suspend fun delete(path: String) = io { root.fs().delete(path) }

    override fun trashesToRoot(path: String) = rootTrash != null && rootTrashEnabled() && rootTrash.canTrash(path)
    override fun deletesToTrash(path: String) = trashesToRoot(path)

    /** To the root trash when the path qualifies; a failure there is thrown, never turned into a permanent delete. */
    override suspend fun trashOrDelete(path: String) {
        if (trashesToRoot(path)) rootTrash!!.trash(path) else delete(path)
    }

    override suspend fun rename(path: String, newName: String): String = io {
        val dst = (File(path).parent ?: "/").trimEnd('/') + "/" + newName
        if (root.fs().exists(dst)) throw FsException("“$newName” already exists")
        if (!root.fs().rename(path, dst)) throw FsException("Couldn't rename")
        dst
    }

    override suspend fun move(src: String, dst: String) = io { root.fs().rename(src, dst) }

    /**
     * cp -a keeps owner, mode, timestamps and SELinux labels: what you want for system files. It
     * runs in a shell of its own, so other root work goes on meanwhile and cancelling stops it.
     */
    override suspend fun copyWithin(src: String, dst: String): Boolean {
        val result = root.runIsolated("cp -a -- ${quote(src)} ${quote(dst)}")
        if (!result.isSuccess) throw FsException(result.err.joinToString("\n").ifBlank { "cp failed" })
        return true
    }

    override suspend fun openInput(path: String): InputStream = io { root.fs().fs.getFile(path).newInputStream() }
    override suspend fun openInput(path: String, offset: Long): InputStream = io {
        if (offset <= 0) return@io root.fs().fs.getFile(path).newInputStream()
        // A channel can start anywhere; the stream would have to read and drop everything before.
        val fs = root.fs().fs
        val channel = fs.openChannel(fs.getFile(path), FileSystemManager.MODE_READ_ONLY)
        channel.position(offset)
        Channels.newInputStream(channel)
    }
    override suspend fun openOutput(path: String): OutputStream = io { root.fs().fs.getFile(path).newOutputStream() }

    override suspend fun setModified(path: String, millis: Long): Boolean = io {
        val secs = String.format(java.util.Locale.US, "%d.%03d", millis / 1000, millis % 1000)
        Shell.cmd("touch -m -d @$secs -- ${quote(path)}").exec().isSuccess
    }

    override suspend fun chmod(path: String, mode: Int) = io { root.fs().chmod(path, mode) }
    override suspend fun chown(path: String, uid: Int, gid: Int) = io { root.fs().chown(path, uid, gid) }

    override suspend fun details(path: String): Map<String, String> = io {
        buildMap { root.fs().selinux(path)?.let { put("SELinux context", it) } }
    }

    /** Readable by the app process too? Then sharing/thumbnails can skip the copy. */
    override fun localPath(path: String): String? = path.takeIf { File(it).canRead() }

    companion object {
        const val ID = "root"
        fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    }
}
