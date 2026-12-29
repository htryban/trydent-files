package com.trydent.files.core.provide

import android.content.Intent
import android.webkit.MimeTypeMap
import com.trydent.files.AppContainer
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation

/** Somewhere files can be picked from: a storage volume, a saved server or a cloud account. */
data class PickPlace(val label: String, val location: FsLocation, val kind: Kind, val freeBytes: Long? = null) {
    enum class Kind { Device, Card, Network, Cloud }
    val remote: Boolean get() = kind == Kind.Network || kind == Kind.Cloud
}

/** Every place other apps may be given files from. Root storage is left out on purpose. */
suspend fun AppContainer.pickPlaces(): List<PickPlace> = buildList {
    storage.volumes().forEach {
        add(PickPlace(it.label, it.location, if (it.primary) PickPlace.Kind.Device else PickPlace.Kind.Card, it.freeBytes))
    }
    network.connections.value.forEach { add(PickPlace(it.name, network.home(it), PickPlace.Kind.Network)) }
    fun cloud(location: FsLocation) {
        fileSystems.find(location.fsId)?.let { add(PickPlace(it.label, location, PickPlace.Kind.Cloud)) }
    }
    drive.accounts.value.forEach { cloud(drive.home(it.email)) }
    listOf(dropbox, onedrive).forEach { cloud -> cloud.accounts.value.forEach { a -> cloud(cloud.home(a.id)) } }
}

/** The file types an app asked for: "image/&#42;", "application/pdf"... */
class MimeFilter(types: List<String>) {
    private val types = types.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    private val any = this.types.isEmpty() || this.types.any { it == "*/*" || it == "*" }

    fun accepts(item: FileItem): Boolean {
        if (any) return true
        // The system's own table knows more extensions than the file system reports a type for.
        val candidates = listOfNotNull(item.mimeType, MimeTypeMap.getSingleton().getMimeTypeFromExtension(item.extension))
        return candidates.any { m -> types.any { matches(it, m.lowercase()) } }
    }

    companion object {
        fun matches(wanted: String, mime: String): Boolean =
            wanted == mime || (wanted.endsWith("/*") && mime.startsWith(wanted.dropLast(1)))

        fun of(intent: Intent): MimeFilter {
            val extra = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.filterNotNull().orEmpty()
            return MimeFilter(extra.ifEmpty { listOfNotNull(intent.type) })
        }
    }
}
