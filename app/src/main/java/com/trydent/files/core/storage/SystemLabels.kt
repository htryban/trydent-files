package com.trydent.files.core.storage

/**
 * Plain names for a root scan of /data: "Installed apps" for app, app names for package folders,
 * profile names for user ids. Only [SNode.label] changes; paths keep the real names.
 */
object SystemLabels {
    private val top = mapOf(
        "media" to "Your files",
        "app" to "Installed apps",
        "data" to "App data",
        "user" to "App data, other profiles",
        "user_de" to "App data, kept before unlock",
        "misc_ce" to "System data, per profile",
        "misc_de" to "System data, kept before unlock",
        "system_ce" to "System settings, per profile",
        "system_de" to "System settings, kept before unlock",
        "local" to "Local (adb and tools)",
        "dalvik-cache" to "Compiled app code",
        "misc" to "System data",
        "system" to "System settings",
        "incremental" to "Apps installed while downloading",
        "adb" to "Root modules",
        "apex" to "System component updates",
        "ota_package" to "System update download",
        "ota" to "System update",
        "vendor" to "Phone maker's data",
        "vendor_ce" to "Phone maker's data, per profile",
        "vendor_de" to "Phone maker's data, kept before unlock",
        "tombstones" to "Crash reports",
        "anr" to "App freeze reports",
        "cache" to "Cache",
        "rollback" to "App rollback copies",
        "per_boot" to "Virtual RAM and temporary files",
        "preloads" to "Preloaded content",
        "resource-cache" to "Theme overlays",
        "property" to "System properties",
        "app-staging" to "Apps being installed",
        "app-private" to "App private files",
        "app-asec" to "Apps on SD card (old)",
        "app-lib" to "App libraries (old)",
    )

    private val packageName = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    fun apply(root: SNode, appLabel: (String) -> String?, users: Map<String, String>) {
        fun app(pkg: String): String? = if (packageName.matches(pkg)) appLabel(pkg) else null
        fun user(id: String): String? = users[id] ?: if (id.all { it.isDigit() }) "Profile $id" else null
        // Labels the package folders directly under [n].
        fun apps(n: SNode) { for (k in n.children) if (k.isFolder) app(k.name)?.let { k.label = it } }
        fun profiles(n: SNode, inner: (SNode) -> Unit) {
            for (k in n.children) if (k.isFolder) { user(k.name)?.let { k.label = it }; inner(k) }
        }

        for (k in root.children) {
            if (!k.isFolder) continue
            top[k.name]?.let { k.label = it }
            when (k.name) {
                "app" -> for (dir in k.children) {
                    if (!dir.isFolder) continue
                    // ~~random==/com.example-random==: the outer folder gets the app's name, the inner its package.
                    val pkgDir = dir.children.firstOrNull { it.isFolder && it.name.contains('-') } ?: continue
                    val pkg = pkgDir.name.substringBeforeLast('-')
                    pkgDir.label = pkg
                    dir.label = app(pkg) ?: pkg
                }
                "data" -> apps(k)
                "user", "user_de", "misc_ce", "misc_de", "system_ce", "system_de", "vendor_ce", "vendor_de" ->
                    profiles(k) { if (k.name == "user" || k.name == "user_de") apps(it) }
                "media" -> profiles(k) {}
                "local" -> for (d in k.children) when (d.name) {
                    "tmp" -> d.label = "Temporary (adb)"
                    "debian" -> d.label = "Debian (Linux)"
                }
            }
        }
        users["0"]?.let { name -> root.children.firstOrNull { it.name == "media" }?.children?.firstOrNull { it.name == "0" }?.label = "Internal storage ($name)" }
    }

    /** "UserInfo{10:Dual App:…}" lines from `pm list users`, as id → name. */
    fun parseUsers(lines: List<String>): Map<String, String> {
        val re = Regex("UserInfo\\{(\\d+):([^:]*):")
        return lines.mapNotNull { re.find(it)?.let { m -> m.groupValues[1] to m.groupValues[2] } }.toMap()
    }

    /** Mount points strictly inside [base], from /proc/mounts lines. */
    fun mountsUnder(base: String, lines: List<String>): Set<String> {
        val b = base.trimEnd('/') + "/"
        return lines.mapNotNull { l ->
            val p = l.split(' ').getOrNull(1)?.replace("\\040", " ")?.replace("\\011", "\t")?.replace("\\134", "\\") ?: return@mapNotNull null
            p.takeIf { it.startsWith(b) }?.trimEnd('/')
        }.toSet()
    }
}
