package com.trydent.files.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the picture file really is, from its first bytes (names lie more often than headers). */
enum class PictureFormat { Jpeg, Png, Gif, Webp, Bmp, Heif, Avif, Unknown }

/** A fault with a message that can be shown to the user as it is. */
class EditException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * What a save does with the pixels: [turns] quarter turns clockwise, then the crop frame
 * [crop], in fractions of the turned picture (0..1), or null for the whole picture.
 */
class EditSpec(val turns: Int, val crop: RectF?) {
    val quarterTurns = ((turns % 4) + 4) % 4
    val cropsPicture: Boolean
        get() = crop != null && (crop.left > 0.0005f || crop.top > 0.0005f || crop.right < 0.9995f || crop.bottom < 0.9995f)
}

/** How a picture is written back: [format] for the bytes and [extension] for the name of a copy. */
class SavePlan(val format: PictureFormat, val webpLossless: Boolean, val extension: String, val canReplace: Boolean, val note: String?)

/**
 * Rotating and cropping pictures. Coordinates are kept as 2x2 integer matrices on centered
 * pixel positions (x right, y down), the same way EXIF names its eight orientations, so an
 * orientation and a rotation can simply be multiplied.
 */
object ImageEditor {
    fun sniff(file: File): PictureFormat {
        val h = ByteArray(32)
        val n = try { file.inputStream().use { it.read(h) } } catch (_: IOException) { return PictureFormat.Unknown }
        fun at(i: Int, s: String) = n >= i + s.length && s.indices.all { h[i + it] == s[it].code.toByte() }
        return when {
            n >= 3 && h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() -> PictureFormat.Jpeg
            n >= 4 && h[0] == 0x89.toByte() && at(1, "PNG") -> PictureFormat.Png
            at(0, "GIF8") -> PictureFormat.Gif
            at(0, "RIFF") && at(8, "WEBP") -> PictureFormat.Webp
            at(0, "BM") -> PictureFormat.Bmp
            at(4, "ftyp") -> if (at(8, "avif") || at(8, "avis")) PictureFormat.Avif else PictureFormat.Heif
            else -> PictureFormat.Unknown
        }
    }

    /** Animated GIF, WebP and PNG: the editor only handles stills. */
    fun isAnimated(file: File): Boolean = try {
        when (sniff(file)) {
            PictureFormat.Gif -> gifFrames(file) > 1
            PictureFormat.Webp -> file.inputStream().use { s ->
                val h = ByteArray(32)
                val n = s.read(h)
                n >= 21 && String(h, 12, 4, Charsets.ISO_8859_1) == "VP8X" && (h[20].toInt() and 0x02) != 0
            }
            PictureFormat.Png -> pngAnimated(file)
            else -> false
        }
    } catch (_: IOException) {
        false
    }

    private fun gifFrames(file: File): Int = file.inputStream().buffered().use { s ->
        val head = ByteArray(13)
        if (s.read(head) < 13) return 0
        val packed = head[10].toInt() and 0xFF
        if (packed and 0x80 != 0) s.skip(3L * (1 shl ((packed and 7) + 1)))
        var frames = 0
        fun skipBlocks() { while (true) { val len = s.read(); if (len <= 0) return; s.skip(len.toLong()) } }
        while (frames < 2) {
            when (s.read()) {
                0x2C -> {
                    frames++
                    val d = ByteArray(9)
                    if (s.read(d) < 9) return frames
                    val p = d[8].toInt() and 0xFF
                    if (p and 0x80 != 0) s.skip(3L * (1 shl ((p and 7) + 1)))
                    s.read()
                    skipBlocks()
                }
                0x21 -> { s.read(); skipBlocks() }
                else -> return frames
            }
        }
        frames
    }

    private fun pngAnimated(file: File): Boolean = file.inputStream().buffered().use { s ->
        if (s.skip(8) < 8) return false
        val head = ByteArray(8)
        while (s.read(head) == 8) {
            val len = ((head[0].toLong() and 0xFF) shl 24) or ((head[1].toLong() and 0xFF) shl 16) or
                ((head[2].toLong() and 0xFF) shl 8) or (head[3].toLong() and 0xFF)
            val type = String(head, 4, 4, Charsets.ISO_8859_1)
            if (type == "acTL") return true
            if (type == "IDAT") return false
            var left = len + 4
            while (left > 0) { val k = s.skip(left); if (k <= 0) return false; left -= k }
        }
        false
    }

