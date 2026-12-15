package com.trydent.files.ui.apk

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.apk.ApkInfo
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.ui.cleanup.DeleteFilesDialog
import com.trydent.files.ui.cleanup.folderLabel
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.tone

/** Starts the first APK scan, and scans again after files change (a delete, a download). */
@Composable
fun ApkScanEffects() {
    val c = LocalAppContainer.current
    LaunchedEffect(Unit) { c.apks.ensureScanned() }
    LaunchedEffect(Unit) { c.ops.changes.collect { c.apks.refresh() } }
}

/** The icon inside an APK file; a teal Android tile while it loads or if there is none. */
@Composable
fun ApkIcon(info: ApkInfo, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val c = LocalAppContainer.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(c.apks.cachedIcon(info, px)?.asImageBitmap(), info.path, info.lastModified, px) {
        if (value == null) value = c.apks.icon(info, px)?.asImageBitmap()
    }
    val b = bitmap
    if (b != null) Image(b, contentDescription = null, modifier = modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(size * 0.22f)))
    else IconTile(Icons.Rounded.Android, FileKind.Apk.tone(), modifier, size = size)
}

/** "Delete 3 APK files?" with what it frees; [note] says what stays. */
@Composable
fun DeleteApksDialog(files: List<ApkInfo>, note: String?, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    DeleteFilesDialog(files.map { it.name }, files.sumOf { it.size }, "APK files", note, onDismiss, onConfirm, files.filter { it.location.fsId == "local" }.map { it.location.path })

/** Short folder name for lists: "Download" or "Download/Old" relative to the storage root. */
fun ApkInfo.folderLabel(primary: String): String = location.folderLabel(primary)
