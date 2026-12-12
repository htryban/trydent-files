package com.trydent.files.core.autobackup

import com.trydent.files.core.vfs.FsLocation

/**
 * Where each source of a download plan lands inside its destination folder. Shared by the engine and the
 * screens, so the preview says what the run does.
 */
object DownloadPaths {
    /**
     * One folder name per source, in order. A single source gets "" (its contents go straight into the
     * destination, so NAS/Music into /sdcard/Music doesn't make Music/Music). Several sources each get a
     * subfolder named after the source folder (the connection or account name for a top-level folder),
     * with " (2)" added to names that clash.
     */
    fun layout(sources: List<FsLocation>, flat: Boolean = sources.size <= 1, rootName: (FsLocation) -> String): List<String> {
        if (flat) return sources.map { "" }
        val used = HashSet<String>()
        return sources.map { loc ->
            val base = BackupPaths.safeName(if (loc.path.trim('/').isEmpty()) rootName(loc) else loc.name)
            var name = base
            var n = 2
            while (!used.add(name.lowercase())) name = "$base (${n++})"
            name
        }
    }

    /** "RAFT/Music", or just "RAFT" for the top of a connection. */
    fun sourceText(loc: FsLocation, fsLabel: String): String {
        val rest = loc.path.trim('/')
        return if (rest.isEmpty()) fsLabel else "$fsLabel/$rest"
    }
}
