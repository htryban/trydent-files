package com.trydent.files.core.root

import com.trydent.files.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/** A build output in a project folder. */
data class ProjectFile(val path: String, val size: Long, val modified: Long) {
    val name: String get() = path.substringAfterLast('/')
}

/** A git checkout in one of the user's project folders, and what it builds. */
data class ModuleProject(
    val folder: String,
    /** The origin remote as a web link (credentials taken out), if there is one. */
    val repo: String?,
    /** Root module ids from its module.prop files. */
    val moduleIds: Set<String>,
    /** App packages from its manifests and Gradle files. */
    val packages: Set<String>,
    /** Newest first. */
    val zips: List<ProjectFile>,
    /** Newest first; signing leftovers (aligned, unsigned) left out. */
    val apks: List<ProjectFile>,
) {
    val name: String get() = folder.substringAfterLast('/')
}

data class ProjectsState(val scanning: Boolean = false, val scanned: Boolean = false, val projects: List<ModuleProject> = emptyList())

/** Where a module's source link came from, for the sheet's small print. */
enum class LinkOrigin(val label: String) {
    User("Set by you"),
    Project("From the project's git remote"),
    Props("From module.prop"),
    ModuleProp("From the module's META-INF/xposed/module.prop"),
    UpdateJson("From the module's update info"),
    LsposedRepo("From the LSPosed module repository"),
}

data class SourceLink(val url: String, val origin: LinkOrigin) {
    /** "github.com/owner/repo". */
    val short: String get() = url.removePrefix("https://").removePrefix("http://").trimEnd('/')
}

/**
 * Finds the zip (or APK) and the git link of root and LSPosed modules: in the user's own project
 * folders first (git checkouts, read as root), then in what the module says about itself, then online
 * (a module's update json, the LSPosed module repository). Online answers are kept for this run.
 */
class ModuleSources(private val root: RootManager, private val settings: SettingsRepository, scope: CoroutineScope) {
    private val _projects = MutableStateFlow(ProjectsState())
    val projects: StateFlow<ProjectsState> = _projects.asStateFlow()
    private val lock = Mutex()
    private val online = HashMap<String, String?>()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    init {
        // Folders changed in settings: look again.
        scope.launch {
            settings.settings.distinctUntilChangedBy { it.loaded to it.projectFolders }.collect {
                if (it.loaded && _projects.value.scanned) refreshProjects()
            }
        }
    }

    fun ensureScanned(scope: CoroutineScope) {
        if (!_projects.value.scanned && !_projects.value.scanning) scope.launch { refreshProjects() }
    }

    suspend fun refreshProjects() = lock.withLock {
        val folders = settings.settings.value.projectFolders
        if (folders.isEmpty() || !root.isGranted) {
            _projects.value = ProjectsState(scanned = true)
            return@withLock
        }
        _projects.value = _projects.value.copy(scanning = true)
        val found = runCatching { root.execIsolated(scanScript(folders)) }.getOrDefault(emptyList())
        _projects.value = ProjectsState(scanned = true, projects = parse(found))
    }

    fun projectForModule(id: String): ModuleProject? = _projects.value.projects.firstOrNull { id in it.moduleIds }
    fun projectForPackage(pkg: String): ModuleProject? = _projects.value.projects.firstOrNull { pkg in it.packages }

    /** The link to show without going online; null when only [resolveOnline] might find one. */
    fun linkFor(m: RootModule): SourceLink? {
        settings.settings.value.sourceLinks[userKey(m)]?.let { return SourceLink(it, LinkOrigin.User) }
        projectForModule(m.id)?.repo?.let { return SourceLink(it, LinkOrigin.Project) }
        for (k in LINK_PROPS) m.props[k]?.let(::repoOf)?.let { return SourceLink(it, LinkOrigin.Props) }
        m.updateJson?.let(::repoOf)?.let { return SourceLink(it, LinkOrigin.UpdateJson) }
        for (k in LINK_PROPS) m.props[k]?.takeIf(::isWebLink)?.let { return SourceLink(it, LinkOrigin.Props) }
        return null
    }

    fun linkFor(m: LsposedModule): SourceLink? {
        settings.settings.value.sourceLinks[userKey(m)]?.let { return SourceLink(it, LinkOrigin.User) }
        projectForPackage(m.pkg)?.repo?.let { return SourceLink(it, LinkOrigin.Project) }
        // Not a libxposed key, but LSPosed ignores keys it doesn't know: a module can name its repository here.
        for (k in LINK_PROPS) m.props[k]?.let { repoOf(it) ?: it.takeIf(::isWebLink) }?.let { return SourceLink(it, LinkOrigin.ModuleProp) }
        return null
    }

