package com.trydent.files.core.root

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.topjohnwu.superuser.ipc.RootService
import com.topjohnwu.superuser.nio.FileSystemManager
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.Posix
import com.trydent.files.core.vfs.RawEntry
import java.io.File

/**
 * Binder protocol between the app and its root process. Hand-written (no AIDL) so the
 * project builds without the SDK's x86-only aidl binary.
 */
internal object RootFsProtocol {
    const val DESCRIPTOR = "com.trydent.files.IRootFs"
    const val TX_FS = IBinder.FIRST_CALL_TRANSACTION
    const val TX_LIST = TX_FS + 1
    const val TX_STAT = TX_FS + 2
    const val TX_MKDIR = TX_FS + 3
    const val TX_CREATE = TX_FS + 4
    const val TX_DELETE = TX_FS + 5
    const val TX_RENAME = TX_FS + 6
    const val TX_CHMOD = TX_FS + 7
    const val TX_CHOWN = TX_FS + 8
    const val TX_SELINUX = TX_FS + 9
    const val TX_EXISTS = TX_FS + 10
    const val TX_INFO = TX_FS + 11
    const val TX_SQL = TX_FS + 12
    const val TX_LAST = TX_SQL
}

/** Runs as root, in a process libsu starts with app_process. Not declared in the manifest. */
class RootFsService : RootService() {
    override fun onBind(intent: Intent): IBinder = RootFsBinder(File(cacheDir, "root-sql"))
}

private class RootFsBinder(private val sqlTmp: File) : Binder() {
    private val fsService: IBinder by lazy { FileSystemManager.getService() }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == INTERFACE_TRANSACTION) {
            reply?.writeString(RootFsProtocol.DESCRIPTOR); return true
        }
        if (code < RootFsProtocol.TX_FS || code > RootFsProtocol.TX_LAST) return super.onTransact(code, data, reply, flags)
        data.enforceInterface(RootFsProtocol.DESCRIPTOR)
        val out = reply ?: return true
        try {
            when (code) {
                RootFsProtocol.TX_FS -> { out.writeNoException(); out.writeStrongBinder(fsService) }
                RootFsProtocol.TX_LIST -> {
                    val entries = Posix.list(data.readString()!!)
                    out.writeNoException(); out.writeInt(entries.size); entries.forEach { it.writeTo(out) }
                }
                RootFsProtocol.TX_STAT -> {
                    val e = Posix.stat(data.readString()!!)
                    out.writeNoException(); e.writeTo(out)
                }
                RootFsProtocol.TX_MKDIR -> {
                    val path = data.readString()!!
                    if (File(path).exists()) throw FsException("Already exists")
                    if (!File(path).mkdirs()) throw FsException("Couldn't create folder")
                    out.writeNoException()
                }
                RootFsProtocol.TX_CREATE -> {
                    if (!File(data.readString()!!).createNewFile()) throw FsException("Couldn't create file")
                    out.writeNoException()
                }
                RootFsProtocol.TX_DELETE -> { Posix.deleteTree(data.readString()!!); out.writeNoException() }
                RootFsProtocol.TX_RENAME -> {
                    val src = data.readString()!!; val dst = data.readString()!!
                    val ok = try {
                        Os.rename(src, dst); true
                    } catch (e: ErrnoException) {
                        if (e.errno == OsConstants.EXDEV) false else throw FsException(e.message ?: "rename failed")
                    }
                    out.writeNoException(); out.writeInt(if (ok) 1 else 0)
                }
                RootFsProtocol.TX_CHMOD -> {
                    Os.chmod(data.readString()!!, data.readInt()); out.writeNoException()
                }
                RootFsProtocol.TX_CHOWN -> {
                    Os.lchown(data.readString()!!, data.readInt(), data.readInt()); out.writeNoException()
                }
                RootFsProtocol.TX_SELINUX -> {
                    val ctx = Posix.selinuxContext(data.readString()!!)
                    out.writeNoException(); out.writeString(ctx)
                }
                RootFsProtocol.TX_EXISTS -> {
                    val ok = runCatching { Os.lstat(data.readString()!!) }.isSuccess
                    out.writeNoException(); out.writeInt(if (ok) 1 else 0)
                }
                RootFsProtocol.TX_INFO -> {
                    out.writeNoException(); out.writeInt(Os.getuid()); out.writeInt(android.os.Process.myPid())
                    out.writeString(runCatching {
                        File("/proc/self/attr/current").readText().trimEnd('\u0000', '\n')
                    }.getOrNull())
                }
                RootFsProtocol.TX_SQL -> {
                    val db = data.readString()!!
                    val queries = data.createStringArrayList()!!
                    val tables = SnapshotSql.query(sqlTmp, db, queries)
                    out.writeNoException()
                    out.writeInt(tables.size)
                    tables.forEach { rows ->
                        out.writeInt(rows.size)
                        rows.forEach { row -> out.writeInt(row.size); row.forEach(out::writeString) }
                    }
                }
            }
        } catch (e: Throwable) {
            out.setDataPosition(0); out.setDataSize(0)
            out.writeException(IllegalStateException(e.message ?: e.javaClass.simpleName))
        }
        return true
    }
}

