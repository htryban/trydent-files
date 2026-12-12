package com.trydent.files.ui.open

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.core.open.AppTarget
import com.trydent.files.core.open.DefaultApps
import com.trydent.files.core.open.OpenChoice
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.AppIcon
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AppLists(val apps: List<AppTarget>, val others: List<AppTarget>, val system: AppTarget?)

/**
 * Picks what always opens files ending in [ext]: one of the app's own viewers, an app that says
 * it opens them, any other app that opens files (a custom choice), or the system chooser.
 * [onPick] gets null for "back to the usual way".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefaultAppSheet(ext: String, current: OpenChoice?, onDismiss: () -> Unit, onPick: (OpenChoice?) -> Unit) {
    val context = LocalContext.current
    val lists by produceState<AppLists?>(null, ext) {
        value = withContext(Dispatchers.IO) {
            val apps = DefaultApps.appsFor(context, ext)
            val listed = apps.map { it.pkg to it.activity }.toSet()
            // One row per app in the custom list: its first file-opening activity.
            val others = DefaultApps.allFileApps(context).filter { (it.pkg to it.activity) !in listed && apps.none { a -> a.pkg == it.pkg } }
                .distinctBy { it.pkg }
            AppLists(apps, others, DefaultApps.systemDefault(context, ext))
        }
    }
    val builtIns = remember(ext) { DefaultApps.builtInsFor(ext) }
    // A custom pick from the long list stays visible when the sheet opens again.
    var showOthers by remember { mutableStateOf(false) }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp

    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.heightIn(max = maxHeight).navigationBarsPadding().padding(bottom = 12.dp)) {
            item {
                Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp)) {
                    Text("Always open .$ext files with", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Used every time you open one in Trydent Files. Change it any time in Settings › Opening files.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (builtIns.isNotEmpty()) {
                item { Label("Trydent Files") }
                items(builtIns) { b ->
                    ChoiceRow(
                        title = b.label, selected = current?.builtIn == b,
                        icon = { AppIcon(context.packageName, size = 40.dp) },
                        onClick = { onPick(OpenChoice.of(b)) },
                    )
                }
            }
            val l = lists
            if (l == null) {
                item {
                    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
                return@LazyColumn
            }
            item { Label(if (l.apps.isEmpty()) "No app says it opens .$ext files" else "Apps for .$ext files") }
            items(l.apps, key = { "a:${it.pkg}/${it.activity}" }) { app ->
                ChoiceRow(
                    title = app.label,
                    subtitle = if (l.apps.count { it.pkg == app.pkg } > 1) app.activity.substringAfterLast('.') else null,
                    selected = current?.pkg == app.pkg && current.activity == app.activity,
                    badge = if (l.system?.pkg == app.pkg && l.system.activity == app.activity) "System default" else null,
                    icon = { AppIcon(app.pkg, size = 40.dp) },
                    onClick = { onPick(OpenChoice.of(app)) },
                )
            }
            item {
                ChoiceRow(
                    title = "Ask every time", subtitle = "Android's app chooser", selected = current?.ask == true,
                    icon = { IconTile(Icons.Rounded.QuestionMark, primaryTone(), size = 40.dp) },
                    onClick = { onPick(OpenChoice.Ask) },
                )
            }
            val customPick = current?.pkg != null && l.apps.none { it.pkg == current.pkg && it.activity == current.activity }
            item {
                ActionRow(
                    if (showOthers || customPick) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    "Other app…",
                    "Apps that open files but don't list .$ext ones. They may not understand it.",
                ) { showOthers = !showOthers }
            }
            if (showOthers || customPick) {
                items(l.others, key = { "o:${it.pkg}/${it.activity}" }) { app ->
                    ChoiceRow(
                        title = app.label, selected = current?.pkg == app.pkg,
                        icon = { AppIcon(app.pkg, size = 40.dp) },
                        onClick = { onPick(OpenChoice.of(app)) },
                    )
                }
            }
            if (current != null) {
                item { HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
                item {
                    ActionRow(
                        Icons.Rounded.RestartAlt, "Use the usual way",
                        l.system?.let { "Trydent Files' own viewer when it has one, else ${it.label}" }
                            ?: "Trydent Files' own viewer when it has one, else ask",
                    ) { onPick(null) }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun ChoiceRow(
    title: String, selected: Boolean, icon: @Composable () -> Unit, onClick: () -> Unit,
    subtitle: String? = null, badge: String? = null,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 24.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        if (badge != null) {
            Pill(badge, Accent.Slate.tone())
            Spacer(Modifier.width(4.dp))
        }
        RadioButton(selected = selected, onClick = onClick)
    }
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(if (icon == Icons.Rounded.ExpandMore || icon == Icons.Rounded.ExpandLess) Icons.Rounded.Apps else icon, Accent.Slate.tone(), size = 40.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (icon == Icons.Rounded.ExpandMore || icon == Icons.Rounded.ExpandLess) Icon(icon, null)
    }
}
