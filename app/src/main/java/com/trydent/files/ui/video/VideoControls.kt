package com.trydent.files.ui.video

import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.PlaybackException
import androidx.media3.common.text.Cue
import kotlin.math.roundToInt

private val Scrim = Color.Black.copy(alpha = 0.55f)

// Taller and darker than the buttons' scrim, so white text stays readable over bright video.
private val EdgeShade = listOf(Color.Black.copy(alpha = 0.7f), Color.Black.copy(alpha = 0.35f), Color.Transparent)

/** "1:05" or "1:02:03". */
internal fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VideoControls(
    title: String,
    playing: Boolean,
    buffering: Boolean,
    failed: Boolean,
    showSkip: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    durationMs: Long,
    positionMs: Long,
    bufferedMs: Long,
    fill: Boolean,
    canPip: Boolean,
    menuOpen: Boolean,
    hasAudioChoice: Boolean,
    hasSubtitles: Boolean,
    canShowInFolder: Boolean,
    onBack: () -> Unit,
    onMenu: (Boolean) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubDone: (Float) -> Unit,
    onToggleFill: () -> Unit,
    onRotate: () -> Unit,
    onPip: () -> Unit,
    onSpeed: () -> Unit,
    onAudio: () -> Unit,
    onSubtitles: () -> Unit,
    onShowInFolder: () -> Unit,
    onShare: () -> Unit,
    onOpenWith: () -> Unit,
    onInfo: () -> Unit,
    onAudioOnly: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        // Top: back, name, menu.
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(EdgeShade))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Close", onClick = onBack, tint = Color.White)
            Text(
                title,
                Modifier.weight(1f).padding(horizontal = 4.dp),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Box {
                TipIconButton(Icons.Rounded.MoreVert, "More", onClick = { onMenu(true) }, tint = Color.White)
                DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }) {
                    MenuRow("Playback speed", Icons.Rounded.Speed, onSpeed)
                    MenuRow("Play audio only", Icons.Rounded.Headphones, onAudioOnly)
                    if (hasAudioChoice) MenuRow("Audio track", Icons.Rounded.Audiotrack, onAudio)
                    if (hasSubtitles) MenuRow("Subtitles", Icons.Rounded.Subtitles, onSubtitles)
                    if (canShowInFolder) MenuRow("Show in folder", Icons.Rounded.FolderOpen, onShowInFolder)
                    MenuRow("Share", Icons.Rounded.Share, onShare)
                    MenuRow("Open with", Icons.AutoMirrored.Rounded.OpenInNew, onOpenWith)
                    MenuRow("Info", Icons.Rounded.Info, onInfo)
                }
            }
        }

        if (failed) return@Box

        // Centre: previous, play or pause, next.
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showSkip) RoundButton(Icons.Rounded.SkipPrevious, "Previous video", 52.dp, enabled = hasPrevious, onClick = onPrevious)
            Box(Modifier.size(72.dp).clip(CircleShape).background(Scrim), contentAlignment = Alignment.Center) {
                if (buffering) {
                    LoadingIndicator(Modifier.size(48.dp), color = Color.White)
                } else {
                    Tip(if (playing) "Pause" else "Play") {
                        IconButton(onClick = onPlayPause, Modifier.size(72.dp)) {
                            Icon(
                                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                if (playing) "Pause" else "Play",
                                Modifier.size(40.dp),
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
            if (showSkip) RoundButton(Icons.Rounded.SkipNext, "Next video", 52.dp, enabled = hasNext, onClick = onNext)
        }

        // Bottom: seek bar with times, then the view buttons.
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(EdgeShade.reversed()))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(start = 16.dp, end = 16.dp, top = 48.dp, bottom = 4.dp),
        ) {
            val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            val buffered = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            val state = remember { SliderState(0f) }
            var dragging by remember { mutableStateOf(false) }
            SideEffect { if (!dragging) state.value = fraction }
            val shown = if (dragging) state.value else fraction
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(clock((shown * durationMs).toLong()), style = MaterialTheme.typography.labelMedium, color = Color.White)
                Slider(
                    state = state,
                    onValueChange = { dragging = true; state.value = it; onScrub(it) },
                    onValueChangeFinished = { dragging = false; onScrubDone(state.value) },
                    enabled = durationMs > 0,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    track = { SeekTrack(it.value, buffered) },
                )
                Text(clock(durationMs), style = MaterialTheme.typography.labelMedium, color = Color.White)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Tip(if (fill) "Fit to screen" else "Fill screen") {
                    IconButton(onClick = onToggleFill) {
                        Icon(if (fill) Icons.Rounded.FitScreen else Icons.Rounded.AspectRatio, if (fill) "Fit to screen" else "Fill screen", tint = Color.White)
                    }
                }
                TipIconButton(Icons.Rounded.ScreenRotation, "Rotate", onClick = onRotate, tint = Color.White)
                if (canPip) TipIconButton(Icons.Rounded.PictureInPictureAlt, "Picture in picture", onClick = onPip, tint = Color.White)
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}

@Composable
private fun RoundButton(icon: ImageVector, description: String, size: androidx.compose.ui.unit.Dp, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(Scrim), contentAlignment = Alignment.Center) {
        Tip(description) {
            IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(size)) {
                Icon(icon, description, Modifier.size(28.dp), tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f))
            }
        }
    }
}

