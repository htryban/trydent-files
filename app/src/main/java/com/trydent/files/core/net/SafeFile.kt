package com.trydent.files.core.net

import com.trydent.files.core.diag.DiagLog
import java.io.File
import java.io.FileOutputStream

/**
 * A small settings file that must never be lost to a bad read: saved connections and their passwords.
 * Writes go to a temporary file (flushed to disk), the previous version becomes [file].bak, then the
 * new one takes [file]'s place. Reading falls back to the .bak copy; if neither can be read, the
 * unreadable file is set aside (never overwritten) before the caller starts over empty.
 */
internal class SafeFile(private val file: File) {
    private val backup = File(file.path + ".bak")
    private val tmp = File(file.path + ".tmp")

    /** [parse]s the file, else its backup. Null when there's nothing (or nothing readable) to load. */
    fun <T> read(parse: (String) -> T): T? {
        for (f in listOf(file, backup)) {
            if (!f.exists()) continue
            try {
                return parse(f.readText()).also { if (f === backup) DiagLog.w(TAG, "${file.name} unreadable, loaded its backup") }
            } catch (e: Exception) {
                DiagLog.w(TAG, "can't read ${f.name}", e)
            }
        }
        if (file.exists() || backup.exists()) {
            val stamp = System.currentTimeMillis()
            for (f in listOf(file, backup)) if (f.exists()) f.renameTo(File("${f.path}.unreadable-$stamp"))
            DiagLog.e(TAG, "${file.name} and its backup are unreadable; kept as .unreadable-$stamp")
        }
        return null
    }

    fun write(text: String) {
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (file.exists()) {
            backup.delete()
            file.renameTo(backup)
        }
        if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't save ${file.name}")
    }

    private companion object {
        const val TAG = "TFSafeFile"
    }
}