    /** Asks the module's update json where its zip comes from (HMA, LSPosed and others host it elsewhere). */
    suspend fun resolveOnline(m: RootModule): SourceLink? {
        val url = m.updateJson?.takeIf(::isWebLink) ?: return null
        return cached("u:$url") {
            val o = fetchJson(url) ?: return@cached null
            listOf("zipUrl", "changelog").firstNotNullOfOrNull { k -> o[k]?.jsonPrimitive?.contentOrNull?.let(::repoOf) }
        }?.let { SourceLink(it, LinkOrigin.UpdateJson) }
    }

    /** The module's page in the LSPosed repository (modules.lsposed.org), preferring its own source link. */
    suspend fun resolveOnline(m: LsposedModule): SourceLink? = cached("l:${m.pkg}") {
        if (!PKG.matches(m.pkg)) return@cached null
        val o = fetchJson("https://modules.lsposed.org/module/${m.pkg}.json") ?: return@cached null
        fun str(k: String) = o[k]?.jsonPrimitive?.contentOrNull?.takeIf(::isWebLink)
        str("sourceUrl")?.let { repoOf(it) ?: it } ?: str("url")
    }?.let { SourceLink(it, LinkOrigin.LsposedRepo) }

    private suspend fun cached(key: String, load: suspend () -> String?): String? {
        synchronized(online) { if (key in online) return online[key] }
        val v = runCatching { load() }.getOrNull()
        synchronized(online) { online[key] = v }
        return v
    }

    private suspend fun fetchJson(url: String): JsonObject? = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000; readTimeout = 6000
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@withContext null
            val text = conn.inputStream.use { it.readNBytes(256 * 1024) }.decodeToString()
            runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(lines: List<String>): List<ModuleProject> {
        val out = mutableListOf<ModuleProject>()
        var folder: String? = null
        var repo: String? = null
        val ids = mutableSetOf<String>(); val pkgs = mutableSetOf<String>()
        val zips = mutableListOf<ProjectFile>(); val apks = mutableListOf<ProjectFile>()
        fun flush() {
            val f = folder ?: return
            out += ModuleProject(
                f, repo, ids.toSet(), pkgs.toSet(),
                zips.filterNot { SCRAP_ZIP.containsMatchIn(it.name) || "/src/" in it.path }.sortedWith(shareFirst),
                apks.filterNot { SCRAP_APK.containsMatchIn(it.name) || "/src/" in it.path }.sortedWith(shareFirst),
            )
            repo = null; ids.clear(); pkgs.clear(); zips.clear(); apks.clear()
        }
        for (line in lines) {
            when {
                line.startsWith("@@P ") -> { flush(); folder = line.substring(4) }
                line.startsWith("@@R ") -> if (repo == null) repo = remoteToWeb(line.substring(4).trim())
                line.startsWith("@@I ") -> line.substring(4).trim().takeIf { it.isNotEmpty() }?.let(ids::add)
                line.startsWith("@@K ") -> PKG_DECL.find(line)?.groupValues?.get(1)?.takeIf(PKG::matches)?.let(pkgs::add)
                line.startsWith("@@Z ") -> {
                    val parts = line.substring(4).split(' ', limit = 3)
                    if (parts.size < 3) continue
                    val file = ProjectFile(parts[2], parts[1].toLongOrNull() ?: 0, (parts[0].toLongOrNull() ?: 0) * 1000)
                    when {
                        file.name.endsWith(".zip", true) -> zips += file
                        file.name.endsWith(".apk", true) -> apks += file
                    }
                }
            }
        }
        flush()
        return out.sortedBy { it.name.lowercase() }
    }

