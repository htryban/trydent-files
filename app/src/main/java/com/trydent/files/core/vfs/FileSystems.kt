package com.trydent.files.core.vfs

/** Looks file systems up by id. Network/cloud file systems register here as accounts are added. */
class FileSystems(vararg initial: FileSystem) {
    private val map = linkedMapOf<String, FileSystem>().apply { initial.forEach { put(it.id, it) } }

    operator fun get(id: String): FileSystem = map[id] ?: throw FsException("Unknown location “$id”")
    operator fun get(location: FsLocation): FileSystem = get(location.fsId)

    fun all(): List<FileSystem> = map.values.toList()

    fun register(fs: FileSystem) { map[fs.id] = fs }
    fun unregister(id: String) { map.remove(id) }
}
