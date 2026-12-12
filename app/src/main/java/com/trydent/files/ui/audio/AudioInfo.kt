@file:OptIn(UnstableApi::class)

package com.trydent.files.ui.audio

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.runtime.Composable
import androidx.media3.common.util.UnstableApi
import com.trydent.files.core.audio.AudioController
import com.trydent.files.core.util.Format
import com.trydent.files.ui.video.codecName
import com.trydent.files.ui.viewer.InfoRow
import com.trydent.files.ui.viewer.InfoTitle

/** The info panel's rows for the track that's playing. What the file's tags and the player don't say is left out. */
@Composable
internal fun ColumnScope.AudioInfoContent(a: AudioController, onShowInFolder: (() -> Unit)?) {
    val item = a.current ?: return
    InfoTitle(a.title ?: item.name)
    a.artist?.let { InfoRow(Icons.Rounded.Person, "Artist", it) }
    a.album?.let { InfoRow(Icons.Rounded.Album, "Album", it) }
    InfoRow(Icons.Rounded.MusicNote, "File", item.name)
    if (a.durationMs > 0) InfoRow(Icons.Rounded.Schedule, "Length", clock(a.durationMs))
    a.audioFormat?.let { f ->
        val text = listOfNotNull(
            codecName(f.sampleMimeType),
            f.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" },
            f.sampleRate.takeIf { it > 0 }?.let { "${"%.1f".format(it / 1000f).removeSuffix(".0")} kHz" },
        ).joinToString(" · ")
        if (text.isNotEmpty()) InfoRow(Icons.Rounded.GraphicEq, "Format", text)
    }
    if (item.size > 0) InfoRow(Icons.Rounded.SdStorage, "Size", Format.size(item.size))
    if (item.lastModified > 0) InfoRow(Icons.Rounded.CalendarMonth, "Modified", Format.dateTime(item.lastModified))
    InfoRow(Icons.Rounded.Folder, "Folder", item.location.parent?.path ?: "/", onClick = onShowInFolder)
}
