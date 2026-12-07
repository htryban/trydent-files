package com.trydent.files.core.video

import com.trydent.files.AppContainer
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.components.sortFiles

/** Debug: "video-quiet:..." is the same, muted and without audio focus. "video:<fsId>:<path>" plays a video, with its folder's videos as siblings; "video:close" closes the player. */
suspend fun debugVideo(c: AppContainer, arg: String, quiet: Boolean = false) {
    if (arg == "close") { c.video.close(); return }
    val loc = FsLocation(arg.substringBefore(':'), arg.substringAfter(':'))
    val folder = loc.parent ?: return
    runCatching {
        val items = sortFiles(c.fileSystems[folder].list(folder.path), SortSpec.DEFAULT, foldersFirst = false)
        c.video.open(items, items.firstOrNull { it.location == loc } ?: c.fileSystems[loc].stat(loc.path), quiet)
    }.onFailure { c.ops.message("video: ${it.message}") }
}
