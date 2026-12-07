package com.trydent.files.ui.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.SwipeVertical
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.WrapText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.open.AppTarget
import com.trydent.files.core.open.BuiltIn
import com.trydent.files.core.open.DefaultApps
import com.trydent.files.core.open.OpenChoice
import com.trydent.files.core.settings.AppSettings
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.components.AppIcon
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.open.DefaultAppSheet
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What opens [ext] files when the user hasn't chosen: a built-in viewer that's on, or the system's default. */
fun usualHandler(context: Context, s: AppSettings, ext: String, systemLabel: String?): String {
    val builtIns = DefaultApps.builtInsFor(ext)
    val probe = FileItem(FsLocation("local", "/x.$ext"), isDirectory = false, size = 0, lastModified = 0)
    return when {
        s.builtInViewer && BuiltIn.Photos in builtIns -> BuiltIn.Photos.label
        s.pdfViewer && ext == "pdf" -> BuiltIn.Pdf.label
        s.audioPlayer && BuiltIn.Audio in builtIns -> BuiltIn.Audio.label
        s.videoPlayer && BuiltIn.Video in builtIns -> BuiltIn.Video.label
        s.textEditor && TextFiles.isText(probe) -> BuiltIn.Text.label
        systemLabel != null -> "$systemLabel (system default)"
        else -> "Ask every time (no system default)"
    }
}

