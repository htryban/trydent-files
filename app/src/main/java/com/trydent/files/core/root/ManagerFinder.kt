package com.trydent.files.core.root

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.util.zip.ZipFile

enum class ManagerKind(val label: String) {
    KernelSU("KernelSU"),
    Magisk("Magisk"),
    APatch("APatch"),
    Unknown("Root manager"),
}

/** How the app came to know the manager. */
enum class ManagerSource {
    /** The user picked it by package name. */
    Linked,
    /** One of the official package names. */
    KnownPackage,
    /** Found under another package name, by the libraries it bundles or its name. */
    Detected,
}

data class ManagerApp(
    val pkg: String,
    val label: String,
    val kind: ManagerKind,
    val source: ManagerSource,
    val launchable: Boolean,
)

/** An installed app, for the "link manager" picker. */
data class InstalledApp(val pkg: String, val label: String, val system: Boolean)

/**
 * Finds the root manager app. Managers can be hidden or reinstalled under a random package
 * (KernelSU "spoofed" builds, Magisk's "Hide the Magisk app"), so besides the official package
 * names this looks inside each user app for the native libraries managers ship
 * (libksud.so, libmagisk.so, libapd.so), then at app names.
 */
class ManagerFinder(private val context: Context) {
    private val pm: PackageManager get() = context.packageManager

    fun find(linked: String?): ManagerApp? {
        linked?.let { pkg -> app(pkg, ManagerSource.Linked)?.let { return it } }
        KNOWN.keys.forEach { pkg -> app(pkg, ManagerSource.KnownPackage)?.let { return it } }
        return candidates().firstOrNull()
    }

    fun app(pkg: String, source: ManagerSource): ManagerApp? {
        val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return null
        val label = ai.loadLabel(pm).toString()
        return ManagerApp(
            pkg = pkg,
            label = label,
            kind = KNOWN[pkg] ?: kindFromLibs(ai) ?: kindFromName(label) ?: ManagerKind.Unknown,
            source = source,
            launchable = pm.getLaunchIntentForPackage(pkg) != null,
        )
    }

    @Volatile private var cache: Pair<Long, List<ManagerApp>>? = null

    /**
     * User apps that look like root managers, best match first. Reads each APK's zip directory,
     * so the result is kept for a minute.
     */
    fun candidates(): List<ManagerApp> {
        cache?.let { (at, list) -> if (System.currentTimeMillis() - at < 60_000) return list }
        return scan().also { cache = System.currentTimeMillis() to it }
    }

    private fun scan(): List<ManagerApp> {
        val self = context.packageName
        return pm.getInstalledApplications(0)
            .asSequence()
            .filter { it.packageName != self && it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
            // Managers are a few MB; skip the big games instead of walking their zip directories.
            .filter { java.io.File(it.sourceDir).length() < MAX_MANAGER_APK }
            .mapNotNull { ai ->
                val label = ai.loadLabel(pm).toString()
                val byLibs = kindFromLibs(ai)
                val byName = kindFromName(label)
                val kind = byLibs ?: byName ?: return@mapNotNull null
                val score = (if (byLibs != null) 2 else 0) + (if (byName != null) 1 else 0)
                score to ManagerApp(
                    ai.packageName, label, kind, ManagerSource.Detected,
                    launchable = pm.getLaunchIntentForPackage(ai.packageName) != null,
                )
            }
            .sortedByDescending { it.first }
            .map { it.second }
            .toList()
    }

    /** Launchable apps, for picking a manager by hand. */
    fun launchableApps(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { InstalledApp(it.packageName, it.loadLabel(pm).toString(), it.flags and ApplicationInfo.FLAG_SYSTEM != 0) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    fun isInstalled(pkg: String): Boolean = runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess

    private fun kindFromLibs(ai: ApplicationInfo): ManagerKind? = runCatching {
        ZipFile(ai.sourceDir).use { zip ->
            zip.entries().asSequence()
                .map { it.name }
                .filter { it.startsWith("lib/") }
                .firstNotNullOfOrNull { LIBS[it.substringAfterLast('/')] }
        }
    }.getOrNull()

    private fun kindFromName(label: String): ManagerKind? = when {
        MAGISK_NAME.containsMatchIn(label) -> ManagerKind.Magisk
        KSU_NAME.containsMatchIn(label) -> ManagerKind.KernelSU
        APATCH_NAME.containsMatchIn(label) -> ManagerKind.APatch
        else -> null
    }

    companion object {
        private const val MAX_MANAGER_APK = 150L * 1024 * 1024

        /** Official package names. */
        val KNOWN = linkedMapOf(
            "me.weishu.kernelsu" to ManagerKind.KernelSU,
            "com.rifsxd.ksunext" to ManagerKind.KernelSU,
            "com.sukisu.ultra" to ManagerKind.KernelSU,
            "com.topjohnwu.magisk" to ManagerKind.Magisk,
            "io.github.huskydg.magisk" to ManagerKind.Magisk,
            "io.github.vvb2060.magisk" to ManagerKind.Magisk,
            "me.bmax.apatch" to ManagerKind.APatch,
        )

        /** Exact library names: other root tools ship e.g. libmagiskboot.so too. */
        private val LIBS = mapOf(
            "libksud.so" to ManagerKind.KernelSU,
            "libkernelsu.so" to ManagerKind.KernelSU,
            "libmagisk.so" to ManagerKind.Magisk,
            "libmagisk64.so" to ManagerKind.Magisk,
            "libmagiskinit.so" to ManagerKind.Magisk,
            "libapd.so" to ManagerKind.APatch,
            "libkpatch.so" to ManagerKind.APatch,
        )

        private val MAGISK_NAME = Regex("""(?i)\b(magisk|kitsune)""")
        private val KSU_NAME = Regex("""(?i)(kernel\s?su|\bksu|sukisu)""")
        private val APATCH_NAME = Regex("""(?i)\b(apatch|folkpatch)""")
    }
}
