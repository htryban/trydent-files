package com.trydent.files.core.autobackup

import com.trydent.files.core.diag.DiagLog
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Process
import android.util.Log
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.root.RootState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.time.Instant

/**
 * Saves the phone's own setup (root modules, LSPosed, home screen, settings, connections, app list)
 * into a private staging folder, in a form that is easy to restore. The backup engine then copies that
 * folder like any other source, under [BackupRules.SETUP_FOLDER].
 *
 * Layout under [base]: "Phone setup/" is what gets backed up; "work/" holds scratch files and "fp/" the
 * fingerprint of each archive's inputs. A file is only rebuilt when its inputs changed, so a quiet day
 * leaves every file (and its modified time) alone and the engine copies nothing.
 * Root writes some of the files, then hands them to the app's uid and SELinux context so the app can
 * read them and delete them with the plan.
 */
class PhoneSetup(private val root: RootManager, private val base: File) {
    val stage = File(base, BackupRules.SETUP_FOLDER)
    private val work = File(base, "work")
    private val fps = File(base, "fp")

    private val errors = ArrayList<String>()
    private val notes = ArrayList<String>()
    private val saved = ArrayList<SetupPart>()
    private var launcher: String? = null
    private var rootKind = ""
    private var rootVersion = ""
    private var contextLabel: String? = null
    private var onStep: (String) -> Unit = {}