/** App-side handle to the root process. All calls block: use from Dispatchers.IO. */
class RootFsClient(private val binder: IBinder) {
    val fs: FileSystemManager = FileSystemManager.getRemote(call(RootFsProtocol.TX_FS, {}) { readStrongBinder() })

    val isAlive: Boolean get() = binder.isBinderAlive

    fun list(path: String): List<RawEntry> = call(RootFsProtocol.TX_LIST, { writeString(path) }) {
        List(readInt()) { RawEntry.readFrom(this) }
    }

    fun stat(path: String): RawEntry = call(RootFsProtocol.TX_STAT, { writeString(path) }) { RawEntry.readFrom(this) }
    fun exists(path: String): Boolean = call(RootFsProtocol.TX_EXISTS, { writeString(path) }) { readInt() == 1 }
    fun mkdir(path: String) = call(RootFsProtocol.TX_MKDIR, { writeString(path) }) {}
    fun createFile(path: String) = call(RootFsProtocol.TX_CREATE, { writeString(path) }) {}
    fun delete(path: String) = call(RootFsProtocol.TX_DELETE, { writeString(path) }) {}
    fun rename(src: String, dst: String): Boolean =
        call(RootFsProtocol.TX_RENAME, { writeString(src); writeString(dst) }) { readInt() == 1 }
    fun chmod(path: String, mode: Int) = call(RootFsProtocol.TX_CHMOD, { writeString(path); writeInt(mode) }) {}
    fun chown(path: String, uid: Int, gid: Int) =
        call(RootFsProtocol.TX_CHOWN, { writeString(path); writeInt(uid); writeInt(gid) }) {}
    fun selinux(path: String): String? = call(RootFsProtocol.TX_SELINUX, { writeString(path) }) { readString() }

    /**
     * Runs read-only [queries] against a snapshot of the SQLite database at [db] (copied with its
     * WAL, so the owner's live file is never opened). Each result is rows of text columns.
     */
    fun sql(db: String, queries: List<String>): List<List<List<String?>>> =
        call(RootFsProtocol.TX_SQL, { writeString(db); writeStringList(queries) }) {
            List(readInt()) { List(readInt()) { List(readInt()) { readString() } } }
        }

    /** uid, pid and SELinux domain of the root process. */
    fun info(): Triple<Int, Int, String?> = call(RootFsProtocol.TX_INFO, {}) { Triple(readInt(), readInt(), readString()) }

    private inline fun <T> call(code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): T {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(RootFsProtocol.DESCRIPTOR)
            data.write()
            binder.transact(code, data, reply, 0)
            try {
                reply.readException()
            } catch (e: IllegalStateException) {
                throw FsException(e.message ?: "Root operation failed", e)
            }
            return reply.read()
        } finally {
            data.recycle(); reply.recycle()
        }
    }
}

/** Root side of [RootFsClient.sql]. */
private object SnapshotSql {
    fun query(tmpDir: File, db: String, queries: List<String>): List<List<List<String?>>> {
        val src = File(db)
        if (!src.isFile) throw FsException("No database at $db")
        tmpDir.mkdirs()
        val copy = File(tmpDir, "snapshot-${System.nanoTime()}.db")
        val extras = listOf("-wal", "-shm", "-journal")
        try {
            src.copyTo(copy, overwrite = true)
            File("$db-wal").takeIf { it.isFile }?.copyTo(File(copy.path + "-wal"), overwrite = true)
            val sqlite = android.database.sqlite.SQLiteDatabase.openDatabase(
                copy.path, null,
                android.database.sqlite.SQLiteDatabase.OPEN_READWRITE or
                    android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            return sqlite.use { d ->
                queries.map { q ->
                    d.rawQuery(q, null).use { c ->
                        buildList {
                            while (c.moveToNext()) add(List(c.columnCount) { i -> if (c.isNull(i)) null else c.getString(i) })
                        }
                    }
                }
            }
        } finally {
            copy.delete()
            extras.forEach { File(copy.path + it).delete() }
        }
    }
}
