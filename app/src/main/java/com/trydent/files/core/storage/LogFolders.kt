package com.trydent.files.core.storage

/** Where Android and the root tools keep logs (all but the shared-storage ones need root). */
object LogFolders {
    /** Folders worth listing, with the name "Open folder" shows. Missing ones are skipped. */
    val folders: List<Pair<String, String>> = listOf(
        "/data/tombstones" to "Crash dumps", // native crashes
        "/data/vendor/tombstones" to "Vendor crash dumps",
        "/data/anr" to "ANR traces",
        "/data/system/dropbox" to "System crash reports", // crash, ANR and wtf entries, some .gz
        "/data/adb/ksu/log" to "KernelSU",
        "/data/adb/lspd/log" to "LSPosed",
        "/data/user_de/0/com.android.shell/files/bugreports" to "Bug reports",
        "/data/misc/update_engine_log" to "Update engine",
        "/data/misc/recovery" to "Recovery",
        "/cache/recovery" to "Recovery (cache)",
        "/sys/fs/pstore" to "Last kernel log", // after a crash
        "/data/misc/logd" to "Persistent logcat", // when enabled
        "/data/vendor/log" to "Vendor logs",
        "/data/misc/perfetto-traces" to "Perfetto traces",
    )

    /** Single files that are logs. */
    val files: List<String> = listOf(
        "/cache/magisk.log", // Magisk phones
    )

    fun label(path: String): String? = folders.firstOrNull { it.first == path.trimEnd('/') }?.second
}