    /** Saves [parts]; returns what went wrong ("part: message"). Never throws, except to cancel. */
    suspend fun capture(parts: Set<SetupPart>, step: (String) -> Unit): List<String> {
        errors.clear(); notes.clear(); saved.clear(); launcher = null
        onStep = step
        try {
            withContext(Dispatchers.IO) {
                stage.mkdirs(); work.mkdirs(); fps.mkdirs()
                contextLabel = null
                sh("find ${q(stage.path)} ${q(work.path)} -name '*.building' -delete 2>/dev/null")
            }
            detectRoot()
            val steps = listOf<Triple<SetupPart, String, suspend () -> Unit>>(
                Triple(SetupPart.RootModules, "root modules", ::rootModules),
                Triple(SetupPart.LSPosed, "LSPosed", ::lsposed),
                Triple(SetupPart.HomeScreen, "home screen", ::homeScreen),
                Triple(SetupPart.Settings, "settings", ::settings),
                Triple(SetupPart.Connections, "Wi-Fi and Bluetooth", ::connections),
                Triple(SetupPart.AppList, "app list", ::appList),
            )
            for ((part, label, run) in steps) {
                currentCoroutineContext().ensureActive()
                if (part !in parts) { dropPart(part); continue }
                onStep("Saving phone setup: $label")
                val before = errors.size
                try {
                    run()
                    if (errors.size == before) saved += part
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    DiagLog.w(TAG, "$label failed", e)
                    errors += "$label: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            currentCoroutineContext().ensureActive()
            onStep("Saving phone setup: notes")
            withContext(Dispatchers.IO) { writeReadme(); writeManifest(parts) }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            DiagLog.w(TAG, "phone setup failed", e)
            errors += e.message ?: e.javaClass.simpleName
        } finally {
            withContext(NonCancellable) {
                runCatching {
                    sh("find ${q(stage.path)} ${q(work.path)} -name '*.building' -delete 2>/dev/null")
                    sh("chown -R ${uid()}:${uid()} ${q(base.path)}" + (ctx()?.let { "; chcon -R $it ${q(base.path)}" } ?: ""))
                }
            }
        }
        return errors.toList()
    }

    // ---- parts ----

    private suspend fun rootModules() {
        val dir = File(stage, "root")
        dir.mkdirs()
        text(File(dir, "root-kind.txt"), buildString {
            append("Root: ").append(rootKind).append('\n')
            if (rootVersion.isNotEmpty()) append("Version: ").append(rootVersion).append('\n')
        })
        val raw = sh(
            """
            for d in /data/adb/modules/*/; do
              [ -d "${'$'}d" ] || continue
              echo "@@ ${'$'}d"; cat "${'$'}d/module.prop" 2>/dev/null; echo
              [ -e "${'$'}d/disable" ] && echo "#disable"
              [ -e "${'$'}d/remove" ] && echo "#remove"
            done
            true
            """.trimIndent(),
        ).lines
        val modules = ArrayList<List<String>>()
        var cur: ArrayList<String>? = null
        for (l in raw) {
            if (l.startsWith("@@ ")) { cur = arrayListOf(l.removePrefix("@@ ")); modules += cur } else cur?.add(l)
        }
        val rows = modules.map { block ->
            val folder = block[0].trimEnd('/').substringAfterLast('/')
            val props = block.drop(1).filter { '=' in it && !it.startsWith("#") }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            val state = when {
                "#remove" in block -> "removing"
                "#disable" in block -> "off"
                else -> "on"
            }
            listOf(props["id"] ?: folder, props["name"].orEmpty(), props["version"].orEmpty(), props["author"].orEmpty(), state)
        }.sortedBy { it[0].lowercase() }
        text(File(dir, "modules.txt"), buildString {
            append("id\tname\tversion\tauthor\tstate\n")
            rows.forEach { append(it.joinToString("\t")).append('\n') }
        })
        // Left out: pending module updates, caches, logs anywhere (they change all day and would
        // rebuild the archive every run), and AdGuard Home's query log and filter lists (re-downloaded).
        val prune = """\( -path adb/modules_update -o -path adb/ksu/cache -o -path adb/lspd/cache -o -path 'adb/agh/bin/data/filters' """ +
            """-o \( -type d \( -name log -o -name log.old -o -name logs \) \) \) -prune -o"""
        val skip = """! -name '*.log' ! -name '*.log.*' ! -name '*.pid' ! -name '*.lock' ! -name 'querylog*'"""
        if (!archive("adb", File(dir, "adb.tar.gz"), "/data", "find adb $prune ! -type d ! -type s $skip -printf '$INV'")) {
            errors += "root modules: couldn't read /data/adb"
        }
    }

    private suspend fun lsposed() {
        val srcDir = "/data/adb/lspd/config"
        val names = listOf("modules_config.db", "modules_config.db-wal", "modules_config.db-shm")
        val inv = lines("find ${names.joinToString(" ") { q("$srcDir/$it") }} -printf '$INV' 2>/dev/null")
        if (inv.none { it.startsWith("$srcDir/modules_config.db\t") }) {
            notes += "LSPosed: not found, skipped"
            File(stage, "lsposed").deleteRecursively()
            return
        }
        val dir = File(stage, "lsposed")
        dir.mkdirs()
        val fp = sha(inv)
        val dbOut = File(dir, "modules_config.db")
        if (dbOut.exists() && File(dir, "lsposed.txt").exists() && readFp("lsposed") == fp) return
        val copy = File(work, "lsposed")
        withContext(Dispatchers.IO) { copy.deleteRecursively(); copy.mkdirs() }
        val cmd = names.joinToString("; ") { n ->
            "[ -e ${q("$srcDir/$n")} ] && cp -f ${q("$srcDir/$n")} ${q(File(copy, n).path)} && ${own(File(copy, n).path)}"
        }
        sh(cmd)
        withContext(Dispatchers.IO) {
            if (!File(copy, names[0]).exists()) throw IllegalStateException("couldn't copy the LSPosed database")
            for (n in names) {
                val s = File(copy, n)
                val d = File(dir, n)
                if (s.exists()) s.copyTo(d, overwrite = true) else d.delete()
            }
            text(File(dir, "lsposed.txt"), lspSummary(File(copy, names[0])))
        }
        writeFp("lsposed", fp)
    }

    private fun lspSummary(db: File): String {
        val out = StringBuilder("LSPosed modules, per user: on or off, and the apps each one applies to.\n\n")
        val d = try {
            SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY)
        } catch (e: Exception) {
            notes += "LSPosed: couldn't read the database for the summary (${e.message})"
            return out.append("The database couldn't be read: ${e.message}\n").toString()
        }
        d.use {
            val tables = rows(d, "SELECT name FROM sqlite_master WHERE type='table'").map { r -> r[0] }.toSet()
            fun has(t: String, col: String) = t in tables && rows(d, "PRAGMA table_info($t)").any { r -> r[1] == col }
            val mods = if (has("modules", "module_pkg_name")) rows(d, "SELECT module_pkg_name, ${if (has("modules", "apk_path")) "apk_path" else "''"} FROM modules ORDER BY 1") else emptyList()
            val state = HashMap<String, MutableList<String>>()
            if (has("modules_state", "enabled")) {
                rows(d, "SELECT module_pkg_name, ${if (has("modules_state", "user_id")) "user_id" else "0"}, enabled FROM modules_state ORDER BY 1, 2").forEach { r ->
                    state.getOrPut(r[0]) { ArrayList() } += "user ${r[1]}: ${if (r[2] == "1") "on" else "off"}"
                }
            }
            val scope = HashMap<String, MutableList<String>>()
            if (has("scope", "app_pkg_name")) {
                rows(d, "SELECT module_pkg_name, app_pkg_name, ${if (has("scope", "user_id")) "user_id" else "0"} FROM scope ORDER BY 1, 2").forEach { r ->
                    scope.getOrPut(r[0]) { ArrayList() } += if (r[2] == "0") r[1] else "${r[1]} (user ${r[2]})"
                }
            }
            if (mods.isEmpty() && state.isEmpty()) out.append("No modules found.\n")
            for (m in mods) {
                out.append(m[0]).append(": ").append(state[m[0]]?.joinToString(", ") ?: "no state").append('\n')
                if (m[1].isNotEmpty()) out.append("  apk: ").append(m[1]).append('\n')
                val apps = scope[m[0]].orEmpty()
                if (apps.isEmpty()) out.append("  applies to: nothing\n")
                else out.append("  applies to (").append(apps.size).append("): ").append(apps.joinToString(", ")).append('\n')
            }
        }
        return out.toString()
    }

    private fun rows(d: SQLiteDatabase, sql: String): List<List<String>> = try {
        d.rawQuery(sql, null).use { c ->
            buildList { while (c.moveToNext()) add((0 until c.columnCount).map { i -> c.getString(i).orEmpty() }) }
        }
    } catch (e: Exception) { emptyList() }

    private suspend fun homeScreen() {
        val dir = File(stage, "home")
        dir.mkdirs()
        val line = lines(
            "cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN 2>/dev/null",
        ).lastOrNull { '/' in it }?.trim().orEmpty()
        val pkg = line.substringBefore('/')
        if (line.isEmpty() || pkg == "android" || pkg.isEmpty()) {
            errors += "home screen: couldn't find the launcher"
            return
        }
        launcher = pkg
        text(File(dir, "launcher.txt"), "package: $pkg\nactivity: $line\n")
        val prune = """\( -name cache -o -name code_cache \) -prune -o"""
        val tar = File(dir, "$pkg.tar.gz")
        val had = archive("home-$pkg", tar, "/", "find data/data/$pkg data/user_de/0/$pkg $prune ! -type d ! -type s -printf '$INV'")
        if (!had) errors += "home screen: no data found for $pkg"
        rawCopy("home-widgets", "/data/system/users/0/appwidgets.xml", File(dir, "appwidgets.xml"))
        rawCopy("home-wallpaper", "/data/system/users/0/wallpaper_info.xml", File(dir, "wallpaper_info.xml"))
        dir.listFiles()?.filter {
            (it.name.endsWith(".tar.gz") && it.name != tar.name) || (it.name.endsWith(".contexts") && it.name != labelsOf(tar).name)
        }?.forEach { it.delete() }
    }

    private suspend fun settings() {
        val dir = File(stage, "settings")
        dir.mkdirs()
        for (ns in listOf("global", "secure", "system")) {
            currentCoroutineContext().ensureActive()
            val r = sh("settings list $ns 2>/dev/null | sort")
            if (r.lines.isEmpty()) { errors += "settings: couldn't read $ns settings"; continue }
            text(File(dir, "$ns.txt"), r.lines.joinToString("\n") + "\n")
        }
        val dis = sh("pm list packages -d --user 0 2>/dev/null | sort")
        if (dis.lines.isEmpty() && dis.code != 0) errors += "settings: couldn't read the disabled apps"
        else text(File(dir, "disabled-apps.txt"), dis.lines.joinToString("\n") + (if (dis.lines.isEmpty()) "" else "\n"))
        val a = "data/system/users/0"
        val p = "data/misc_de/0/apexdata/com.android.permission"
        val finds = "find $a -maxdepth 1 \\( -name appwidgets.xml -o -name wallpaper_info.xml -o -name package-restrictions.xml " +
            "-o -name 'settings_*.xml' -o -name 'mot_settings_*.xml' \\) ! -type d -printf '$INV'; " +
            "find $p -maxdepth 1 \\( -name roles.xml -o -name runtime-permissions.xml \\) ! -type d -printf '$INV'; " +
            "find data/system/notification_policy.xml ! -type d -printf '$INV'; " +
            "find data/system/appops ! -type d -printf '$INV'"
        archive("system-files", File(dir, "system-files.tar.gz"), "/", finds)
    }

    private suspend fun connections() {
        val dir = File(stage, "connections")
        dir.mkdirs()
        val finds = "find data/misc/apexdata/com.android.wifi -maxdepth 1 -name 'WifiConfigStore*.xml' ! -type d -printf '$INV'; " +
            "find data/misc/wifi -maxdepth 1 -name 'WifiConfigStore*.xml' ! -type d -printf '$INV'; " +
            "find data/misc/bluedroid/bt_config.conf ! -type d -printf '$INV'"
        if (!archive("connections", File(dir, "connections.tar.gz"), "/", finds)) {
            notes += "Connections: no Wi-Fi or Bluetooth files found"
        }
    }

    private suspend fun appList() {
        val dir = File(stage, "apps")
        dir.mkdirs()
        val all = sh("pm list packages -f -i -U --show-versioncode --user 0 2>/dev/null | sort")
        if (all.lines.isEmpty()) throw IllegalStateException("couldn't list the apps")
        text(File(dir, "packages.txt"), all.lines.joinToString("\n") + "\n")
        val third = sh("pm list packages -3 -f -i -U --show-versioncode --user 0 2>/dev/null | sort")
        text(File(dir, "packages-third-party.txt"), third.lines.joinToString("\n") + (if (third.lines.isEmpty()) "" else "\n"))
    }

    private fun dropPart(part: SetupPart) {
        val folder = when (part) {
            SetupPart.RootModules -> "root"
            SetupPart.LSPosed -> "lsposed"
            SetupPart.HomeScreen -> "home"
            SetupPart.Settings -> "settings"
            SetupPart.Connections -> "connections"
            SetupPart.AppList -> "apps"
        }
        File(stage, folder).deleteRecursively()
        fps.listFiles()?.filter { it.name.startsWith(folder) || (part == SetupPart.RootModules && it.name.startsWith("adb")) ||
            (part == SetupPart.Settings && it.name.startsWith("system-files")) }?.forEach { it.delete() }
    }

    // ---- building blocks ----

    /**
     * Makes [out] a tar.gz of the files that [find] lists under [baseDir] (each printed with [INV]), and
     * beside it their SELinux labels ([labelsOf]). Kept as is when that listing is unchanged. False when
     * there are no such files.
     *
     * The labels aren't in the archive: Android's tar (toybox 0.8.12) corrupts its memory with --selinux
     * and crashes at random, even on three files (a retry without labels then saved them unlabelled).
     */
    private suspend fun archive(key: String, out: File, baseDir: String, find: String): Boolean {
        val labels = labelsOf(out)
        val inv = lines("cd ${q(baseDir)} && { $find; } 2>/dev/null").filter { '\t' in it }
        if (inv.isEmpty()) { out.delete(); labels.delete(); deleteFp(key); return false }
        val fp = sha(inv)
        // An archive saved before the labels file existed is made again, to get one.
        if (out.exists() && labels.exists() && readFp(key) == fp) return true
        val list = File(work, "$key.list")
        withContext(Dispatchers.IO) { list.writeText(inv.joinToString("\n") { it.substringBefore('\t') } + "\n") }
        val tmp = File(out.path + ".building")
        val r = sh(
            "tar -czf ${q(tmp.path)} -C ${q(baseDir)} -T ${q(list.path)} 2>&1; " +
                "[ -s ${q(tmp.path)} ] && tar -tzf ${q(tmp.path)} >/dev/null 2>&1",
        )
        if (r.code != 0) {
            sh("rm -f ${q(tmp.path)}")
            throw IllegalStateException("${out.name}: tar failed" + (r.lines.firstOrNull()?.let { " ($it)" } ?: ""))
        }
        r.lines.firstOrNull()?.let { notes += "${out.name}: $it" }
        // "<label> <path>" per file, the path as in the archive (relative to baseDir).
        val ltmp = File(labels.path + ".building")
        val l = sh("cd ${q(baseDir)} && tr '\\n' '\\0' < ${q(list.path)} | xargs -0 stat -c '%C %n' > ${q(ltmp.path)} 2>/dev/null; [ -s ${q(ltmp.path)} ]")
        if (l.code != 0) {
            sh("rm -f ${q(tmp.path)} ${q(ltmp.path)}")
            throw IllegalStateException("${out.name}: couldn't read the files' SELinux labels")
        }
        sh("mv -f ${q(tmp.path)} ${q(out.path)} && mv -f ${q(ltmp.path)} ${q(labels.path)} && ${own(out.path)} && ${own(labels.path)}")
        writeFp(key, fp)
        return true
    }

    /** Where [archive] keeps an archive's SELinux labels: name.tar.gz -> name.contexts. */
    private fun labelsOf(archive: File) = File(archive.parentFile, archive.name.removeSuffix(".tar.gz") + ".contexts")

    /** Copies one file as root, only when it changed. Missing source: the copy is removed. */
    private suspend fun rawCopy(key: String, src: String, out: File) {
        val inv = lines("find ${q(src)} ! -type d -printf '$INV' 2>/dev/null").filter { '\t' in it }
        if (inv.isEmpty()) { out.delete(); deleteFp(key); return }
        val fp = sha(inv)
        if (out.exists() && readFp(key) == fp) return
        val tmp = File(out.path + ".building")
        val r = sh("cp -f ${q(src)} ${q(tmp.path)} && mv -f ${q(tmp.path)} ${q(out.path)} && ${own(out.path)}")
        if (r.code != 0) throw IllegalStateException("couldn't copy ${out.name}")
        writeFp(key, fp)
    }

    /** Writes a text file only when its content changed, so its modified time stays put. */
    private fun text(f: File, content: String) {
        f.parentFile?.mkdirs()
        if (f.exists() && runCatching { f.readText() == content }.getOrDefault(false)) return
        f.writeText(content)
    }

    private fun readFp(key: String) = runCatching { File(fps, "$key.txt").readText().trim() }.getOrNull()
    private fun writeFp(key: String, fp: String) { fps.mkdirs(); File(fps, "$key.txt").writeText(fp) }
    private fun deleteFp(key: String) { File(fps, "$key.txt").delete() }

    private fun sha(lines: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        lines.sorted().forEach { md.update(it.toByteArray()); md.update(10) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // ---- root shell ----

    private class Out(val lines: List<String>, val code: Int)

    /** Runs [cmd] as root in its own shell (killed if this is cancelled) and returns its output and exit code. */
    private suspend fun sh(cmd: String): Out {
        val raw = root.execIsolated(cmd + "\nprintf '\\nTFEXIT:%s\\n' \"\$?\"")
        val i = raw.indexOfLast { it.startsWith("TFEXIT:") }
        val code = if (i >= 0) raw[i].removePrefix("TFEXIT:").trim().toIntOrNull() ?: -1 else -1
        var out = if (i >= 0) raw.subList(0, i) else raw
        if (out.lastOrNull() == "") out = out.dropLast(1)
        return Out(out.toList(), code)
    }

    private suspend fun lines(cmd: String) = sh(cmd).lines

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun uid() = Process.myUid()

    private suspend fun ctx(): String? {
        contextLabel?.let { return it.ifEmpty { null } }
        val l = lines("ls -dZ ${q(stage.path)} 2>/dev/null | cut -d' ' -f1").firstOrNull()?.trim().orEmpty()
        contextLabel = if (l.count { it == ':' } >= 3) l else ""
        return contextLabel?.ifEmpty { null }
    }

    /** chown and chcon for one file, as a command fragment. The label is looked up first by [ctx]. */
    private fun own(path: String): String {
        val c = contextLabel?.ifEmpty { null }
        return "chown ${uid()}:${uid()} ${q(path)}" + (c?.let { " && chcon $it ${q(path)}" } ?: "")
    }

    private suspend fun detectRoot() {
        ctx()
        val st = root.state.value as? RootState.Granted
        rootKind = st?.provider ?: "su"
        rootVersion = st?.version.orEmpty()
        val ksud = lines("/data/adb/ksud -V 2>/dev/null").firstOrNull()?.trim().orEmpty()
        val magisk = if (ksud.isEmpty()) lines("magisk -v 2>/dev/null").firstOrNull()?.trim().orEmpty() else ""
        val apd = if (ksud.isEmpty() && magisk.isEmpty()) lines("/data/adb/apd -V 2>/dev/null").firstOrNull()?.trim().orEmpty() else ""
        val detail = ksud.ifEmpty { magisk }.ifEmpty { apd }
        if (detail.isNotEmpty()) rootVersion = if (rootVersion.isEmpty() || detail.contains(rootVersion)) detail else "$rootVersion ($detail)"
    }

    // ---- readme and manifest ----

    private fun writeReadme() {
        text(File(stage, "README.txt"), README)
    }

    private fun writeManifest(parts: Set<SetupPart>) {
        val files = stage.walkTopDown().filter { it.isFile && it.name != "manifest.json" }
            .sortedBy { it.path }.map { it.relativeTo(stage).path to it.length() }.toList()
        val body = buildJsonObject {
            put("savedAt", Instant.now().toString())
            put("app", "Trydent Files")
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("fingerprint", Build.FINGERPRINT)
            put("android", Build.VERSION.RELEASE)
            put("securityPatch", Build.VERSION.SECURITY_PATCH)
            put("root", rootKind)
            put("rootVersion", rootVersion)
            put("launcher", launcher ?: "")
            put("partsRequested", buildJsonArray { SetupPart.entries.filter { it in parts }.forEach { add(JsonPrimitive(it.name)) } })
            put("partsSaved", buildJsonArray { SetupPart.entries.filter { it in saved }.forEach { add(JsonPrimitive(it.name)) } })
            put("errors", JsonArray(errors.map { JsonPrimitive(it) }))
            put("notes", JsonArray(notes.map { JsonPrimitive(it) }))
            put("files", buildJsonObject { files.forEach { (n, s) -> put(n, s) } })
        }
        val pretty = Json { prettyPrint = true }
        val textNow = pretty.encodeToString(JsonObject.serializer(), body) + "\n"
        val f = File(stage, "manifest.json")
        // The time only moves when something else changed, so a quiet day copies nothing.
        val old = runCatching { f.readText() }.getOrNull()
        fun strip(s: String) = s.lines().filterNot { it.contains("\"savedAt\"") }
        if (old != null && strip(old) == strip(textNow)) return
        f.writeText(textNow)
    }

    companion object {
        private const val TAG = "TFBackup"
        /** What find prints per file: path, size, modified time. */
        private const val INV = "%p\\t%s\\t%T@\\n"

        private val README = """
Phone setup, saved by Trydent Files
===================================

This folder holds the phone's own setup. Apps and their data, messages, call logs and Wi-Fi
belong to Swift Backup; keep that backup too. manifest.json says when this was saved, on which
phone and firmware, and what is in it.

What is in here
---------------
root/adb.tar.gz           /data/adb: the root manager's data, root grants and app profiles,
                          modules and their settings (logs and caches left out)
*.contexts                beside each .tar.gz: the SELinux label of every file in it, one
                          "<label> <path>" per line, the path as in the archive
root/modules.txt          each root module: id, name, version, author, on, off or removing
root/root-kind.txt        KernelSU, Magisk or APatch, and the version
lsposed/modules_config.db (+ -wal, -shm)  LSPosed's database; keep the three together
lsposed/lsposed.txt       each LSPosed module, on or off, and the apps it applies to
home/<launcher>.tar.gz    the launcher's data (layout, folders, icons) without caches
home/launcher.txt         the launcher's package and activity
home/appwidgets.xml, wallpaper_info.xml   widgets and wallpaper settings
settings/global.txt, secure.txt, system.txt   the settings, one key=value per line
settings/system-files.tar.gz   default apps, permissions, notification settings, app restrictions
settings/disabled-apps.txt     apps turned off
connections/connections.tar.gz   saved Wi-Fi networks (with passwords) and Bluetooth pairings (with keys).
                          Keep this private.
apps/packages.txt         installed apps: file, installer, uid, version code
apps/packages-third-party.txt   the same for apps you installed

Restoring by hand, on a reset phone
-----------------------------------
1. Install the same firmware and root the phone again (patch the boot image with KernelSU or Magisk).
2. Restore /data/adb. With root: tar -xzpf root/adb.tar.gz -C /data, then put the labels back:
   cd /data && while read -r c f; do chcon "${'$'}c" "${'$'}f"; done < <folder>/root/adb.contexts
   (or restorecon -R /data/adb), then reboot.
3. Install Swift Backup and restore the apps and their data, messages, call logs and Wi-Fi.
4. LSPosed: stop it (or do this from recovery), copy the three modules_config.db files to
   /data/adb/lspd/config/, reboot. lsposed.txt lists what should be on.
5. Home screen: force-stop the launcher, extract home/<launcher>.tar.gz with
   tar -xzpf <file> -C /, put the labels back from home/<launcher>.contexts the same way (from /),
   copy appwidgets.xml back to /data/system/users/0/ only if you know you need it, run
   restorecon -R on the launcher's data folders, reboot.
6. Settings: apply the lines you want with settings put <global|secure|system> <key> <value>.
   Never copy the raw settings_*.xml files over a running system.
7. Sign in to your accounts, add fingerprints, set up 2FA apps and banking apps again. Data bound to
   the phone's keystore can't be restored.
""".trimStart()
    }
}
