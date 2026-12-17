package com.trydent.files.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.crumbs
import com.trydent.files.ui.browser.displayName

/**
 * A piece of a route line. With [open] it is a link: tapping it opens that folder, or with [reveal]
 * its parent folder with these items highlighted.
 */
data class RoutePart(val text: String, val open: FsLocation? = null, val reveal: List<FsLocation> = emptyList())

/** "DCIM, Pictures → RAFT › Backups › razr" with every folder a link. */
@Composable
fun RouteLinks(parts: List<RoutePart>, style: TextStyle = MaterialTheme.typography.bodyMedium, maxLines: Int = 3) {
    val nav = LocalNavigator.current
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val links = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium))
    val text = buildAnnotatedString {
        for (p in parts) {
            val loc = p.open
            if (loc == null) { append(p.text); continue }
            withLink(LinkAnnotation.Clickable("open", links) {
                if (p.reveal.isNotEmpty()) nav.browseFrom(loc, p.reveal)
                // A backup can name a single file: that opens its folder with it highlighted.
                else scope.launch {
                    val file = runCatching {
                        withContext(Dispatchers.IO) { c.fileSystems.find(loc.fsId)?.stat(loc.path)?.isDirectory == false }
                    }.getOrDefault(false)
                    if (file) nav.browseFrom(loc, listOf(loc)) else nav.browseFrom(loc)
                }
            }) { append(p.text) }
        }
    }
    Text(text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** A connection's label, or null when it isn't connected (nothing to open then). */
private fun AppContainer.labelOf(loc: FsLocation): String? = fileSystems.find(loc.fsId)?.label

/**
 * "RAFT › Backups › razr": the place's own name first (the connection, or Internal storage), then
 * its last [tail] folders, each a link. Not connected: plain text.
 */
fun AppContainer.placeParts(loc: FsLocation, tail: Int = 2): List<RoutePart> {
    val label = labelOf(loc) ?: return listOf(RoutePart("Not connected"))
    val all = crumbs(loc, storage.primaryPath)
    if (all.isEmpty()) return listOf(RoutePart(label, loc))
    val first = all.first()
    val firstText = first.displayName(storage.primaryPath).takeIf { it != "/" } ?: label
    val rest = all.drop(1)
    val shown = rest.takeLast(tail)
    return buildList {
        add(RoutePart(firstText, first))
        if (rest.size > shown.size) add(RoutePart(" › …"))
        for (l in shown) { add(RoutePart(" › ")); add(RoutePart(l.name, l)) }
    }
}

/** A folder by its name, as a link (its connection's name for the top of one). */
fun AppContainer.folderPart(loc: FsLocation): RoutePart {
    val label = labelOf(loc) ?: return RoutePart(loc.name)
    val text = if (loc.path.trim('/').isEmpty() || loc.path == storage.primaryPath) loc.displayName(storage.primaryPath).takeIf { it != "/" } ?: label else loc.name
    return RoutePart(text, loc)
}

/** "a, b" / "a and 3 more": up to two links, joined. */
fun joinParts(parts: List<RoutePart>, empty: String = "Nothing chosen"): List<RoutePart> = when {
    parts.isEmpty() -> listOf(RoutePart(empty))
    parts.size <= 2 -> parts.flatMapIndexed { i, p -> if (i == 0) listOf(p) else listOf(RoutePart(", "), p) }
    else -> listOf(parts[0], RoutePart(" and ${parts.size - 1} more"))
}
