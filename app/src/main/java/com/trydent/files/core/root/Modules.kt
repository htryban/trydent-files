package com.trydent.files.core.root

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Properties
import java.util.zip.ZipFile

@kotlinx.serialization.Serializable
enum class ModuleFeature(val label: String) {
    WebUI("WebUI"),
    Action("Action"),
    Zygisk("Zygisk"),
    BootScripts("Boot scripts"),
    SystemFiles("System files"),
    SePolicy("SELinux rules"),
    Props("System props"),
    SkipMount("Skip mount"),
    Metamodule("Metamodule"),
}

/** A Magisk/KernelSU/APatch module: a folder in /data/adb/modules. */
data class RootModule(
    val id: String,
    val props: Map<String, String>,
    val path: String,
    val enabled: Boolean,
    val removePending: Boolean,
    val updatePending: Boolean,
    val features: Set<ModuleFeature>,
) {
    val name: String get() = props["name"]?.takeIf { it.isNotBlank() } ?: id
    val version: String? get() = props["version"]?.takeIf { it.isNotBlank() }
    val versionCode: String? get() = props["versionCode"]?.takeIf { it.isNotBlank() }
    val author: String? get() = props["author"]?.takeIf { it.isNotBlank() }
    val description: String? get() = props["description"]?.takeIf { it.isNotBlank() }
    val updateJson: String? get() = props["updateJson"]?.takeIf { it.isNotBlank() }
    val isLsposed: Boolean get() = LSPOSED_ID.containsMatchIn(id) || name.contains("LSPosed", ignoreCase = true)

    private companion object {
        val LSPOSED_ID = Regex("""(?i)lsposed|lspd""")
    }
}

data class ScopeApp(val pkg: String, val label: String, val userId: Int)

/** An Xposed module as LSPosed knows it, filled in with what the package manager says. */
data class LsposedModule(
    val pkg: String,
    val label: String,
    val versionName: String?,
    val installed: Boolean,
    val launchable: Boolean,
    val apkPath: String?,
    val enabledUsers: Set<Int>,
    val scope: List<ScopeApp>,
    val description: String?,
    /** "libxposed API 101", "Xposed API 93 (legacy)", … */
    val api: String?,
    /** META-INF/xposed/module.prop of a modern module (a source=… line gives its repository). */
    val props: Map<String, String> = emptyMap(),
) {
    val enabled: Boolean get() = enabledUsers.isNotEmpty()
}

data class LsposedState(
    val framework: RootModule,
    val modules: List<LsposedModule>,
    val error: String? = null,
)

data class ModulesState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val modules: List<RootModule> = emptyList(),
    val lsposed: LsposedState? = null,
    val error: String? = null,
)

/** Installed root modules and LSPosed modules. Read-only; needs root. */
class ModulesRepository(private val context: Context, private val root: RootManager) {
    private val _state = MutableStateFlow(ModulesState())
    val state: StateFlow<ModulesState> = _state.asStateFlow()
    private val lock = Mutex()
    private val pm: PackageManager get() = context.packageManager

    suspend fun refresh() = lock.withLock {
        if (!root.isGranted) {
            _state.value = ModulesState()
            return@withLock
        }
        _state.update { it.copy(loading = true) }
        val modules = runCatching { loadModules() }
        val list = modules.getOrDefault(emptyList())
        val lsposed = list.firstOrNull { it.isLsposed }?.let { fw ->
            runCatching { LsposedState(fw, loadLsposed()) }
                .getOrElse { LsposedState(fw, emptyList(), it.message ?: "Couldn't read LSPosed's settings") }
        }
        _state.value = ModulesState(
            loading = false,
            loaded = true,
            modules = list,
            lsposed = lsposed,
            error = modules.exceptionOrNull()?.let { it.message ?: "Couldn't read modules" },
        )
    }

    /** Folder size in bytes; runs in its own shell so a big module doesn't hold up other root work. */
    suspend fun sizeOf(module: RootModule): Long? =
        root.execIsolated("du -skx ${quote(module.path)} 2>/dev/null")
            .firstOrNull()?.substringBefore('\t')?.trim()?.toLongOrNull()?.times(1024)

