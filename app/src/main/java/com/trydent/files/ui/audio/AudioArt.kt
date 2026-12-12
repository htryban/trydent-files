package com.trydent.files.ui.audio

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trydent.files.ui.category.accent
import com.trydent.files.ui.components.tone
import com.trydent.files.core.storage.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Embedded artwork, decoded down to at most [max] px on its long side. */
@Composable
private fun rememberArtwork(bytes: ByteArray?, max: Int = 1024): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(null, bytes) {
        value = if (bytes == null) null else withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= max) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }
    }
    return bitmap
}

/** The track's artwork, or a music note on a tonal gradient in the audio category's color. */
@Composable
fun AudioArt(bytes: ByteArray?, modifier: Modifier = Modifier, corner: Dp = 28.dp) {
    val art = rememberArtwork(bytes)
    val shape = RoundedCornerShape(corner)
    if (art != null) {
        Image(art, contentDescription = null, modifier = modifier.clip(shape), contentScale = ContentScale.Crop)
    } else {
        val tone = Category.Audio.accent.tone()
        BoxWithConstraints(
            modifier
                .clip(shape)
                .background(Brush.linearGradient(listOf(tone.container, lerp(tone.container, tone.content, 0.4f)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.MusicNote, null,
                Modifier.size(minOf(maxWidth, maxHeight) * 0.45f),
                tint = tone.content.copy(alpha = 0.85f),
            )
        }
    }
}