    companion object {
        fun userKey(m: RootModule) = "module:${m.id}"
        fun userKey(m: LsposedModule) = "lsposed:${m.pkg}"

        private val LINK_PROPS = listOf("source", "sourceUrl", "repo", "repository", "github", "homepage", "support", "url")
        private val PKG = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")
        private val PKG_DECL = Regex("""(?:package|applicationId|namespace)\s*=?\s*["']([^"']+)["']""")
        private val SCRAP_APK = Regex("""(?i)^app\.apk$|(^|[-_.])(aligned|unaligned|unsigned)[-_.]""")
        private val SCRAP_ZIP = Regex("""(?i)[-_.]res\.zip$""")
        private val SHAREABLE = Regex("""(?i)[-_ ]v?\d+(\.\d+)+|release""")

        /** What someone would share: a versioned or release build before a plain or debug one, then the newest. */
        private val shareFirst = compareByDescending<ProjectFile> { SHAREABLE.containsMatchIn(it.name) && !it.name.contains("debug", true) }
            .thenByDescending { it.modified }
        private val HOSTS = setOf("github.com", "gitlab.com", "codeberg.org", "bitbucket.org")

        fun isWebLink(s: String) = s.startsWith("https://") || s.startsWith("http://")

        /** A git remote (https, ssh or scp-style) as a web link, without any user name or token in it. */
        fun remoteToWeb(remote: String): String? {
            val r = remote.trim().removeSuffix("/").removeSuffix(".git")
            Regex("""^[\w.-]+@([\w.-]+):(.+)$""").find(r)?.let { return "https://${it.groupValues[1]}/${it.groupValues[2]}" }
            Regex("""^(?:https?|ssh|git)://(?:[^@/]*@)?([^/:]+)(?::\d+)?/(.+)$""").find(r)?.let {
                return "https://${it.groupValues[1]}/${it.groupValues[2]}"
            }
            return null
        }

        /** The repository behind a link to one of its files, releases or pages; null if it isn't on a known git host. */
        fun repoOf(url: String): String? {
            val m = Regex("""^https?://([^/]+)/([^/?#]+)/([^/?#]+)""").find(url.trim())
            val host = m?.groupValues?.get(1)?.lowercase()
            if (m != null && host != null) {
                val owner = m.groupValues[2]; val repo = m.groupValues[3].removeSuffix(".git")
                when {
                    host == "raw.githubusercontent.com" || host in HOSTS ->
                        return "https://${if (host == "raw.githubusercontent.com") "github.com" else host}/$owner/$repo"
                    host.endsWith(".github.io") ->
                        return "https://github.com/${host.removeSuffix(".github.io")}/$owner"
                }
            }
            // https://owner.github.io/repo with nothing after it.
            Regex("""^https?://([^/.]+)\.github\.io/([^/?#]+)""").find(url.trim())?.let {
                return "https://github.com/${it.groupValues[1]}/${it.groupValues[2]}"
            }
            return null
        }

        private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

        /**
         * Lists each git checkout under [folders] (3 levels down): its origin remote, module ids,
         * app packages, and its zips and APKs (6 levels down, build caches skipped).
         */
        private fun scanScript(folders: List<String>): String {
            val list = folders.joinToString(" ") { quote(it) }
            val skip = "-name .git -o -name node_modules -o -name intermediates -o -name .gradle -o -name .cxx -o -name tmp -o -name generated -o -name kotlin -o -name cache"
            return """
                for top in $list; do
                  [ -d "${'$'}top" ] || continue
                  find "${'$'}top" -maxdepth 3 \( -name node_modules -o -name build \) -prune -o -name .git -print -prune 2>/dev/null | while IFS= read -r g; do
                    d="${'$'}{g%/.git}"
                    echo "@@P ${'$'}d"
                    [ -f "${'$'}g/config" ] && sed -n '/^\[remote "origin"\]/,/^\[/p' "${'$'}g/config" | grep -m1 'url *=' | sed 's/^[^=]*= *//; s/^/@@R /'
                    find "${'$'}d" -maxdepth 6 \( $skip \) -prune -o -type f \( -name module.prop -o -name AndroidManifest.xml -o -name 'build.gradle*' \) -print 2>/dev/null | head -40 | while IFS= read -r f; do
                      case "${'$'}f" in
                        *module.prop) grep -m1 '^id=' "${'$'}f" | sed 's/^id=/@@I /' ;;
                        *) grep -oE '(package|applicationId|namespace) *=? *"[^"]+"' "${'$'}f" | head -3 | sed 's/^/@@K /' ;;
                      esac
                    done
                    find "${'$'}d" -maxdepth 6 \( $skip \) -prune -o -type f \( -name '*.zip' -o -name '*.apk' \) -print 2>/dev/null | head -200 | while IFS= read -r f; do
                      echo "@@Z ${'$'}(stat -c '%Y %s' "${'$'}f") ${'$'}f"
                    done
                  done
                done
                true
            """.trimIndent()
        }
    }
}
