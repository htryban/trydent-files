package com.trydent.files.ui.components

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An installed app's launcher icon; a neutral tile while loading or if the app is gone. */
@Composable
fun AppIcon(pkg: String, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val key = if (pkg == "system") "android" else pkg
    val bitmap by produceState(AppIcons.cached(key, px), key, px) {
        if (value == null) value = withContext(Dispatchers.IO) { AppIcons.load(context, key, px) }
    }
    val b = bitmap
    if (b != null) Image(b, contentDescription = null, modifier = modifier.size(size))
    else IconTile(Icons.Rounded.Android, Accent.Slate.tone(), modifier, size = size)
}

private object AppIcons {
    private val cache = LruCache<String, ImageBitmap>(256)

    fun cached(pkg: String, px: Int): ImageBitmap? = cache.get("$pkg@$px")

    fun load(context: Context, pkg: String, px: Int): ImageBitmap? = runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap(px, px).asImageBitmap()
    }.getOrNull()?.also { cache.put("$pkg@$px", it) }
}
