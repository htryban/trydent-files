package com.trydent.files.core.vfs

/** Looks file systems up by id. Network/cloud file systems register here as accounts are added. */
class FileSystems(vararg initial: FileSystem) {
    private val map = linkedMapOf<String, FileSystem>().apply { initial.forEach { put(it.id, it) } }

    operator fun get(id: String): FileSystem =
        synchronized(map) { map[id] } ?: throw FsException("This location isn't connected any more")

    operator fun get(location: FsLocation): FileSystem = get(location.fsId)

    /** Null once an account was signed out: for screens still showing it while they close. */
    fun find(id: String): FileSystem? = synchronized(map) { map[id] }

    fun all(): List<FileSystem> = synchronized(map) { map.values.toList() }

    fun register(fs: FileSystem) { synchronized(map) { map[fs.id] = fs } }
    fun unregister(id: String) { synchronized(map) { map.remove(id) } }
}