    /**
     * Opens LSPosed's manager: the standalone app if installed, otherwise the parasitic one, which
     * LSPosed shows for the dialer code *#*#5776733#*#* (what its module action button does).
     */
    suspend fun openLsposedManager(): Boolean {
        pm.getLaunchIntentForPackage("org.lsposed.manager")?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(it) }.isSuccess
        }
        val action = if (Build.VERSION.SDK_INT >= 29) "android.telephony.action.SECRET_CODE"
        else "android.provider.Telephony.SECRET_CODE"
        return runCatching {
            root.exec("am broadcast -a $action -d android_secret_code://5776733 android >/dev/null 2>&1; echo ok")
        }.isSuccess
    }

    // ---- root modules ----

    private suspend fun loadModules(): List<RootModule> {
        val out = root.exec(MODULES_SCRIPT)
        val result = mutableListOf<RootModule>()
        var id: String? = null
        val props = LinkedHashMap<String, String>()
        val flags = mutableSetOf<String>()
        var inFlags = false
        fun flush() {
            val m = id ?: return
            result += module(m, LinkedHashMap(props), flags.toSet())
            props.clear(); flags.clear(); inFlags = false
        }
        for (line in out) {
            when {
                line.startsWith("@@M ") -> { flush(); id = line.removePrefix("@@M ").trim() }
                line == "@@F" -> inFlags = true
                inFlags -> line.trim().takeIf { it.isNotEmpty() }?.let(flags::add)
                else -> {
                    val t = line.trim()
                    if (t.isEmpty() || t.startsWith("#")) continue
                    val eq = t.indexOf('=')
                    if (eq > 0) props[t.substring(0, eq).trim()] = t.substring(eq + 1).trim()
                }
            }
        }
        flush()
        return result.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name.trimStart('.', ' ') })
    }

    private fun module(id: String, props: Map<String, String>, flags: Set<String>): RootModule {
        val features = buildSet {
            if ("webroot/" in flags) add(ModuleFeature.WebUI)
            if ("action.sh" in flags) add(ModuleFeature.Action)
            if ("zygisk/" in flags) add(ModuleFeature.Zygisk)
            if (flags.any { it in BOOT_SCRIPTS }) add(ModuleFeature.BootScripts)
            if (flags.any { it in PARTITIONS }) add(ModuleFeature.SystemFiles)
            if ("sepolicy.rule" in flags) add(ModuleFeature.SePolicy)
            if ("system.prop" in flags) add(ModuleFeature.Props)
            if ("skip_mount" in flags) add(ModuleFeature.SkipMount)
            if (props["metamodule"] == "1" || props["metamodule"].equals("true", true)) add(ModuleFeature.Metamodule)
        }
        return RootModule(
            id = id,
            props = props,
            path = "$MODULES_DIR/$id",
            enabled = "disable" !in flags,
            removePending = "remove" in flags,
            updatePending = "update" in flags,
            features = features,
        )
    }

    // ---- LSPosed ----

    private suspend fun loadLsposed(): List<LsposedModule> = withContext(Dispatchers.IO) {
        val fs = root.fs()
        // Newer LSPosed keys everything by package with per-user state; the classic schema uses mids.
        val modern = fs.sql(LSPOSED_DB, listOf(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='modules_state'",
        ))[0].isNotEmpty()
        val (mods, states, scopes) = fs.sql(LSPOSED_DB, if (modern) listOf(
            "SELECT module_pkg_name, apk_path FROM modules",
            "SELECT module_pkg_name, user_id FROM modules_state WHERE enabled = 1",
            "SELECT module_pkg_name, app_pkg_name, user_id FROM scope",
        ) else listOf(
            "SELECT module_pkg_name, apk_path FROM modules",
            "SELECT module_pkg_name, 0 FROM modules WHERE enabled = 1",
            "SELECT m.module_pkg_name, s.app_pkg_name, s.user_id FROM scope s JOIN modules m ON s.mid = m.mid",
        ))
        val enabled = states.groupBy({ it[0].orEmpty() }, { it[1]?.toIntOrNull() ?: 0 })
        val scope = scopes.groupBy({ it[0].orEmpty() }, { ScopeApp(it[1].orEmpty(), appLabel(it[1].orEmpty()), it[2]?.toIntOrNull() ?: 0) })
        mods.mapNotNull { row ->
            val pkg = row[0] ?: return@mapNotNull null
            if (pkg == "lspd") return@mapNotNull null // classic schema's entry for LSPosed itself
            lsposedModule(pkg, row[1], enabled[pkg].orEmpty().toSet(), scope[pkg].orEmpty().sortedWith(scopeOrder))
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    private fun lsposedModule(pkg: String, apk: String?, users: Set<Int>, scope: List<ScopeApp>): LsposedModule {
        val pi = runCatching { pm.getPackageInfo(pkg, PackageManager.GET_META_DATA) }.getOrNull()
        val ai = pi?.applicationInfo
        val apkPath = ai?.sourceDir ?: apk
        val props = xposedProps(apkPath)
        return LsposedModule(
            pkg = pkg,
            label = ai?.loadLabel(pm)?.toString() ?: pkg,
            versionName = pi?.versionName,
            installed = pi != null,
            launchable = pm.getLaunchIntentForPackage(pkg) != null,
            apkPath = apkPath,
            enabledUsers = users,
            scope = scope,
            description = ai?.let(::xposedDescription),
            api = xposedApi(ai, props),
            props = props.orEmpty(),
        )
    }

    private fun xposedDescription(ai: ApplicationInfo): String? {
        val meta = ai.metaData?.get("xposeddescription")
        val text = when (meta) {
            is String -> meta
            is Int -> runCatching { pm.getResourcesForApplication(ai).getString(meta) }.getOrNull()
            else -> null
        }
        return (text ?: ai.loadDescription(pm)?.toString())?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** A modern module's META-INF/xposed/module.prop; null for a legacy module (or an unreadable APK). */
    private fun xposedProps(apk: String?): Map<String, String>? = apk?.let {
        runCatching {
            ZipFile(it).use { zip ->
                zip.getEntry("META-INF/xposed/module.prop")?.let { e ->
                    val p = Properties().apply { zip.getInputStream(e).use(::load) }
                    p.stringPropertyNames().associateWith { k -> p.getProperty(k).trim() }
                }
            }
        }.getOrNull()
    }

    /** Modern modules carry META-INF/xposed/module.prop; legacy ones an xposedminversion meta-data. */
    private fun xposedApi(ai: ApplicationInfo?, props: Map<String, String>?): String? {
        if (props != null) {
            val v = props["targetApiVersion"] ?: props["minApiVersion"]
            return if (v != null) "libxposed API $v" else "libxposed"
        }
        val legacy = ai?.metaData?.get("xposedminversion")?.toString()
        return legacy?.let { "Xposed API $it (legacy)" }
    }

    private fun appLabel(pkg: String): String = when (pkg) {
        "system", "android" -> "System Framework"
        else -> runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
    }

    private val scopeOrder = compareBy<ScopeApp>({ it.pkg != "system" && it.pkg != "android" }, { it.label.lowercase() }, { it.userId })

    companion object {
        const val MODULES_DIR = "/data/adb/modules"
        const val LSPOSED_DB = "/data/adb/lspd/config/modules_config.db"
        private val BOOT_SCRIPTS = setOf("service.sh", "post-fs-data.sh", "post-mount.sh", "boot-completed.sh")
        private val PARTITIONS = setOf("system/", "vendor/", "product/", "system_ext/", "odm/")

        /** One pass over the modules folder: each module's module.prop, then the files that matter. */
        private val MODULES_SCRIPT = """
            for d in $MODULES_DIR/*; do
              [ -d "${'$'}d" ] || continue
              echo "@@M ${'$'}{d##*/}"
              [ -f "${'$'}d/module.prop" ] && cat "${'$'}d/module.prop"
              echo
              echo "@@F"
              for f in disable remove update skip_mount service.sh post-fs-data.sh post-mount.sh boot-completed.sh action.sh sepolicy.rule system.prop; do
                [ -e "${'$'}d/${'$'}f" ] && echo "${'$'}f"
              done
              for f in webroot zygisk system vendor product system_ext odm; do
                [ -d "${'$'}d/${'$'}f" ] && echo "${'$'}f/"
              done
            done
            true
        """.trimIndent()

        private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    }
}
