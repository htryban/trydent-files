package com.trydent.files.ui.viewer

import android.graphics.BitmapFactory
import com.trydent.files.ui.components.AppBottomSheet
import android.media.ExifInterface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** What a picture's own header says about it. Null fields: not recorded. */
class PhotoDetails(
    val width: Int,
    val height: Int,
    /** When it was taken (EXIF), in epoch millis. */
    val taken: Long?,
    val camera: String?,
    /** "f/1.8 · 1/120 s · ISO 100 · 5.6 mm" */
    val exposure: String?,
    val latitude: Double?,
    val longitude: Double?,
) {
    val resolution: String?
        get() = if (width <= 0 || height <= 0) null
        else "$width × $height · ${"%.1f".format(Locale.getDefault(), width * height / 1_000_000.0)} MP"

    companion object {
        private val exifDate = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)

        fun read(file: File): PhotoDetails {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val exif = runCatching { ExifInterface(file.path) }.getOrNull()
                ?: return PhotoDetails(bounds.outWidth, bounds.outHeight, null, null, null, null, null)
            // Turned sideways by its orientation tag: the picture shows the other way round.
            val sideways = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) in setOf(
                ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE,
            )
            val latLong = FloatArray(2)
            @Suppress("DEPRECATION")
            val located = exif.getLatLong(latLong)
            return PhotoDetails(
                width = if (sideways) bounds.outHeight else bounds.outWidth,
                height = if (sideways) bounds.outWidth else bounds.outHeight,
                taken = taken(exif),
                camera = camera(exif),
                exposure = exposure(exif),
                latitude = if (located) latLong[0].toDouble() else null,
                longitude = if (located) latLong[1].toDouble() else null,
            )
        }

        private fun taken(exif: ExifInterface): Long? {
            val raw = (exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME))
                ?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("0000") } ?: return null
            return runCatching {
                val local = LocalDateTime.parse(raw, exifDate)
                // Cameras that record their time zone say so; otherwise it's the phone's.
                val offset = exif.getAttribute("OffsetTimeOriginal")?.let { runCatching { ZoneOffset.of(it.trim()) }.getOrNull() }
                (offset?.let(local::atOffset)?.toInstant() ?: local.atZone(ZoneId.systemDefault()).toInstant()).toEpochMilli()
            }.getOrNull()
        }

        private fun camera(exif: ExifInterface): String? {
            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
            return when {
                model.isEmpty() -> make.ifEmpty { null }
                make.isEmpty() || model.startsWith(make, ignoreCase = true) -> model
                else -> "$make $model"
            }
        }

        private fun exposure(exif: ExifInterface): String? {
            fun num(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else "%.1f".format(Locale.getDefault(), d)
            val parts = buildList {
                exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { add("f/${num(it)}") }
                exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let {
                    add(if (it < 1.0) "1/${(1 / it).roundToInt()} s" else "${num(it)} s")
                }
                // The same tag under its old and new name; Android reads it as the old one.
                (exif.getAttributeInt("ISOSpeedRatings", 0).takeIf { it > 0 } ?: exif.getAttributeInt("PhotographicSensitivity", 0))
                    .takeIf { it > 0 }?.let { add("ISO $it") }
                exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { add("${num(it)} mm") }
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoInfoSheet(item: FileItem, onDismiss: () -> Unit, onShowInFolder: (() -> Unit)?) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val details by produceState<PhotoDetails?>(null, item.location) {
        value = try {
            val file = FileOpener.readableFile(context, c.fileSystems[item.location], item)
            withContext(Dispatchers.IO) { PhotoDetails.read(file) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 3,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(12.dp))
            val d = details
            if (d?.taken != null) {
                InfoRow(Icons.Rounded.CalendarMonth, "Taken", Format.dateTime(d.taken))
            } else {
                InfoRow(Icons.Rounded.CalendarMonth, "Modified", Format.dateTime(item.lastModified))
            }
            InfoRow(Icons.Rounded.Image, "Picture", listOfNotNull(d?.resolution, Format.size(item.size)).joinToString(" · "))
            if (d?.camera != null || d?.exposure != null) {
                InfoRow(Icons.Rounded.PhotoCamera, "Camera", d.camera ?: "Unknown camera", d.exposure)
            }
            if (d?.latitude != null && d.longitude != null) {
                val at = "%.5f, %.5f".format(Locale.US, d.latitude, d.longitude)
                InfoRow(Icons.Rounded.Place, "Location", at, "Open in maps") {
                    if (!FileOpener.openLink(context, "geo:$at?q=$at")) c.ops.message("No maps app installed")
                }
            }
            InfoRow(Icons.Rounded.Folder, "Folder", item.location.parent?.path ?: "/", onClick = onShowInFolder)
        }
    }
}

@Composable
private fun InfoRow(icon: ImageVector, label: String, value: String, detail: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp),
            )
        }
    }
}
