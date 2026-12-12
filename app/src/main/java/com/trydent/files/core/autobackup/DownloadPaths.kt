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

    /**
     * [names] (each source's own subfolder name, from [layout] with flat off) adjusted to the places the
     * sources had in the last run ([saved], by source key): a source keeps its old folder, unless it went
     * straight into the destination and is no longer alone ([flat] false). Sources without a place get
     * their name, with " (2)" added if it is taken.
     */
    fun stable(keys: List<String>, names: List<String>, flat: Boolean, saved: Map<String, String>): List<String> {
        if (keys.none { it in saved }) return if (flat) names.map { "" } else names
        val out = arrayOfNulls<String>(keys.size)
        val used = HashSet<String>()
        keys.forEachIndexed { i, k ->
            val s = saved[k] ?: return@forEachIndexed
            if ((s.isNotEmpty() || flat) && used.add(s.lowercase())) out[i] = s
        }
        return out.mapIndexed { i, s ->
            s ?: run {
                val base = names[i]
                var name = base
                var n = 2
                while (!used.add(name.lowercase())) name = "$base (${n++})"
                name
            }
        }
    }

    /** "RAFT/Music", or just "RAFT" for the top of a connection. */
    fun sourceText(loc: FsLocation, fsLabel: String): String {
        val rest = loc.path.trim('/')
        return if (rest.isEmpty()) fsLabel else "$fsLabel/$rest"
    }
}
