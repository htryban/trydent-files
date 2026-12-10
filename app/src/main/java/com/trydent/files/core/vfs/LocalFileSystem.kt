package com.trydent.files.core.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Device storage as the app sees it (needs "All files access" for anything outside app dirs). */
class LocalFileSystem : FileSystem {
    override val id = ID
    override val label = "This device"
    override val capabilities = setOf(Capability.Posix, Capability.Thumbnails, Capability.LocalPaths)

    override suspend fun list(path: String): List<FileItem> = io {
        val base = FsLocation(id, path)
        Posix.list(path).map { it.toItem(base.child(it.name)) }
    }

    override suspend fun stat(path: String): FileItem = io { Posix.stat(path).toItem(FsLocation(id, path)) }

    override suspend fun exists(path: String) = io { File(path).exists() }

    override suspend fun mkdir(path: String) = io {
        val f = File(path)
        if (f.exists()) throw FsException("“${f.name}” already exists")
        if (!f.mkdirs()) throw FsException("Couldn't create “${f.name}”")
    }

    override suspend fun createFile(path: String) = io {
        val f = File(path)
        if (!f.createNewFile()) throw FsException("Couldn't create “${f.name}”")
    }

    override suspend fun delete(path: String) = io { Posix.deleteTree(path) }

    override suspend fun rename(path: String, newName: String): String = io {
        val f = File(path)
        val dst = File(f.parentFile, newName)
        if (dst.exists()) throw FsException("“$newName” already exists")
        if (!f.renameTo(dst)) throw FsException("Couldn't rename “${f.name}”")
        dst.path
    }

    override suspend fun move(src: String, dst: String): Boolean = io { File(src).renameTo(File(dst)) }

    override suspend fun openInput(path: String): InputStream = io { FileInputStream(path) }

    override suspend fun openInput(path: String, offset: Long): InputStream = io {
        FileInputStream(path).also { if (offset > 0) it.channel.position(offset) }
    }

    override suspend fun openOutput(path: String): OutputStream = io { FileOutputStream(path) }

    override suspend fun setModified(path: String, millis: Long): Boolean = io { File(path).setLastModified(millis) }

    override fun localPath(path: String) = path

    companion object {
        const val ID = "local"
    }
}

internal suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
