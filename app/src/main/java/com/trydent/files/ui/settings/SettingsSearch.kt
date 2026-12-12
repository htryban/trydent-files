package com.trydent.files.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.SwipeVertical
import androidx.compose.material.icons.rounded.WrapText
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import com.trydent.files.AppContainer
import com.trydent.files.core.settings.AppSettings
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.normalizeSearchText
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent

/** The section whose rows only show up while searching Settings (they live on the Default apps screen). */
const val BUILT_IN_VIEWERS = "Built-in viewers"

/**
 * One searchable setting: the row [content] draws, under [section]. [terms] are extra words people may type:
 * keywords and fixed subtitle text, never text that changes with state (a row must not vanish when toggled).
 * [searchOnly] rows are left out of the normal list.
 */
class SettingEntry(
    val section: String,
    val title: String,
    val terms: String,
    val searchOnly: Boolean = false,
    val content: @Composable () -> Unit,
)

/** The query as normalised words; empty for a blank query. */
fun searchWords(query: String): List<String> = normalizeSearchText(query).split(' ').filter { it.isNotEmpty() }

/** True when every one of [words] starts some word of the entry's title, section or terms. */
fun SettingEntry.matches(words: List<String>): Boolean {
    if (words.isEmpty()) return true
    val hay = normalizeSearchText("$title $section $terms").split(' ').filter { it.isNotEmpty() }
    return words.all { w -> hay.any { it.startsWith(w) } }
}

/** The built-in viewer switches, shared by the Default apps screen and Settings search. */
fun builtInViewerEntries(c: AppContainer, s: AppSettings, searchOnly: Boolean = false): List<SettingEntry> {
    val section = BUILT_IN_VIEWERS
    return listOf(
        SettingEntry(
            section, "Open pictures in Trydent Files",
            "photos images gallery swipe through zoom in another app", searchOnly,
        ) {
            GroupRow(
                "Open pictures in Trydent Files", Icons.Rounded.PhotoLibrary, Accent.Green.tone(),
                subtitle = "Swipe through and zoom in. Off: another app",
                onClick = { c.settings.setBuiltInViewer(!s.builtInViewer) },
                trailing = { Switch(checked = s.builtInViewer, onCheckedChange = c.settings::setBuiltInViewer) },
            )
        },
        SettingEntry(
            section, "Open PDFs in Trydent Files",
            "pdf documents reader scroll zoom search pages another app", searchOnly,
        ) {
            GroupRow(
                "Open PDFs in Trydent Files", Icons.Rounded.PictureAsPdf, Accent.Red.tone(),
                subtitle = "Scroll, zoom and search pages. Off: another app",
                onClick = { c.settings.setPdfViewer(!s.pdfViewer) },
                trailing = { Switch(checked = s.pdfViewer, onCheckedChange = c.settings::setPdfViewer) },
            )
        },
        SettingEntry(
            section, "Open audio in Trydent Files",
            "music player songs plays background queue another app", searchOnly,
        ) {
            GroupRow(
                "Open audio in Trydent Files", Icons.Rounded.MusicNote, Accent.Orange.tone(),
                subtitle = "Plays in the background, with a queue. Off: another app",
                onClick = { c.settings.setAudioPlayer(!s.audioPlayer) },
                trailing = { Switch(checked = s.audioPlayer, onCheckedChange = c.settings::setAudioPlayer) },
            )
        },
        SettingEntry(
            section, "Open videos in Trydent Files",
            "video player movies subtitles pip picture in picture resumes another app", searchOnly,
        ) {
            GroupRow(
                "Open videos in Trydent Files", Icons.Rounded.Movie, Accent.Purple.tone(),
                subtitle = "Subtitles, picture-in-picture, resumes where you stopped. Off: another app",
                onClick = { c.settings.setVideoPlayer(!s.videoPlayer) },
                trailing = { Switch(checked = s.videoPlayer, onCheckedChange = c.settings::setVideoPlayer) },
            )
        },
        SettingEntry(
            section, "Swipe for brightness and volume",
            "gestures brightness volume video video player left side right side", searchOnly,
        ) {
            GroupRow(
                "Swipe for brightness and volume", Icons.Rounded.SwipeVertical, Accent.Purple.tone(),
                subtitle = "In the video player: left side brightness, right side volume",
                onClick = { c.settings.setVideoSwipeControls(!s.videoSwipeControls) },
                trailing = { Switch(checked = s.videoSwipeControls, onCheckedChange = c.settings::setVideoSwipeControls) },
            )
        },
        SettingEntry(
            section, "Open text files in Trydent Files",
            "text editor code markdown scripts notes settings files another app", searchOnly,
        ) {
            GroupRow(
                "Open text files in Trydent Files", Icons.Rounded.EditNote, Accent.Teal.tone(),
                subtitle = "Scripts, settings files, Markdown and code. Off: another app",
                onClick = { c.settings.setTextEditor(!s.textEditor) },
                trailing = { Switch(checked = s.textEditor, onCheckedChange = c.settings::setTextEditor) },
            )
        },
        SettingEntry(
            section, "Wrap long lines",
            "word wrap lines editor text scroll sideways", searchOnly,
        ) {
            GroupRow(
                "Wrap long lines", Icons.Rounded.WrapText, Accent.Slate.tone(),
                subtitle = "In the text editor. Off: long lines scroll sideways",
                onClick = { c.settings.setTextWrap(!s.textWrap) },
                trailing = { Switch(checked = s.textWrap, onCheckedChange = c.settings::setTextWrap) },
            )
        },
    )
}
