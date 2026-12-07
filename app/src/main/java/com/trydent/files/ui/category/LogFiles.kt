package com.trydent.files.ui.category

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.RootState
import com.trydent.files.core.storage.LogFolders
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.Navigator
import com.trydent.files.ui.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Opening and finding the files of the Logs category. */
object LogFiles {
    private val rotated = Regex("""\.log\.\d+$""", RegexOption.IGNORE_CASE)

    /** System logs often have no extension (tombstone_03, anr_...): those, .log, .log.N and any text file. */
    fun isTextLike(item: FileItem): Boolean =
        !item.isDirectory && (item.extension.isEmpty() || rotated.containsMatchIn(item.name) || TextFiles.isText(item))

    /** Opens a text-like log in the text viewer; false: open it as any other file. */
    fun open(nav: Navigator, item: FileItem, textEditor: Boolean): Boolean {
        if (!textEditor || !isTextLike(item)) return false
        nav.push(Route.TextEditor(item.location))
        return true
    }

    /** The name "Open folder" shows for [f]. */
    fun folderLabel(f: FsLocation): String = (if (f.fsId == RootFileSystem.ID) LogFolders.label(f.path) else null) ?: f.name
}

/** The log folders that exist, as root locations once root is granted. */
@Composable
fun rememberLogFolders(): List<FsLocation> {
    val c = LocalAppContainer.current
    val root by c.root.state.collectAsStateWithLifecycle()
    val granted = root is RootState.Granted
    val found by produceState(emptyList<FsLocation>(), granted) {
        value = if (!granted) emptyList() else withContext(Dispatchers.IO) {
            val fs = c.fileSystems[RootFileSystem.ID]
            LogFolders.folders.map { it.first }.filter { runCatching { fs.exists(it) }.getOrDefault(false) }
                .map { FsLocation(RootFileSystem.ID, it) }
        }
    }
    return found
}
