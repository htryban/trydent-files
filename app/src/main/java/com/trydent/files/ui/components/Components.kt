package com.trydent.files.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.theme.LocalDarkTheme
import com.trydent.files.ui.theme.Tone

@Composable
@ReadOnlyComposable
fun Accent.tone(): Tone = tone(LocalDarkTheme.current)

@Composable
@ReadOnlyComposable
fun primaryTone() = Tone(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)

/** Icon on a colored rounded square: the app's signature visual for types, categories and places. */
@Composable
fun IconTile(
    icon: ImageVector,
    tone: Tone,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = size * 0.52f,
    shape: Shape = RoundedCornerShape(size * 0.34f),
) {
    Box(
        modifier.size(size).clip(shape).background(tone.container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tone.content, modifier = Modifier.size(iconSize))
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 24.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        action?.invoke()
    }
}

/** Rows in one rounded group with hairline gaps (the "segmented list" look). */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

/** Normalised query words to draw in the primary colour in [GroupRow] text (Settings search); empty elsewhere. */
val LocalSearchHighlight = compositionLocalOf<List<String>> { emptyList() }

/** Lowercase, accents stripped, anything but letters and digits turned into a space: what search matches on. */
fun normalizeSearchText(s: String): String =
    java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
        .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        .lowercase()
        .map { if (it.isLetterOrDigit()) it else ' ' }
        .joinToString("")

/**
 * [text] with the start of every word that begins with one of [words] drawn bold in the primary colour.
 * Accent stripping keeps the length of each character, so positions in the normalised text map straight back.
 */
@Composable
fun highlighted(text: String, words: List<String>): AnnotatedString {
    if (words.isEmpty()) return AnnotatedString(text)
    val color = MaterialTheme.colorScheme.primary
    return remember(text, words, color) {
        // Per-char normalising (not whole-string NFD) so indexes stay aligned with [text].
        val norm = buildString {
            for (ch in text) {
                val d = java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD)
                    .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
                    .lowercase()
                append(if (d.length == 1 && d[0].isLetterOrDigit()) d[0] else ' ')
            }
        }
        buildAnnotatedString {
            append(text)
            var i = 0
            while (i < norm.length) {
                if (norm[i] == ' ' || (i > 0 && norm[i - 1] != ' ')) { i++; continue }
                val hit = words.filter { norm.startsWith(it, i) }.maxOfOrNull { it.length }
                if (hit != null) addStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold), i, i + hit)
                i++
            }
        }
    }
}

/** False while Home is being rearranged: rows don't open anything then (holding and dragging moves them). */
val LocalRowClicksEnabled = compositionLocalOf { true }

@Composable
fun GroupRow(
    title: String,
    icon: ImageVector,
    tone: Tone,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .then(if (onClick != null) Modifier.clickable(enabled = enabled && LocalRowClicksEnabled.current, onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(icon, tone, size = 40.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                val hl = LocalSearchHighlight.current
                Text(highlighted(title, hl), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(
                        highlighted(subtitle, hl),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(12.dp))
                trailing()
            }
        }
    }
}

/**
 * Corner shape for row [index] of [count] in a segmented list built from separate lazy items:
 * the same look as [GroupCard] (large outer corners, small inner ones).
 */
fun segmentShape(index: Int, count: Int, outer: Dp = 24.dp, inner: Dp = 6.dp): Shape {
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** Label over value, as in the Properties sheet. */
@Composable
fun PropRow(label: String, value: String, modifier: Modifier = Modifier, mono: Boolean = false) {
    Column(modifier.padding(vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else null,
        )
    }
}

/** Small rounded label, e.g. "ROOT", "Soon". */
@Composable
fun Pill(text: String, tone: Tone, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = tone.content,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(tone.container)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String? = null,
    modifier: Modifier = Modifier,
    tone: Tone = primaryTone(),
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IconTile(icon, tone, size = 88.dp, shape = RoundedCornerShape(30.dp))
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (message != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            action()
        }
    }
}

fun FileKind.icon(): ImageVector = when (this) {
    FileKind.Folder -> Icons.Rounded.Folder
    FileKind.Image -> Icons.Rounded.Image
    FileKind.Video -> Icons.Rounded.Movie
    FileKind.Audio -> Icons.Rounded.MusicNote
    FileKind.Pdf -> Icons.Rounded.PictureAsPdf
    FileKind.Document -> Icons.AutoMirrored.Rounded.Article
    FileKind.Spreadsheet -> Icons.Rounded.TableChart
    FileKind.Presentation -> Icons.Rounded.Slideshow
    FileKind.Text -> Icons.AutoMirrored.Rounded.TextSnippet
    FileKind.Code -> Icons.Rounded.Code
    FileKind.Archive -> Icons.Rounded.FolderZip
    FileKind.Apk -> Icons.Rounded.Android
    FileKind.Font -> Icons.Rounded.FontDownload
    FileKind.Ebook -> Icons.AutoMirrored.Rounded.MenuBook
    FileKind.Other -> Icons.AutoMirrored.Rounded.InsertDriveFile
}

@Composable
@ReadOnlyComposable
fun FileKind.tone(): Tone = when (this) {
    FileKind.Folder -> primaryTone()
    FileKind.Image -> Accent.Green.tone()
    FileKind.Video -> Accent.Red.tone()
    FileKind.Audio -> Accent.Orange.tone()
    FileKind.Pdf -> Accent.Red.tone()
    FileKind.Document -> Accent.Blue.tone()
    FileKind.Spreadsheet -> Accent.Green.tone()
    FileKind.Presentation -> Accent.Amber.tone()
    FileKind.Text -> Accent.Slate.tone()
    FileKind.Code -> Accent.Purple.tone()
    FileKind.Archive -> Accent.Amber.tone()
    FileKind.Apk -> Accent.Teal.tone()
    FileKind.Font -> Accent.Purple.tone()
    FileKind.Ebook -> Accent.Orange.tone()
    FileKind.Other -> Accent.Slate.tone()
}
