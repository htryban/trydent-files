package com.trydent.files.core.autobackup

import android.content.Context
import android.media.MediaScannerConnection
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** Tells the media store about files a download added, changed or removed, so other apps see them. */
object MediaScan {
    private const val BATCH = 200
    private const val BATCH_TIMEOUT_MS = 60_000L

    /** Only shared storage is indexed: nothing under Android/data, Android/obb or an app's private folders. */
    fun scannable(path: String): Boolean {
        if (!path.startsWith("/storage/") && !path.startsWith("/mnt/media_rw/")) return false
        val parts = path.split('/')
        for (i in 0 until parts.size - 1) {
            if (parts[i] == "Android" && parts[i + 1] in setOf("data", "obb")) return false
        }
        return true
    }

    suspend fun scan(context: Context, paths: List<String>) {
        val list = paths.filter(::scannable).distinct()
        if (list.isEmpty()) return
        for (batch in list.chunked(BATCH)) {
            withTimeoutOrNull(BATCH_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val left = AtomicInteger(batch.size)
                    MediaScannerConnection.scanFile(context, batch.toTypedArray(), null) { _, _ ->
                        if (left.decrementAndGet() == 0 && cont.isActive) cont.resume(Unit)
                    }
                }
            }
        }
    }
}