/** The seek bar: what's loaded ahead of the position shows lighter than the rest. */
@Composable
private fun SeekTrack(played: Float, buffered: Float) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color.White.copy(alpha = 0.25f), Offset.Zero, size, r)
        if (buffered > 0f) drawRoundRect(Color.White.copy(alpha = 0.5f), Offset.Zero, Size(size.width * buffered, size.height), r)
        if (played > 0f) drawRoundRect(color, Offset.Zero, Size(size.width * played, size.height), r)
    }
}

/** Subtitle text, above the seek bar while the controls are showing. */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.Subtitles(cues: List<Cue>, lifted: Boolean) {
    val text = cues.mapNotNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }.joinToString("\n")
    if (text.isEmpty()) return
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 24.dp, vertical = if (lifted) 112.dp else 24.dp),
    ) {
        Text(
            text,
            Modifier.clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.SeekIndicator(direction: Int, seconds: Int) {
    if (direction == 0 || seconds == 0) return
    Row(
        Modifier
            .align(if (direction < 0) Alignment.CenterStart else Alignment.CenterEnd)
            .padding(horizontal = 40.dp)
            .clip(RoundedCornerShape(50))
            .background(Scrim)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (direction < 0) Icons.Rounded.FastRewind else Icons.Rounded.FastForward, null, tint = Color.White)
        Text(if (direction < 0) "−$seconds s" else "+$seconds s", style = MaterialTheme.typography.titleMedium, color = Color.White)
    }
}

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.LevelIndicator(level: Level?, value: Float) {
    if (level == null) return
    Column(
        Modifier
            .align(if (level == Level.Brightness) Alignment.CenterStart else Alignment.CenterEnd)
            .padding(horizontal = 32.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Scrim)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(if (level == Level.Brightness) Icons.Rounded.BrightnessMedium else Icons.Rounded.VolumeUp, null, tint = Color.White)
        Box(Modifier.width(6.dp).height(96.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.3f))) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(value).background(Color.White))
        }
        Text("${(value * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = Color.White)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.BufferingSpinner() {
    LoadingIndicator(Modifier.align(Alignment.Center).size(56.dp), color = Color.White)
}

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.ResumedNotice(at: Long, lifted: Boolean, onStartOver: () -> Unit) {
    Row(
        Modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(bottom = if (lifted) 120.dp else 32.dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0xE6202124))
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Resumed at ${clock(at)}", style = MaterialTheme.typography.bodyMedium, color = Color.White)
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onStartOver) { Text("Start over") }
    }
}

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.VideoError(
    error: PlaybackException, hasNext: Boolean, onNext: () -> Unit, onOpenWith: () -> Unit,
) {
    val message = when (error.errorCode) {
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "This video can't be played here"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "The file is gone"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "Trydent Files can't read this video"
        else -> if (error.errorCode in 2000..2999) "Couldn't read this video" else "This video can't be played"
    }
    Column(
        Modifier.align(Alignment.Center).padding(32.dp).widthIn(max = 420.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(48.dp), tint = Color.White.copy(alpha = 0.7f))
        Spacer(Modifier.height(12.dp))
        Text(message, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onOpenWith) { Text("Open with…") }
            if (hasNext) TextButton(onClick = onNext) { Text("Next video") }
        }
    }
}

/** The zoom, while pinching or zoomed in; a tap on it goes back to the whole picture. */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.ZoomChip(zoom: Float, pinching: Boolean, onReset: () -> Unit) {
    Row(
        Modifier
            .align(Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .padding(top = 72.dp)
            .clip(RoundedCornerShape(50))
            .background(Scrim)
            .clickable(enabled = !pinching, onClick = onReset)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("%.1f×".format(zoom), style = MaterialTheme.typography.labelLarge, color = Color.White)
        if (!pinching) Text("  ·  Fit", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.75f))
    }
}
