package com.trydent.files.core.diag

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A log kept in a file, for the things worth reading the next morning: backup decisions, which address a
 * connection used, crashes. Android's own log holds minutes on a busy phone, so it can't explain a backup
 * that failed overnight. Every line also goes to Android's log.
 *
 * Lives in Android/data/com.trydent.files/files/logs (the user can open and share it from the app or a PC);
 * app.log grows to [MAX_BYTES], then moves to app.1.log and so on, [KEEP] files in all (several weeks).
 */
object DiagLog {
    private const val MAX_BYTES = 1L shl 20
    private const val KEEP = 5

    @Volatile private var dir: File? = null
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "DiagLog").apply { isDaemon = true } }
    private val stamp = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    /** Called once from Application.onCreate: picks the folder and records crashes before the process dies. */
    fun init(context: Context) {
        val app = context.applicationContext
        dir = (app.getExternalFilesDir("logs") ?: File(app.filesDir, "logs")).also { it.mkdirs() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // Written on this thread: the process is about to end, the writer thread may never get to it.
            runCatching { append(line('E', "Crash", "uncaught on ${t.name}", e)) }
            previous?.uncaughtException(t, e)
        }
        i("App", "started, version ${runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()}")
    }

    /** The current log file (may not exist yet). */
    val file: File? get() = dir?.let { File(it, "app.log") }

    /** Every log file, newest first. */
    fun files(): List<File> = dir?.let { d -> (0 until KEEP).map { if (it == 0) File(d, "app.log") else File(d, "app.$it.log") }.filter { it.exists() } }.orEmpty()

    fun i(tag: String, msg: String) {
        Log.i(tag, msg)
        post(line('I', tag, msg, null))
    }

    fun w(tag: String, msg: String, e: Throwable? = null) {
        if (e != null) Log.w(tag, msg, e) else Log.w(tag, msg)
        post(line('W', tag, msg, e))
    }

    fun e(tag: String, msg: String, e: Throwable? = null) {
        if (e != null) Log.e(tag, msg, e) else Log.e(tag, msg)
        post(line('E', tag, msg, e))
    }

    private fun line(level: Char, tag: String, msg: String, e: Throwable?): String {
        val sb = StringBuilder(msg.length + 48)
        sb.append(stamp.get()!!.format(Date())).append(' ').append(level).append(' ').append(tag).append(": ").append(msg).append('\n')
        if (e != null) {
            val sw = StringWriter()
            e.printStackTrace(PrintWriter(sw))
            sw.toString().lineSequence().filter { it.isNotBlank() }.take(40).forEach { sb.append("    ").append(it.trimEnd()).append('\n') }
        }
        return sb.toString()
    }

    private fun post(text: String) {
        if (dir == null) return
        runCatching { writer.execute { runCatching { append(text) } } }
    }

    @Synchronized
    private fun append(text: String) {
        val d = dir ?: return
        val f = File(d, "app.log")
        if (f.length() > MAX_BYTES) rotate(d)
        FileWriter(f, true).use { it.write(text) }
    }

    private fun rotate(d: File) {
        File(d, "app.${KEEP - 1}.log").delete()
        for (n in KEEP - 2 downTo 0) {
            val from = if (n == 0) File(d, "app.log") else File(d, "app.$n.log")
            if (from.exists()) from.renameTo(File(d, "app.${n + 1}.log"))
        }
    }
}