    /** How [file] can be saved after an edit, and what its copy is called ([name] gives the extension). */
    fun plan(file: File, name: String): SavePlan {
        val format = sniff(file)
        val ext = name.substringAfterLast('.', "").lowercase()
        fun keep(vararg ok: String, fallback: String) = if (ext in ok) ext else fallback
        return when (format) {
            PictureFormat.Jpeg -> SavePlan(format, false, keep("jpg", "jpeg", "jpe", "jfif", fallback = "jpg"), true, null)
            PictureFormat.Png -> SavePlan(format, false, "png", true, null)
            PictureFormat.Webp -> SavePlan(format, isLosslessWebp(file), "webp", true, null)
            PictureFormat.Gif -> SavePlan(PictureFormat.Png, false, "png", false, "GIF pictures are saved as a PNG copy")
            PictureFormat.Heif -> SavePlan(PictureFormat.Jpeg, false, "jpg", false, "HEIC pictures are saved as a JPEG copy")
            PictureFormat.Avif -> SavePlan(PictureFormat.Jpeg, false, "jpg", false, "AVIF pictures are saved as a JPEG copy")
            PictureFormat.Bmp -> SavePlan(PictureFormat.Jpeg, false, "jpg", false, "BMP pictures are saved as a JPEG copy")
            PictureFormat.Unknown -> SavePlan(PictureFormat.Jpeg, false, "jpg", false, "This picture is saved as a JPEG copy")
        }
    }

    /** WebP: a VP8L image chunk (straight after the header, or after the VP8X chunk) is lossless. */
    private fun isLosslessWebp(file: File): Boolean = try {
        file.inputStream().buffered().use { s ->
            if (s.skip(12) < 12) return@use false
            val head = ByteArray(8)
            while (s.read(head) == 8) {
                val type = String(head, 0, 4, Charsets.ISO_8859_1)
                if (type == "VP8L") return@use true
                if (type == "VP8 ") return@use false
                val len = (head[4].toLong() and 0xFF) or ((head[5].toLong() and 0xFF) shl 8) or
                    ((head[6].toLong() and 0xFF) shl 16) or ((head[7].toLong() and 0xFF) shl 24)
                var left = len + (len and 1)
                while (left > 0) { val k = s.skip(left); if (k <= 0) return@use false; left -= k }
            }
            false
        }
    } catch (_: IOException) {
        false
    }

    // The orientation as a 2x2 matrix [a b; c d] on centered coordinates, by EXIF value 1..8.
    private val orientations = arrayOf(
        intArrayOf(1, 0, 0, 1), intArrayOf(-1, 0, 0, 1), intArrayOf(-1, 0, 0, -1), intArrayOf(1, 0, 0, -1),
        intArrayOf(0, 1, 1, 0), intArrayOf(0, -1, 1, 0), intArrayOf(0, -1, -1, 0), intArrayOf(0, 1, -1, 0),
    )

    private fun mul(p: IntArray, q: IntArray) = intArrayOf(
        p[0] * q[0] + p[1] * q[2], p[0] * q[1] + p[1] * q[3],
        p[2] * q[0] + p[3] * q[2], p[2] * q[1] + p[3] * q[3],
    )

    /** [quarterTurns] clockwise as a matrix. */
    private fun turned(quarterTurns: Int): IntArray = when (((quarterTurns % 4) + 4) % 4) {
        1 -> intArrayOf(0, -1, 1, 0)
        2 -> intArrayOf(-1, 0, 0, -1)
        3 -> intArrayOf(0, 1, -1, 0)
        else -> intArrayOf(1, 0, 0, 1)
    }

    private fun matrixOf(orientation: Int) = orientations[(orientation - 1).coerceIn(0, 7)]

    /** The EXIF orientation of a picture stored with [orientation] after turning it [quarterTurns] clockwise. */
    fun combinedOrientation(orientation: Int, quarterTurns: Int): Int {
        val m = mul(turned(quarterTurns), matrixOf(orientation))
        return orientations.indexOfFirst { it.contentEquals(m) } + 1
    }

    /** The pixel transform for a [w] x [h] bitmap under linear map [m]: the new bitmap's size, too. */
    private fun pixelMatrix(m: IntArray, w: Int, h: Int): Pair<Matrix, Pair<Int, Int>> {
        val swaps = m[1] != 0
        val ow = if (swaps) h else w
        val oh = if (swaps) w else h
        val matrix = Matrix()
        matrix.postTranslate(-w / 2f, -h / 2f)
        val lin = Matrix()
        lin.setValues(floatArrayOf(m[0].toFloat(), m[1].toFloat(), 0f, m[2].toFloat(), m[3].toFloat(), 0f, 0f, 0f, 1f))
        matrix.postConcat(lin)
        matrix.postTranslate(ow / 2f, oh / 2f)
        return matrix to (ow to oh)
    }

    fun exifOrientation(file: File): Int = try {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            .takeIf { it in 1..8 } ?: 1
    } catch (_: Exception) {
        1
    }

