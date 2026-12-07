@file:OptIn(UnstableApi::class)

package com.trydent.files.ui.video

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.util.Format as Fmt
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.ui.components.AppBottomSheet
import java.util.Locale

internal class TrackChoice(val group: Tracks.Group, val index: Int, val label: String, val detail: String, val selected: Boolean)

/** The tracks of [type] the player could use. */
internal fun trackChoices(tracks: Tracks, type: Int): List<TrackChoice> {
    val groups = tracks.groups.filter { it.type == type }
    var n = 0
    return groups.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
            n++
            val f = g.getTrackFormat(i)
            TrackChoice(g, i, trackName(f, n), trackDetail(f, type), g.isTrackSelected(i))
        }
    }
}

private fun trackName(f: Format, n: Int): String {
    val language = f.language?.takeIf { it != "und" && it.isNotBlank() }
        ?.let { Locale.forLanguageTag(it).displayLanguage.takeIf { name -> name.isNotBlank() } }
    return when {
        f.label != null && language != null && !f.label!!.contains(language, true) -> "$language · ${f.label}"
        f.label != null -> f.label!!
        language != null -> language
        else -> "Track $n"
    }
}

/** The codec by the name people know it (H.264, AAC), not its mime type. */
private fun codecName(mime: String?): String? = when (mime) {
    null -> null
    "video/avc" -> "H.264"
    "video/hevc" -> "H.265"
    "video/x-vnd.on2.vp8" -> "VP8"
    "video/x-vnd.on2.vp9" -> "VP9"
    "video/av01" -> "AV1"
    "video/mp4v-es" -> "MPEG-4"
    "video/mpeg2" -> "MPEG-2"
    "video/dolby-vision" -> "Dolby Vision"
    "audio/mp4a-latm" -> "AAC"
    "audio/mpeg" -> "MP3"
    "audio/ac3" -> "Dolby Digital"
    "audio/eac3", "audio/eac3-joc" -> "Dolby Digital Plus"
    "audio/true-hd" -> "Dolby TrueHD"
    "audio/vnd.dts", "audio/vnd.dts.hd" -> "DTS"
    "audio/raw" -> "PCM"
    else -> mime.substringAfter('/').removePrefix("x-").uppercase()
}

private fun trackDetail(f: Format, type: Int): String {
    val codec = codecName(f.sampleMimeType)
    val channels = f.channelCount.takeIf { type == C.TRACK_TYPE_AUDIO && it > 0 }?.let {
        when (it) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$it channels" }
    }
    return listOfNotNull(codec.takeIf { type == C.TRACK_TYPE_AUDIO }, channels).joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpeedSheet(current: Float, onPick: (Float) -> Unit, onDismiss: () -> Unit) {
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            SheetTitle("Playback speed")
            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                ChoiceRow(if (s == 1f) "Normal" else "${if (s % 1f == 0f) s.toInt().toString() else s.toString()}×", "", current == s) {
                    onPick(s)
                    onDismiss()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackSheet(
    title: String, type: Int, tracks: Tracks, allowOff: Boolean,
    onPick: (type: Int, group: Tracks.Group?, index: Int) -> Unit, onDismiss: () -> Unit,
) {
    val choices = trackChoices(tracks, type)
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            SheetTitle(title)
            if (allowOff) ChoiceRow("Off", "", choices.none { it.selected }) { onPick(type, null, 0); onDismiss() }
            choices.forEach { t ->
                ChoiceRow(t.label, t.detail, t.selected) { onPick(type, t.group, t.index); onDismiss() }
            }
        }
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(text, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun ChoiceRow(label: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoInfoSheet(item: FileItem, player: Player, onDismiss: () -> Unit) {
    val exo = player as? androidx.media3.exoplayer.ExoPlayer
    val video = exo?.videoFormat
    val audio = exo?.audioFormat
    val rows = buildList {
        add("Name" to item.name)
        add("Location" to "${LocalAppContainer.current.fileSystems[item.location].label} · ${item.location.parent?.path ?: "/"}")
        if (item.size > 0) add("Size" to Fmt.size(item.size))
        if (item.lastModified > 0) add("Modified" to Fmt.dateTime(item.lastModified))
        if (player.duration != C.TIME_UNSET) add("Length" to clock(player.duration))
        if (video != null && video.width > 0) {
            add("Picture" to buildString {
                // Phone videos are often stored sideways with a rotation flag.
                val sideways = video.rotationDegrees % 180 != 0
                append(if (sideways) "${video.height} × ${video.width}" else "${video.width} × ${video.height}")
                codecName(video.sampleMimeType)?.let { append(" · $it") }
                if (video.frameRate > 0) append(" · ${"%.0f".format(video.frameRate)} fps")
            })
        }
        if (audio != null) {
            add("Sound" to listOfNotNull(
                trackDetail(audio, C.TRACK_TYPE_AUDIO).takeIf { it.isNotEmpty() },
                audio.sampleRate.takeIf { it > 0 }?.let { "${"%.1f".format(it / 1000f).removeSuffix(".0")} kHz" },
            ).joinToString(" · "))
        }
    }
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            SheetTitle("Info")
            rows.forEach { (k, v) ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
                    Text(k, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(v, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