/** Settings › Opening files: the built-in viewers, and which app opens each file type. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefaultAppsScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var editing by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var resetAll by remember { mutableStateOf(false) }
    val allExts = remember { DefaultApps.common.flatMap { it.second } }
    // Android's own default per type, looked up once (it's a package manager query per type).
    val system by produceState<Map<String, AppTarget?>>(emptyMap(), s.defaultApps.keys) {
        value = withContext(Dispatchers.IO) {
            (allExts + s.defaultApps.keys).distinct().associateWith { DefaultApps.systemDefault(context, it) }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Opening files") },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 96.dp),
        ) {
            item { SectionHeader("Built-in viewers") }
            item {
                GroupCard {
                    GroupRow(
                        "Open pictures in Trydent Files", Icons.Rounded.PhotoLibrary, Accent.Green.tone(),
                        subtitle = "Swipe through and zoom in. Off: another app",
                        onClick = { c.settings.setBuiltInViewer(!s.builtInViewer) },
                        trailing = { Switch(checked = s.builtInViewer, onCheckedChange = c.settings::setBuiltInViewer) },
                    )
                    GroupRow(
                        "Open PDFs in Trydent Files", Icons.Rounded.PictureAsPdf, Accent.Red.tone(),
                        subtitle = "Scroll, zoom and search pages. Off: another app",
                        onClick = { c.settings.setPdfViewer(!s.pdfViewer) },
                        trailing = { Switch(checked = s.pdfViewer, onCheckedChange = c.settings::setPdfViewer) },
                    )
                    GroupRow(
                        "Open audio in Trydent Files", Icons.Rounded.MusicNote, Accent.Orange.tone(),
                        subtitle = "Plays in the background, with a queue. Off: another app",
                        onClick = { c.settings.setAudioPlayer(!s.audioPlayer) },
                        trailing = { Switch(checked = s.audioPlayer, onCheckedChange = c.settings::setAudioPlayer) },
                    )
                    GroupRow(
                        "Open videos in Trydent Files", Icons.Rounded.Movie, Accent.Purple.tone(),
                        subtitle = "Subtitles, picture-in-picture, resumes where you stopped. Off: another app",
                        onClick = { c.settings.setVideoPlayer(!s.videoPlayer) },
                        trailing = { Switch(checked = s.videoPlayer, onCheckedChange = c.settings::setVideoPlayer) },
                    )
                    GroupRow(
                        "Swipe for brightness and volume", Icons.Rounded.SwipeVertical, Accent.Purple.tone(),
                        subtitle = "In the video player: left side brightness, right side volume",
                        onClick = { c.settings.setVideoSwipeControls(!s.videoSwipeControls) },
                        trailing = { Switch(checked = s.videoSwipeControls, onCheckedChange = c.settings::setVideoSwipeControls) },
                    )
                    GroupRow(
                        "Open text files in Trydent Files", Icons.Rounded.EditNote, Accent.Teal.tone(),
                        subtitle = "Scripts, settings files, Markdown and code. Off: another app",
                        onClick = { c.settings.setTextEditor(!s.textEditor) },
                        trailing = { Switch(checked = s.textEditor, onCheckedChange = c.settings::setTextEditor) },
                    )
                    GroupRow(
                        "Wrap long lines", Icons.Rounded.WrapText, Accent.Slate.tone(),
                        subtitle = "In the text editor. Off: long lines scroll sideways",
                        onClick = { c.settings.setTextWrap(!s.textWrap) },
                        trailing = { Switch(checked = s.textWrap, onCheckedChange = c.settings::setTextWrap) },
                    )
                }
            }

            item {
                SectionHeader("Your default apps") {
                    if (s.defaultApps.isNotEmpty()) TextButton(onClick = { resetAll = true }) { Text("Reset all") }
                }
            }
            item {
                Text(
                    "Like on a computer: pick the app that always opens a file type. It beats the built-in viewers above. " +
                        "You can also set one from a file's ⋮ menu › Always open with.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
                )
            }
            item {
                GroupCard {
                    s.defaultApps.entries.sortedBy { it.key }.forEach { (ext, choice) ->
                        TypeRow(
                            ext, choice.describe(context), choice,
                            onClick = { editing = ext },
                            trailing = {
                                IconButton(onClick = { c.settings.setDefaultApp(ext, null) }) { Icon(Icons.Rounded.Close, "Remove") }
                            },
                        )
                    }
                    GroupRow(
                        "Add a file type", Icons.Rounded.Add, primaryTone(),
                        subtitle = "Any extension, like .log or .cbz",
                        onClick = { adding = true },
                    )
                }
            }

            DefaultApps.common.forEach { (group, exts) ->
                item(key = "h:$group") { SectionHeader(group) }
                item(key = "g:$group") {
                    GroupCard {
                        exts.forEach { ext ->
                            val choice = s.defaultApps[ext]
                            val usual = usualHandler(context, s, ext, system[ext]?.label)
                            TypeRow(
                                ext,
                                choice?.describe(context) ?: usual,
                                choice,
                                onClick = { editing = ext },
                                systemPkg = system[ext]?.pkg?.takeIf { choice == null && !usual.startsWith("Trydent Files") },
                            )
                        }
                    }
                }
            }
        }
    }

    editing?.let { ext ->
        DefaultAppSheet(ext, s.defaultApps[ext], onDismiss = { editing = null }) { choice ->
            editing = null
            c.settings.setDefaultApp(ext, choice)
        }
    }
    if (adding) AddTypeDialog(onDismiss = { adding = false }) { ext -> adding = false; editing = ext }
    if (resetAll) AlertDialog(
        onDismissRequest = { resetAll = false },
        title = { Text("Reset all default apps?") },
        text = { Text("Files open the usual way again: in Trydent Files' own viewers when they're on, otherwise in the system's default app.") },
        confirmButton = { TextButton(onClick = { resetAll = false; c.settings.clearDefaultApps() }) { Text("Reset") } },
        dismissButton = { TextButton(onClick = { resetAll = false }) { Text("Cancel") } },
    )
}

/** One file type: ".pdf" and what opens it, with the app's icon. */
@Composable
private fun TypeRow(
    ext: String, handler: String, choice: OpenChoice?, onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null, systemPkg: String? = null,
) {
    val context = LocalContext.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                choice?.pkg != null -> AppIcon(choice.pkg, size = 40.dp)
                systemPkg != null -> AppIcon(systemPkg, size = 40.dp)
                choice?.builtIn != null || handler.startsWith("Trydent Files") -> AppIcon(context.packageName, size = 40.dp)
                choice?.ask == true -> IconTile(Icons.Rounded.QuestionMark, primaryTone(), size = 40.dp)
                else -> IconTile(Icons.Rounded.QuestionMark, Accent.Slate.tone(), size = 40.dp)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(".$ext", style = MaterialTheme.typography.titleMedium)
                Text(
                    handler, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun AddTypeDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val ext = DefaultApps.cleanExtension(text)
    val valid = DefaultApps.validExtension(ext)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a file type") },
        text = {
            Column {
                Text("Type the file name ending, then pick the app that opens it.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(1.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    label = { Text("Extension") }, prefix = { Text(".") },
                    isError = text.isNotBlank() && !valid,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onAdd(ext) }) { Text("Next") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
