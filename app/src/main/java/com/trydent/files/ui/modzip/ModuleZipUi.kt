package com.trydent.files.ui.modzip

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.modzip.ModuleZip
import com.trydent.files.core.open.AppTarget
import com.trydent.files.core.open.DefaultApps
import com.trydent.files.core.root.RootState
import com.trydent.files.core.util.FileOpener
import com.trydent.files.ui.cleanup.DeleteFilesDialog
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.root.moduleTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Starts the first module zip scan, scans again after files change, and reads the installed
 * modules when root is granted (to compare versions).
 */
@Composable
fun ModuleZipScanEffects() {
    val c = LocalAppContainer.current
    val root by c.root.state.collectAsStateWithLifecycle()
    val granted = root is RootState.Granted
    LaunchedEffect(Unit) { c.moduleZips.ensureScanned() }
    LaunchedEffect(Unit) { c.ops.changes.collect { c.moduleZips.refresh() } }
    LaunchedEffect(granted) { if (granted && !c.modules.state.value.loaded) c.modules.refresh() }
}

/**
 * Whether this device is rooted, so module zips matter: the app has root, or there's an su binary
 * or a root manager (KernelSU and APatch only show su to apps they've allowed).
 */
@Composable
fun rememberDeviceRooted(): Boolean {
    val c = LocalAppContainer.current
    val root by c.root.state.collectAsStateWithLifecycle()
    val manager by c.rootAccess.manager.collectAsStateWithLifecycle()
    return root is RootState.Granted || (root as? RootState.NotGranted)?.suPresent == true || manager != null
}

/** A module's tile: the puzzle piece the Modules screen uses, in the module's own colour. */
@Composable
fun ModuleZipIcon(id: String?, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    IconTile(Icons.Rounded.Extension, moduleTone(id ?: "", enabled = id != null), modifier, size = size)
}

/**
 * The root manager's activity that installs module zips, if the manager is known and has one
 * (KernelSU and its forks take a zip handed to them; Magisk may not).
 */
@Composable
fun rememberModuleInstaller(): AppTarget? {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val manager by c.rootAccess.manager.collectAsStateWithLifecycle()
    val installer by produceState<AppTarget?>(null, manager?.pkg) {
        val m = manager
        value = if (m == null) null else withContext(Dispatchers.IO) {
            DefaultApps.appsFor(context, "zip", "application/zip").firstOrNull { it.pkg == m.pkg }?.copy(label = m.label)
        }
    }
    return installer
}

/** Hands [zip] to the root manager, which installs it (the caller asks the user first). */
suspend fun installModuleZip(context: Context, c: AppContainer, zip: ModuleZip, installer: AppTarget) {
    try {
        val uri = FileOpener.uriFor(context, c.fileSystems[zip.location], zip.toItem())
        if (!FileOpener.open(context, uri, "application/zip", component = installer.component)) {
            c.ops.message("Couldn't open ${installer.label}")
        }
    } catch (e: Exception) {
        c.ops.message("Couldn't open “${zip.name}”: ${e.message}")
    }
}

@Composable
fun DeleteModuleZipsDialog(files: List<ModuleZip>, note: String?, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    DeleteFilesDialog(files.map { it.name }, files.sumOf { it.size }, "module zips", note, onDismiss, onConfirm, files.filter { it.location.fsId == "local" }.map { it.location.path })
