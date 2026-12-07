package com.trydent.files.ui.root

import androidx.compose.foundation.clickable
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.InstalledApp
import com.trydent.files.core.root.ManagerApp
import com.trydent.files.core.root.ManagerSource
import com.trydent.files.core.root.RootDialog
import com.trydent.files.ui.components.AppIcon
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One host for the root flow's dialogs, whichever screen started it. Lives in AppRoot. */
@Composable
fun RootDialogsHost() {
    val access = LocalAppContainer.current.rootAccess
    val dialog by access.dialog.collectAsStateWithLifecycle()
    when (val d = dialog) {
        RootDialog.ManagerNotFound -> ManagerNotFoundDialog(
            onLink = { access.showDialog(RootDialog.Link(openAfter = true)) },
            onDismiss = { access.showDialog(null) },
        )
        is RootDialog.Link -> LinkManagerSheet(openAfter = d.openAfter, onDismiss = { access.showDialog(null) })
        null -> Unit
    }
}

fun ManagerApp.sourceText(): String = when (source) {
    ManagerSource.Linked -> "Linked by you"
    ManagerSource.KnownPackage -> "Detected"
    ManagerSource.Detected -> "Detected under a renamed package"
}

@Composable
private fun ManagerNotFoundDialog(onLink: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.SearchOff, contentDescription = null) },
        title = { Text("Root manager not found") },
        text = {
            Text(
                "Root access wasn't granted, and Trydent Files couldn't find your root manager app. " +
                    "It may be hidden, or installed under an obfuscated or spoofed package name.\n\n" +
                    "Link it by package name and Trydent Files can open it for you. Or skip that: allow " +
                    "Trydent Files in your root manager yourself, and come back. It checks again automatically.",
            )
        },
        confirmButton = { TextButton(onClick = onLink) { Text("Link manager") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

private val PACKAGE_NAME = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LinkManagerSheet(openAfter: Boolean, onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val access = c.rootAccess
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val linked = settings.linkedManager
    var query by rememberSaveable { mutableStateOf("") }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) { access.finder.launchableApps() }
    }
    val found by access.manager.collectAsStateWithLifecycle()
    val scanned by produceState(emptyList<ManagerApp>()) {
        value = withContext(Dispatchers.IO) { access.finder.candidates() }
    }
    // The manager found earlier shows straight away; the scan fills in the rest.
    val suggested = (listOfNotNull(found?.takeIf { it.source != ManagerSource.Linked }) + scanned).distinctBy { it.pkg }

    val q = query.trim()
    // Package names never contain spaces; keyboards like to add one after each period.
    val pkgQuery = q.replace(Regex("""\s+"""), "")
    val exactInstalled by produceState(false, pkgQuery) {
        value = PACKAGE_NAME.matches(pkgQuery) && withContext(Dispatchers.IO) { access.finder.isInstalled(pkgQuery) }
    }
    fun matches(label: String, pkg: String) =
        q.isEmpty() || label.contains(q, true) || pkg.contains(pkgQuery, true)
    val shownSuggested = suggested.filter { matches(it.label, it.pkg) }
    val suggestedPkgs = shownSuggested.map { it.pkg }.toSet()
    val shownApps = apps?.filter { it.pkg !in suggestedPkgs && matches(it.label, it.pkg) }
    val link = { pkg: String -> access.link(pkg, openAfter); Unit }

    AppBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding()) {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("Link root manager", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Pick your root manager, or type its package name. For managers that are hidden or " +
                        "installed under a renamed package.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (linked != null) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Linked: $linked",
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { access.unlink() }) { Text("Remove link") }
                    }
                }
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Package name or app name") },
                    placeholder = { Text("e.g. com.example.manager") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) TipIconButton(Icons.Rounded.Close, "Clear", onClick = { query = "" })
                    },
                    supportingText = when {
                        q.isEmpty() -> null
                        exactInstalled -> { { Text("Installed: tap Link to use it") } }
                        PACKAGE_NAME.matches(pkgQuery) -> { { Text("No installed app has this package name") } }
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (exactInstalled) link(pkgQuery) }),
                )
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                // One always-present item: LazyColumn anchors to its first item, so suggestions that
                // arrive later must not be inserted above it (they'd land off-screen).
                item(key = "suggested") {
                    Column {
                        if (exactInstalled) PickRow(
                            pkg = pkgQuery, label = "Link $pkgQuery", subtitle = "Use the package name as typed",
                            leading = { IconTile(Icons.Rounded.Link, Accent.Blue.tone(), size = 40.dp) },
                            onClick = { link(pkgQuery) },
                        )
                        if (shownSuggested.isNotEmpty()) ListHeader("Looks like a root manager")
                        shownSuggested.forEach { m ->
                            PickRow(
                                pkg = m.pkg, label = m.label, subtitle = m.pkg, current = m.pkg == linked,
                                badge = m.kind.label, onClick = { link(m.pkg) },
                            )
                        }
                    }
                }
                item(key = "all-h") { ListHeader("All apps") }
                when {
                    shownApps == null -> item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    }
                    shownApps.isEmpty() -> item(key = "none") {
                        Text(
                            "No apps match “$q”",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        )
                    }
                    else -> items(shownApps, key = { "a:" + it.pkg }) { app ->
                        PickRow(
                            pkg = app.pkg, label = app.label, subtitle = app.pkg, current = app.pkg == linked,
                            badge = if (app.system) "System" else null, onClick = { link(app.pkg) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun PickRow(
    pkg: String,
    label: String,
    subtitle: String,
    onClick: () -> Unit,
    current: Boolean = false,
    badge: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) leading() else AppIcon(pkg, size = 40.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            current -> Pill("Linked", Accent.Green.tone(), Modifier.padding(start = 8.dp))
            badge != null -> Pill(badge, Accent.Slate.tone(), Modifier.padding(start = 8.dp))
        }
    }
}
