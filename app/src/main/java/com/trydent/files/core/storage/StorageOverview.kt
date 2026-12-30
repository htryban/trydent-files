package com.trydent.files.core.storage

import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Bytes of the files on a volume by type; the rest of the used space (apps, app data, system) isn't in it. */
@Immutable
data class StorageBreakdown(
    val volumePath: String,
    val bytes: Map<TypeGroup, Long>,
    val filesBytes: Long,
    val at: Long = System.currentTimeMillis(),
)

/**
 * A quick breakdown of internal storage for the Home card: one MediaStore query, no folder walk.
 * It does nothing until [refresh] is first called, so it costs nothing unless a chart style uses it.
 */
@OptIn(FlowPreview::class)
class StorageOverview(
    private val context: Context,
    private val storage: StorageRepository,
    changes: Flow<FsLocation>,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<StorageBreakdown?>(null)
    /** The latest breakdown, or null until the first one is read (or without All files access). */
    val state: StateFlow<StorageBreakdown?> = _state.asStateFlow()
    private val _loading = MutableStateFlow(true)
    /** True until the first read has finished (or can't happen without All files access): Home shows a spinner. */
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    @Volatile private var used = false
    private val lock = Mutex()

    init {
        scope.launch {
            changes.filter { it.fsId == LocalFileSystem.ID }.debounce(2000).collect { if (used) refresh(force = true) }
        }
    }

    /** Reads the breakdown unless a recent one exists (or a read is already running). */
    fun refresh(force: Boolean = false) {
        used = true
        scope.launch {
            if (!lock.tryLock()) return@launch // a read is already running: it'll publish the result
            try {
                val last = _state.value
                if (!force && last != null && System.currentTimeMillis() - last.at < 10_000) return@launch
                if (!storage.hasAllFilesAccess) { _state.value = null; return@launch }
                val result = withContext(Dispatchers.IO) { runCatching { read(storage.primaryPath) }.getOrNull() }
                if (result != null) _state.value = result
            } finally {
                _loading.value = false
                lock.unlock()
            }
        }
    }

    private fun read(path: String): StorageBreakdown {
        val bytes = HashMap<TypeGroup, Long>()
        var total = 0L
        val uri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
        // Folder rows have format 12289 (MTP association); their size isn't file data.
        val selection = "${MediaStore.Files.FileColumns.DATA} LIKE ? AND format != 12289"
        val args = arrayOf("${path.trimEnd('/')}/%")
        // Trashed and pending files take space too (a phone's trash can hold gigabytes): count them in their types.
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.contentResolver.query(
                uri, projection,
                Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                },
                null,
            )
        } else context.contentResolver.query(uri, projection, selection, args, null)
        cursor?.use { c ->
            while (c.moveToNext()) {
                val size = indexedSize(c.getLong(1), c.getString(0))
                if (size <= 0) continue
                var group = TypeGroup.ofName(c.getString(0)?.substringAfterLast('/') ?: "")
                if (group == TypeGroup.Other) group = when (c.getInt(2)) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> TypeGroup.Images
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> TypeGroup.Videos
                    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> TypeGroup.Audio
                    else -> TypeGroup.Other
                }
                bytes[group] = (bytes[group] ?: 0L) + size
                total += size
            }
        }
        return StorageBreakdown(path, bytes, total)
    }
}
