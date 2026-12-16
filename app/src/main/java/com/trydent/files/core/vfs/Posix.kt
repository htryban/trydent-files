package com.trydent.files.core.vfs

import android.os.Parcel
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File

/** One directory entry with its lstat() data. Shared by the app process and the root process. */
data class RawEntry(
    val name: String,
    val mode: Int,
    val uid: Int,
    val gid: Int,
    val size: Long,
    val mtimeMs: Long,
    val ctimeMs: Long,
    val linkTarget: String?,
    /** For symlinks: whether the target is a directory. For others: S_ISDIR(mode). */
    val isDir: Boolean,
    val childCount: Int,
) {
    val isLink: Boolean get() = OsConstants.S_ISLNK(mode)

    fun writeTo(p: Parcel) {
        p.writeString(name); p.writeInt(mode); p.writeInt(uid); p.writeInt(gid)
        p.writeLong(size); p.writeLong(mtimeMs); p.writeLong(ctimeMs); p.writeString(linkTarget)
        p.writeInt(if (isDir) 1 else 0); p.writeInt(childCount)
    }

    fun toItem(location: FsLocation) = FileItem(
        location = location,
        isDirectory = isDir,
        size = size,
        lastModified = mtimeMs,
        addedAt = ctimeMs,
        isSymlink = isLink,
        linkTarget = linkTarget,
        mode = mode,
        uid = uid,
        gid = gid,
        childCount = if (isDir && childCount >= 0) childCount else null,
    )

    companion object {
        fun readFrom(p: Parcel) = RawEntry(
            name = p.readString()!!, mode = p.readInt(), uid = p.readInt(), gid = p.readInt(),
            size = p.readLong(), mtimeMs = p.readLong(), ctimeMs = p.readLong(), linkTarget = p.readString(),
            isDir = p.readInt() == 1, childCount = p.readInt(),
        )
    }
}

object Posix {
    /** lstat() one path. Throws [FsException] with the errno message on failure. */
    fun stat(path: String, countChildren: Boolean = true): RawEntry {
        val st = try {
            Os.lstat(path)
        } catch (e: ErrnoException) {
            throw FsException(e.message ?: "stat failed", e)
        }
        val isLink = OsConstants.S_ISLNK(st.st_mode)
        var isDir = OsConstants.S_ISDIR(st.st_mode)
        var target: String? = null
        if (isLink) {
            target = runCatching { Os.readlink(path) }.getOrNull()
            isDir = runCatching { OsConstants.S_ISDIR(Os.stat(path).st_mode) }.getOrDefault(false)
        }
        val count = if (isDir && countChildren) File(path).list()?.size ?: -1 else -1
        val name = if (path == "/") "/" else path.trimEnd('/').substringAfterLast('/')
        return RawEntry(name, st.st_mode, st.st_uid, st.st_gid, st.st_size, st.st_mtime * 1000L, st.st_ctime * 1000L, target, isDir, count)
    }

    /** List a directory with lstat() data for every entry. */
    fun list(dir: String): List<RawEntry> {
        val f = File(dir)
        val names = f.list() ?: run {
            val why = try {
                Os.access(dir, OsConstants.R_OK); "Can't read this folder"
            } catch (e: ErrnoException) {
                e.message ?: "Can't read this folder"
            }
            throw FsException(why)
        }
        val base = if (dir.endsWith("/")) dir else "$dir/"
        return names.mapNotNull { name -> runCatching { stat(base + name) }.getOrNull() }
    }

    /** Recursive delete that never follows symlinks (a link is removed, not its target). */
    fun deleteTree(path: String) {
        val st = try {
            Os.lstat(path)
        } catch (e: ErrnoException) {
            throw FsException(e.message ?: "delete failed", e)
        }
        try {
            if (OsConstants.S_ISDIR(st.st_mode)) {
                val base = path.trimEnd('/')
                File(path).list()?.forEach { deleteTree("$base/$it") }
            }
            Os.remove(path) // remove(3): unlink for files and links, rmdir for (now empty) directories
        } catch (e: ErrnoException) {
            throw FsException("${path.substringAfterLast('/')}: ${e.message}", e)
        }
    }

    fun selinuxContext(path: String): String? = runCatching {
        String(Os.getxattr(path, "security.selinux")).trimEnd('\u0000')
    }.getOrNull()

    /** "drwxr-x---" style string for a st_mode. */
    fun modeString(mode: Int): String {
        val type = when {
            OsConstants.S_ISDIR(mode) -> 'd'
            OsConstants.S_ISLNK(mode) -> 'l'
            OsConstants.S_ISCHR(mode) -> 'c'
            OsConstants.S_ISBLK(mode) -> 'b'
            OsConstants.S_ISFIFO(mode) -> 'p'
            OsConstants.S_ISSOCK(mode) -> 's'
            else -> '-'
        }
        val sb = StringBuilder().append(type)
        val bits = intArrayOf(0x100, 0x80, 0x40, 0x20, 0x10, 0x8, 0x4, 0x2, 0x1)
        val chars = "rwxrwxrwx"
        for (i in bits.indices) sb.append(if (mode and bits[i] != 0) chars[i] else '-')
        if (mode and 0x800 != 0) sb.setCharAt(3, if (mode and 0x40 != 0) 's' else 'S')
        if (mode and 0x400 != 0) sb.setCharAt(6, if (mode and 0x8 != 0) 's' else 'S')
        if (mode and 0x200 != 0) sb.setCharAt(9, if (mode and 0x1 != 0) 't' else 'T')
        return sb.toString()
    }

    fun octal(mode: Int): String = "%04o".format(mode and 0xFFF)

    /** Android's fixed AIDs (system/core/libcutils/include/private/android_filesystem_config.h). */
    private val aids = mapOf(
        0 to "root", 1000 to "system", 1001 to "radio", 1002 to "bluetooth", 1003 to "graphics",
        1004 to "input", 1005 to "audio", 1006 to "camera", 1007 to "log", 1008 to "compass",
        1009 to "mount", 1010 to "wifi", 1011 to "adb", 1012 to "install", 1013 to "media",
        1014 to "dhcp", 1015 to "sdcard_rw", 1016 to "vpn", 1017 to "keystore", 1018 to "usb",
        1019 to "drm", 1020 to "mdnsr", 1021 to "gps", 1023 to "media_rw", 1024 to "mtp",
        1026 to "drmrpc", 1027 to "nfc", 1028 to "sdcard_r", 1036 to "logd", 1037 to "shared_relro",
        1041 to "audioserver", 1047 to "cameraserver", 1053 to "webview_zygote", 1068 to "secure_element",
        1073 to "network_stack", 1077 to "external_storage", 1078 to "ext_data_rw", 1079 to "ext_obb_rw",
        2000 to "shell", 2001 to "cache", 2002 to "diag", 3003 to "inet", 3009 to "readproc",
        9997 to "everybody", 9999 to "nobody",
    )

    fun userName(uid: Int): String {
        aids[uid]?.let { return it }
        val user = uid / 100000
        val app = uid % 100000
        return when {
            app in 10000..19999 -> "u${user}_a${app - 10000}"
            app in 20000..29999 -> "u${user}_a${app - 20000}_cache"
            app in 50000..59999 -> "all_a${app - 50000}"
            app in 90000..99999 -> "u${user}_i${app - 90000}"
            else -> aids[app]?.let { if (user == 0) it else "u${user}_$it" } ?: uid.toString()
        }
    }
}
