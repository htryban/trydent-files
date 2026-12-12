package com.trydent.files.core.autobackup

import com.trydent.files.core.storage.Volume
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem

/**
 * One mapping from places on the phone to folders inside a plan's destination, shared by the engine
 * and the screens (destinationPathFor). Local and root views of internal storage are the same place.
 */
class BackupPaths(private val primary: String, private val volumes: List<Volume>) {
    private val internal = clean(primary)

    /** A path for comparing: the root views of internal storage become the app's own view of it. */
    fun canon(loc: FsLocation): String {
        val p = clean(loc.path)
        for (alias in ALIASES) {
            if (p == alias) return internal
            if (p.startsWith("$alias/")) return internal + p.substring(alias.length)
        }
        return p
    }

    /** The top of internal storage or of another volume: a folder a mirror must never clean out. */
    fun isStorageRoot(loc: FsLocation): Boolean {
        val c = canon(loc)
        return c == internal || volumes.any { clean(it.path) == c }
    }

    /** The folder or file name inside the destination for [loc], without a leading slash. */
    fun relativeFor(loc: FsLocation): String {
        val c = canon(loc)
        if (c == internal || c.startsWith("$internal/")) return INTERNAL + c.substring(internal.length)
        for (v in volumes) {
            if (v.primary) continue
            val vp = clean(v.path)
            if (c == vp || c.startsWith("$vp/")) return safeName(v.label) + c.substring(vp.length)
        }
        val rest = c.trimStart('/')
        return if (loc.fsId == RootFileSystem.ID) "Root" + (if (rest.isEmpty()) "" else "/$rest")
        else "Device" + (if (rest.isEmpty()) "" else "/$rest")
    }

    /**
     * Where each of a backup's chosen folders goes inside the destination, in order. One folder: its
     * contents go straight into the destination (Dashcam/Normal into /Backups/Dashcam, not
     * /Backups/Dashcam/Internal storage/…/Normal). Several, or one along with the phone setup: a
     * subfolder each, named after the folder. A whole-phone backup keeps the storage's own layout.
     */
    fun uploadLayout(sources: BackupSources): List<String> {
        if (sources.wholeDevice) return sources.folders.map { relativeFor(it) }
        val flat = sources.folders.size == 1 && sources.setup.isEmpty()
        return DownloadPaths.layout(sources.folders, flat) { relativeFor(it).substringAfterLast('/') }
    }

    /** A source's name in a [FolderLayout]: the same place reached through local or root is one key. */
    fun sourceKey(loc: FsLocation): String =
        if (loc.fsId == LocalFileSystem.ID || loc.fsId == RootFileSystem.ID) canon(loc) else "${loc.fsId}:${clean(loc.path)}"

    /** Which destination a [FolderLayout] was made for. */
    fun destKey(dest: FsLocation?): String = dest?.let { "${it.fsId}:${clean(it.path)}" }.orEmpty()

    /**
     * Where each of [plan]'s folders goes inside its destination ("" for straight into it), for uploads and
     * downloads alike. Once a plan has run, a folder keeps the place [saved] says it had, so taking a folder
     * out of a plan never moves the others (two folders down to one stays in subfolders). Only a folder
     * that went straight into the destination gets a subfolder of its own when another one joins it.
     */
    fun planLayout(plan: BackupPlan, saved: FolderLayout?, rootLabel: (FsLocation) -> String): List<String> {
        val s = plan.sources
        if (plan.direction == PlanDirection.Upload && s.wholeDevice) return uploadLayout(s)
        val download = plan.direction == PlanDirection.Download
        val flat = if (download) s.folders.size <= 1 else s.folders.size == 1 && s.setup.isEmpty()
        val names = if (download) DownloadPaths.layout(s.folders, false, rootLabel)
        else DownloadPaths.layout(s.folders, false) { relativeFor(it).substringAfterLast('/') }
        val old = saved?.takeIf { it.dest == destKey(plan.destination) }?.dirs.orEmpty()
        return DownloadPaths.stable(s.folders.map { sourceKey(it) }, names, flat, old)
    }

    companion object {
        const val INTERNAL = "Internal storage"
        private val ALIASES = listOf("/data/media/0", "/storage/emulated/0", "/sdcard", "/storage/self/primary")

        fun clean(path: String) = path.trimEnd('/').ifEmpty { "/" }

        /** Volume labels become folder names: no characters file systems refuse. */
        fun safeName(label: String): String =
            label.map { if (it in "\\/:*?\"<>|" || it.code < 32) '_' else it }.joinToString("").trim().trim('.')
                .ifEmpty { "Storage" }
    }
}
