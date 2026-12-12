package com.trydent.files.core.modzip

import androidx.compose.runtime.Immutable
import com.trydent.files.core.root.ModuleFeature
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import kotlinx.serialization.Serializable

/**
 * A zip file on the device and, if it's a root module (Magisk, KernelSU, APatch: a module.prop at
 * the top of the zip), what its module.prop says. Zips that aren't modules are kept too (with
 * [isModule] false), so the next scan doesn't open them again.
 */
@Immutable
@Serializable
data class ModuleZip(
    val location: FsLocation,
    val name: String,
    val size: Long,
    val lastModified: Long,
    val isModule: Boolean = false,
    /** Null when the module.prop couldn't be read or has no id (see [parseError]). */
    val id: String? = null,
    val moduleName: String? = null,
    val version: String? = null,
    val versionCode: Long = 0,
    val author: String? = null,
    val description: String? = null,
    val features: Set<ModuleFeature> = emptySet(),
    val parseError: String? = null,
) {
    val path: String get() = location.path
    val folder: FsLocation? get() = location.parent
    val isUnknown: Boolean get() = id == null
    val title: String get() = moduleName ?: id ?: name

    /** "v3.11" or, with no version, "code 199424". */
    val versionShort: String get() = version ?: "code $versionCode"

    /** "v3.11 (code 199424)", or just "v2.2.2 (7954)" when the version already shows the code. */
    val versionWithCode: String get() = versionWithCode(version, versionCode)

    /** "Version v3.11 (code 199424)". */
    val versionLong: String get() = if (version == null) "Version code $versionCode" else "Version $versionWithCode"

    fun toItem() = FileItem(location = location, isDirectory = false, size = size, lastModified = lastModified)
}

/** The installed copy of a module, from /data/adb/modules (needs root). */
@Immutable
data class InstalledModule(
    val version: String?,
    val versionCode: Long,
    val enabled: Boolean,
    val updatePending: Boolean,
    val removePending: Boolean,
) {
    val versionShort: String get() = version ?: "code $versionCode"
    val versionWithCode: String get() = versionWithCode(version, versionCode)
}

/** "v3.11 (code 199424)"; the code is left out when the version name already has it ("v2.2.2 (7954)"). */
internal fun versionWithCode(version: String?, code: Long): String {
    if (version == null) return "code $code"
    val shown = code >= 100 && Regex("(?<![0-9])$code(?![0-9])").containsMatchIn(version)
    return if (shown) version else "$version (code $code)"
}

/** How a module zip compares with the installed module. */
enum class ModuleRelation { Unknown, NotInstalled, Newer, Same, Older }

/** Every zip of one module on the device, newest version first. */
@Immutable
data class ModuleZipGroup(
    val id: String,
    val name: String,
    val files: List<ModuleZip>,
    /** Null when it isn't installed, or when installed modules can't be read (see [installedKnown]). */
    val installed: InstalledModule?,
    /** Installed modules were read (root is granted), so [installed] means something. */
    val installedKnown: Boolean,
) {
    /** The zip to keep: the highest version, and of several copies of it the most recently modified. */
    val newest: ModuleZip get() = files.first()

    /** Older versions, and extra copies of the newest: what a cleanup removes. */
    val reclaimable: List<ModuleZip> by lazy { files.drop(1) }
    val reclaimableBytes: Long by lazy { reclaimable.sumOf { it.size } }
    val totalBytes: Long by lazy { files.sumOf { it.size } }

    /** Zips whose version is the installed one or lower: flashing them would change nothing. */
    val coveredByInstalled: List<ModuleZip> by lazy { installed?.let { i -> files.filter { it.versionCode <= i.versionCode } }.orEmpty() }

    fun relationOf(file: ModuleZip): ModuleRelation {
        if (!installedKnown) return ModuleRelation.Unknown
        val i = installed ?: return ModuleRelation.NotInstalled
        return when {
            file.versionCode > i.versionCode -> ModuleRelation.Newer
            file.versionCode == i.versionCode -> ModuleRelation.Same
            else -> ModuleRelation.Older
        }
    }

    fun extraCopiesOfNewest(): List<ModuleZip> = files.filter { it !== newest && it.versionCode == newest.versionCode }
}

@Immutable
data class ModuleZipProgress(val found: Int = 0, val read: Int = 0, val running: Boolean = false)

/** The latest finished scan, with what's installed. */
@Immutable
data class ModuleZipState(
    /** Module zips only (readable or not). */
    val zips: List<ModuleZip> = emptyList(),
    val groups: List<ModuleZipGroup> = emptyList(),
    /** Zips with a module.prop that couldn't be read. */
    val unknown: List<ModuleZip> = emptyList(),
    val scanned: Boolean = false,
    val installedKnown: Boolean = false,
) {
    val totalBytes: Long = zips.sumOf { it.size }
    val reclaimable: List<ModuleZip> = groups.flatMap { it.reclaimable }
    val reclaimableBytes: Long = reclaimable.sumOf { it.size }

    fun groupOf(id: String?): ModuleZipGroup? = id?.let { i -> groups.firstOrNull { it.id == i } }
    fun zipAt(path: String): ModuleZip? = zips.firstOrNull { it.path == path }
}