    /** A picture's stored size, ignoring orientation; null if it can't be decoded. */
    fun storedSize(file: File): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }

    /** What the editor shows: the picture upright (EXIF applied) at about [longest] px, and its real upright size. */
    class Preview(val bitmap: Bitmap, val realWidth: Int, val realHeight: Int)

    suspend fun preview(file: File, longest: Int = 2048): Preview = withContext(Dispatchers.IO) {
        val (sw, sh) = storedSize(file) ?: throw EditException("This picture can't be edited here")
        var sample = 1
        while (max(sw, sh) / (sample * 2) >= longest) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = try {
            BitmapFactory.decodeFile(file.path, opts)
        } catch (_: OutOfMemoryError) {
            throw EditException("This picture is too large to edit here")
        } ?: throw EditException("This picture can't be edited here")
        currentCoroutineContext().ensureActive()
        val m = matrixOf(exifOrientation(file))
        var bmp = decoded
        val scale = min(1f, longest.toFloat() / max(decoded.width, decoded.height))
        val (matrix, _) = pixelMatrix(m, decoded.width, decoded.height)
        matrix.postScale(scale, scale)
        // One pass for orientation and the last bit of downscaling.
        if (!matrix.isIdentity) {
            val ow = if (m[1] != 0) decoded.height else decoded.width
            val oh = if (m[1] != 0) decoded.width else decoded.height
            val target = Bitmap.createBitmap(
                max(1, (ow * scale).roundToInt()), max(1, (oh * scale).roundToInt()),
                decoded.config ?: Bitmap.Config.ARGB_8888,
            )
            val canvas = android.graphics.Canvas(target)
            canvas.drawBitmap(decoded, matrix, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            decoded.recycle()
            bmp = target
        }
        val swaps = m[1] != 0
        Preview(bmp, if (swaps) sh else sw, if (swaps) sw else sh)
    }

    /**
     * Makes the edited picture in a new file in [dir] and returns it. JPEG with only a rotation
     * is lossless (the bytes are copied, only the orientation tag changes); everything else
     * is decoded at full size (just the cropped part), turned and encoded again.
     */
    suspend fun render(source: File, spec: EditSpec, plan: SavePlan, dir: File): File = withContext(Dispatchers.IO) {
        val out = File.createTempFile("edit", ".tmp", dir)
        var done = false
        try {
            try {
                if (plan.format == PictureFormat.Jpeg && sniff(source) == PictureFormat.Jpeg && !spec.cropsPicture) {
                    losslessTurn(source, spec, out)
                } else {
                    reencode(source, spec, plan, out)
                }
            } catch (_: OutOfMemoryError) {
                throw EditException("This picture is too large to edit here")
            }
            done = true
            out
        } finally {
            if (!done) out.delete()
        }
    }

    private fun losslessTurn(source: File, spec: EditSpec, out: File) {
        source.copyTo(out, overwrite = true)
        val exif = ExifInterface(out.path)
        val old = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL).takeIf { it in 1..8 } ?: 1
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, combinedOrientation(old, spec.quarterTurns).toString())
        exif.saveAttributes()
    }

    @Suppress("DEPRECATION")
    private suspend fun reencode(source: File, spec: EditSpec, plan: SavePlan, out: File) {
        val (sw, sh) = storedSize(source) ?: throw EditException("This picture can't be edited here")
        val exifValue = exifOrientation(source)
        val total = mul(turned(spec.quarterTurns), matrixOf(exifValue))
        // The whole picture as displayed: its size, and the matrix from stored to displayed pixels.
        val (full, dims) = pixelMatrix(total, sw, sh)
        val (dw, dh) = dims
        val crop = spec.crop?.takeIf { spec.cropsPicture }
        val shown = if (crop == null) RectF(0f, 0f, dw.toFloat(), dh.toFloat()) else RectF(
            (crop.left * dw).roundToInt().coerceIn(0, dw - 1).toFloat(),
            (crop.top * dh).roundToInt().coerceIn(0, dh - 1).toFloat(),
            (crop.right * dw).roundToInt().coerceIn(1, dw).toFloat(),
            (crop.bottom * dh).roundToInt().coerceIn(1, dh).toFloat(),
        )
        if (shown.width() < 1f || shown.height() < 1f) throw EditException("The crop is too small")
        // Back to the stored grid; with only quarter turns and flips this stays an exact box.
        val back = Matrix()
        full.invert(back)
        val box = RectF(shown)
        back.mapRect(box)
        val region = Rect(
            box.left.roundToInt().coerceIn(0, sw - 1), box.top.roundToInt().coerceIn(0, sh - 1),
            box.right.roundToInt().coerceIn(1, sw), box.bottom.roundToInt().coerceIn(1, sh),
        )
        currentCoroutineContext().ensureActive()
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var piece: Bitmap? = null
        if (region.width() < sw || region.height() < sh) {
            piece = try {
                val decoder = BitmapRegionDecoder.newInstance(source.path, false)
                try { decoder?.decodeRegion(region, opts) } finally { decoder?.recycle() }
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (piece == null) {
            val all = BitmapFactory.decodeFile(source.path, opts) ?: throw EditException("This picture can't be edited here")
            piece = if (region.width() < all.width || region.height() < all.height) {
                Bitmap.createBitmap(all, region.left, region.top, region.width(), region.height()).also { if (it !== all) all.recycle() }
            } else all
        }
        currentCoroutineContext().ensureActive()
        // Only the turn and flip are left to do on the piece (its own matrix, not the whole picture's).
        val (pm, _) = pixelMatrix(total, piece.width, piece.height)
        val result = if (pm.isIdentity) piece else Bitmap.createBitmap(piece, 0, 0, piece.width, piece.height, pm, true).also { piece.recycle() }
        try {
            currentCoroutineContext().ensureActive()
            val format = when (plan.format) {
                PictureFormat.Png -> Bitmap.CompressFormat.PNG
                PictureFormat.Webp -> when {
                    plan.webpLossless -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP
                    else -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                }
                else -> Bitmap.CompressFormat.JPEG
            }
            val quality = if (format == Bitmap.CompressFormat.PNG || (plan.format == PictureFormat.Webp && plan.webpLossless)) 100 else 95
            out.outputStream().buffered().use { if (!result.compress(format, quality, it)) throw EditException("Couldn't encode the picture") }
            if (plan.format == PictureFormat.Jpeg) copyExif(source, out, result.width, result.height)
        } finally {
            result.recycle()
        }
    }

    // The tags worth keeping: camera, exposure, dates, place. Structure tags (strips, thumbnail,
    // sizes, orientation) belong to the old file and are written fresh.
    private val keptTags = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE, ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_X_RESOLUTION, ExifInterface.TAG_Y_RESOLUTION, ExifInterface.TAG_RESOLUTION_UNIT,
        ExifInterface.TAG_Y_CB_CR_POSITIONING, ExifInterface.TAG_COLOR_SPACE, ExifInterface.TAG_EXIF_VERSION,
        ExifInterface.TAG_FLASHPIX_VERSION, ExifInterface.TAG_COMPONENTS_CONFIGURATION,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_SENSITIVITY_TYPE,
        ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_BRIGHTNESS_VALUE,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_MAX_APERTURE_VALUE, ExifInterface.TAG_SUBJECT_DISTANCE,
        ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_LIGHT_SOURCE, ExifInterface.TAG_FLASH,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_SUBJECT_AREA, ExifInterface.TAG_FLASH_ENERGY,
        ExifInterface.TAG_SENSING_METHOD, ExifInterface.TAG_FILE_SOURCE, ExifInterface.TAG_SCENE_TYPE,
        ExifInterface.TAG_CUSTOM_RENDERED, ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_DIGITAL_ZOOM_RATIO, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_SCENE_CAPTURE_TYPE, ExifInterface.TAG_GAIN_CONTROL, ExifInterface.TAG_CONTRAST,
        ExifInterface.TAG_SATURATION, ExifInterface.TAG_SHARPNESS, ExifInterface.TAG_SUBJECT_DISTANCE_RANGE,
        ExifInterface.TAG_IMAGE_UNIQUE_ID, ExifInterface.TAG_CAMERA_OWNER_NAME, ExifInterface.TAG_BODY_SERIAL_NUMBER,
        ExifInterface.TAG_LENS_SPECIFICATION, ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_LENS_SERIAL_NUMBER, ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_SATELLITES, ExifInterface.TAG_GPS_STATUS, ExifInterface.TAG_GPS_MEASURE_MODE,
        ExifInterface.TAG_GPS_DOP, ExifInterface.TAG_GPS_SPEED_REF, ExifInterface.TAG_GPS_SPEED,
        ExifInterface.TAG_GPS_TRACK_REF, ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_MAP_DATUM, ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
        ExifInterface.TAG_GPS_DEST_LATITUDE, ExifInterface.TAG_GPS_DEST_LONGITUDE_REF, ExifInterface.TAG_GPS_DEST_LONGITUDE,
        ExifInterface.TAG_GPS_DEST_BEARING_REF, ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
        ExifInterface.TAG_GPS_DEST_DISTANCE, ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_DIFFERENTIAL, ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
    )

    /** Keeps the old picture's EXIF in the new JPEG, with orientation normal and the new pixel size. */
    private fun copyExif(source: File, jpeg: File, width: Int, height: Int) {
        try {
            val from = ExifInterface(source.path)
            val to = ExifInterface(jpeg.path)
            for (tag in keptTags) from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
            to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            to.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, width.toString())
            to.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, height.toString())
            to.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            to.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
            to.saveAttributes()
        } catch (_: Exception) {
            // A picture without readable EXIF is still a good picture.
        }
    }
}
