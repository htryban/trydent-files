package com.trydent.files.core.search

import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem

/**
 * Files and folders the user keeps out of search. An excluded folder takes everything inside
 * it along. The index never records them, and searches skip them, except a search started
 * inside one: searching an excluded folder from within it still works.
 */
object SearchExclusions {
    private val DEVICE = setOf(LocalFileSystem.ID, RootFileSystem.ID)

    /** Browsing as root shows the same files as browsing normally: an exclusion covers both. */
    fun sameFiles(a: String, b: String) = a == b || (a in DEVICE && b in DEVICE)

    fun isDevice(fsId: String) = fsId in DEVICE

    fun clean(path: String) = path.trimEnd('/').ifEmpty { "/" }

    /** [inner] is [outer] or somewhere inside it. */
    fun covers(outer: FsLocation, inner: FsLocation): Boolean {
        if (!sameFiles(outer.fsId, inner.fsId)) return false
        val o = clean(outer.path); val i = clean(inner.path)
        return i == o || o == "/" || i.startsWith("$o/")
    }

    fun same(a: FsLocation, b: FsLocation) = sameFiles(a.fsId, b.fsId) && clean(a.path) == clean(b.path)

    /** The exclusion that keeps [loc] out of search, if any (itself or a folder above it). */
    fun coveringOf(all: List<FsLocation>, loc: FsLocation): FsLocation? = all.firstOrNull { covers(it, loc) }

    /**
     * The exclusions a search obeys. A search of a folder that is itself excluded (or inside an
     * excluded folder) ignores those exclusions; ones further down still apply.
     */
    fun applying(all: List<FsLocation>, scope: SearchScope, folder: FsLocation?): List<FsLocation> =
        if (scope == SearchScope.Folder && folder != null) all.filterNot { covers(it, folder) } else all

    /** Of [applying], the ones that remove something from a search of [scope]: for a folder, those inside it. */
    fun relevant(applying: List<FsLocation>, scope: SearchScope, folder: FsLocation?): List<FsLocation> =
        if (scope == SearchScope.Folder && folder != null) applying.filter { covers(folder, it) }
        else if (scope == SearchScope.Device) applying.filter { isDevice(it.fsId) }
        else applying

    /** Paths the on-device index leaves out. */
    fun devicePaths(all: List<FsLocation>): Set<String> = all.filter { isDevice(it.fsId) }.mapTo(HashSet()) { clean(it.path) }

    fun encode(l: FsLocation) = "${l.fsId}:${l.path}"
    /** Splits at the first ":/": a path starts with '/', and an id may have a colon of its own ("smb:7cadc039"). */
    fun decode(s: String): FsLocation? {
        val i = s.indexOf(":/").takeIf { it > 0 } ?: s.indexOf(':')
        if (i <= 0 || i == s.lastIndex) return null
        return FsLocation(s.substring(0, i), s.substring(i + 1))
    }
}
