package com.trydent.files.ui.audio

import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import kotlinx.coroutines.delay

/**
 * The slim player at the bottom of the screens while a queue is loaded. [insets] are the system
 * insets the tabs don't already cover (the navigation bar, when the tabs are a rail).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiniPlayer(insets: WindowInsets) {
    val a = LocalAppContainer.current.audio
    // A keyboard over the bottom of the screen would cover it anyway.
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    AnimatedVisibility(
        visible = a.active && !keyboard,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Box(Modifier.fillMaxWidth().windowInsetsPadding(insets).padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Surface(
                onClick = { a.expanded = true },
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 2.dp,
                shadowElevation = 2.dp,
            ) {
                Column {
                    Row(
                        Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AudioArt(a.artwork, Modifier.size(44.dp), corner = 12.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                a.title ?: a.current?.name.orEmpty(),
                                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            val sub = listOfNotNull(a.artist, a.album).joinToString(" · ")
                            if (sub.isNotEmpty()) Text(
                                sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Tip(if (a.playing) "Pause" else "Play") {
                            IconButton(onClick = a::togglePlay) {
                                if (a.buffering) LoadingIndicator(Modifier.size(28.dp))
                                else Icon(if (a.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (a.playing) "Pause" else "Play")
                            }
                        }
                        TipIconButton(Icons.Rounded.Close, "Close player", onClick = a::close)
                    }
                    MiniProgress()
                }
            }
        }
    }
}

@Composable
private fun MiniProgress() {
    val a = LocalAppContainer.current.audio
    var fraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(a.index, a.durationMs) {
        while (true) {
            fraction = if (a.durationMs > 0) (a.positionMs().toFloat() / a.durationMs).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
        drawStopIndicator = {},
    )
}
