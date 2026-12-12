package com.trydent.files.core.apk

import androidx.compose.runtime.Immutable
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import kotlinx.serialization.Serializable

/** One APK-like file on the device (.apk, or a split bundle: .apks, .xapk, .apkm) and what's inside it. */
@Immutable
@Serializable
data class ApkInfo(
    val location: FsLocation,
    val name: String,
    val size: Long,
    val lastModified: Long,
    /** Null when the file couldn't be read as an APK (see [parseError]). */
    val packageName: String? = null,
    val label: String? = null,
    val versionName: String? = null,
    val versionCode: Long = 0,
    val minSdk: Int = 0,
    val targetSdk: Int = 0,
    /** A split bundle (.apks, .xapk, .apkm) rather than a plain .apk. */
    val isBundle: Boolean = false,
    val parseError: String? = null,
) {
    val path: String get() = location.path
    val folder: FsLocation? get() = location.parent
    val isUnknown: Boolean get() = packageName == null
    val title: String get() = label ?: packageName ?: name
    val extension: String get() = name.substringAfterLast('.', "").lowercase()

    /** "3.2.1" or, with no version name, "code 321". */
    val versionShort: String get() = versionName?.takeIf { it.isNotBlank() } ?: "code $versionCode"

    /** "Version 3.2.1 (code 321)". */
    val versionLong: String
        get() = if (versionName.isNullOrBlank()) "Version code $versionCode" else "Version $versionName (code $versionCode)"

    /** What the delete operation needs; these are plain local files. */
    fun toItem() = FileItem(location = location, isDirectory = false, size = size, lastModified = lastModified)
}

/** What's installed for a package. */
@Immutable
data class InstalledApp(val versionName: String?, val versionCode: Long) {
    val versionShort: String get() = versionName?.takeIf { it.isNotBlank() } ?: "code $versionCode"
}

/** How an APK file compares with the installed app. */
enum class ApkRelation { NotInstalled, Newer, Same, Older }

/** Every APK file of one app on the device, newest version first. */
@Immutable
data class ApkPackage(
    val packageName: String,
    val label: String,
    val files: List<ApkInfo>,
    val installed: InstalledApp?,
) {
    /** The file to keep: the highest version, and of several copies of it the most recently modified. */
    val newest: ApkInfo get() = files.first()

    /** Older versions, and extra copies of the newest one: what a cleanup removes. */
    val reclaimable: List<ApkInfo> by lazy { files.drop(1) }
    val reclaimableBytes: Long by lazy { reclaimable.sumOf { it.size } }
    val totalBytes: Long by lazy { files.sumOf { it.size } }

    /** Files whose version is the installed one or lower: installing them would change nothing. */
    val coveredByInstalled: List<ApkInfo> by lazy { installed?.let { i -> files.filter { it.versionCode <= i.versionCode } }.orEmpty() }

    fun relationOf(file: ApkInfo): ApkRelation {
        val i = installed ?: return ApkRelation.NotInstalled
        return when {
            file.versionCode > i.versionCode -> ApkRelation.Newer
            file.versionCode == i.versionCode -> ApkRelation.Same
            else -> ApkRelation.Older
        }
    }

    /** Files of the newest version beyond the one kept. */
    fun extraCopiesOfNewest(): List<ApkInfo> = files.filter { it !== newest && it.versionCode == newest.versionCode }
}

/** Progress of a scan: files found, then parsed. */
@Immutable
data class ApkScanProgress(val found: Int = 0, val parsed: Int = 0, val running: Boolean = false)

/** The latest finished scan. */
@Immutable
data class ApkScanState(
    val apks: List<ApkInfo> = emptyList(),
    val packages: List<ApkPackage> = emptyList(),
    /** Files that couldn't be read as APKs. */
    val unknown: List<ApkInfo> = emptyList(),
    /** At least one scan has finished. */
    val scanned: Boolean = false,
) {
    val totalBytes: Long = apks.sumOf { it.size }
    val reclaimable: List<ApkInfo> = packages.flatMap { it.reclaimable }
    val reclaimableBytes: Long = reclaimable.sumOf { it.size }

    fun packageOf(name: String?): ApkPackage? = name?.let { n -> packages.firstOrNull { it.packageName == n } }
    fun infoAt(path: String): ApkInfo? = apks.firstOrNull { it.path == path }
}
