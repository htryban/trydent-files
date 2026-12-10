package com.trydent.files.ui.audio

import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import android.Manifest
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.audio.AudioController
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.browser.shareItems
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.viewer.InfoPanel
import com.trydent.files.ui.viewer.detectLockedVerticalSwipe
import com.trydent.files.ui.viewer.rememberInfoPanelState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SpeedChoices = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

private fun speedLabel(s: Float) = (if (s % 1f == 0f) s.toInt().toString() else s.toString().trimEnd('0')) + "x"

internal fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * The expanded audio player, over the whole window (the tabs included) while it's open.
 * [onShowInFolder] shows the track in its folder.
 */
@Composable
fun AudioPlayerHost(onShowInFolder: (FsLocation) -> Unit) {
    val audio = LocalAppContainer.current.audio
    val visible = audio.expanded && audio.active

    // Android 13+: the media notification needs the permission; playback works without it.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(audio.askNotifications) {
        if (audio.askNotifications) {
            audio.notificationsAsked()
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(tween(300)) { it } + fadeIn(tween(200)),
        exit = slideOutVertically(tween(260)) { it } + fadeOut(tween(220)),
    ) {
        AudioPlayerScreen(audio, closing = !visible, onShowInFolder)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AudioPlayerScreen(a: AudioController, closing: Boolean, onShowInFolder: (FsLocation) -> Unit) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var backProgress by remember { mutableFloatStateOf(0f) }
    // How far a swipe down has pulled the player.
    var pull by remember { mutableFloatStateOf(0f) }
    var queueOpen by remember { mutableStateOf(false) }
    val panel = rememberInfoPanelState()
    val panelOpen by remember { derivedStateOf { panel.isOpen } }

    PredictiveBackHandler(enabled = !closing) { events ->
        try {
            events.collect { backProgress = it.progress }
            a.expanded = false
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    BackHandler(enabled = panelOpen && !closing) { panel.close() }

    val item = a.current
    Box(Modifier.fillMaxSize()) {
    Surface(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = pull - panel.lift
                val s = 1f - 0.1f * backProgress
                scaleX = s
                scaleY = s
                if (backProgress > 0f) {
                    shape = RoundedCornerShape(32.dp * backProgress)
                    clip = true
                }
            }
            // Down minimizes the player, up opens the info panel.
            .pointerInput(Unit) {
                val close = 120.dp.toPx()
                var panelMode = false
                val springBack = {
                    scope.launch { animate(pull, 0f, 0f, spring(dampingRatio = 0.85f, stiffness = 380f)) { v, _ -> pull = v } }
                    Unit
                }
                detectLockedVerticalSwipe(
                    canStart = { true },
                    onStart = { dy ->
                        panelMode = panel.isOpen || dy < 0f
                        if (panelMode) panel.dragStart()
                    },
                    onDrag = { dy -> if (panelMode) panel.dragBy(-dy) else pull = (pull + dy).coerceAtLeast(0f) },
                    onEnd = { vy ->
                        if (panelMode) panel.settle(-vy)
                        else if (pull > close || vy > 1500f) a.expanded = false
                        else springBack()
                    },
                    onCancel = { if (panelMode) panel.settle(0f) else springBack() },
                )
            },
        color = MaterialTheme.colorScheme.surface,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth > maxHeight && maxWidth >= 560.dp
            Column(Modifier.fillMaxSize()) {
                TopBar(
                    onCollapse = { a.expanded = false },
                    onQueue = { queueOpen = true },
                    onFolder = item?.location?.takeIf { it.parent != null }?.let { track -> { onShowInFolder(track) } },
                    onShare = item?.let { { scope.launch { shareItems(context, c, listOf(it)) } } },
                )
                if (wide) {
                    Row(
                        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                    ) {
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            AudioArt(a.artwork, Modifier.widthIn(max = 420.dp).aspectRatio(1f))
                        }
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            TrackInfo(a)
                            Spacer(Modifier.height(8.dp))
                            SeekBar(a)
                            Controls(a)
                        }
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp)) {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            AudioArt(a.artwork, Modifier.widthIn(max = 420.dp).aspectRatio(1f))
                        }
                        TrackInfo(a)
                        Spacer(Modifier.height(8.dp))
                        SeekBar(a)
                        Controls(a)
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }

    InfoPanel(panel) { AudioInfoContent(a, onShowInFolder = item?.location?.takeIf { it.parent != null }?.let { { panel.close(); onShowInFolder(it) } }) }
    }

    if (queueOpen) QueueSheet(a, onDismiss = { queueOpen = false })
}

@Composable
private fun TopBar(onCollapse: () -> Unit, onQueue: () -> Unit, onFolder: (() -> Unit)?, onShare: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TipIconButton(Icons.Rounded.KeyboardArrowDown, "Minimize player", onClick = onCollapse)
        Text(
            "Now playing", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TipIconButton(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", onClick = onQueue)
        TipIconButton(Icons.Rounded.FolderOpen, "Show in folder", onClick = { onFolder?.invoke() }, enabled = onFolder != null)
        TipIconButton(Icons.Rounded.Share, "Share", onClick = { onShare?.invoke() }, enabled = onShare != null)
    }
}

@Composable
private fun TrackInfo(a: AudioController) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            a.title ?: a.current?.name.orEmpty(),
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        val sub = listOfNotNull(a.artist, a.album).joinToString(" · ")
        if (sub.isNotEmpty()) Text(
            sub, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SeekBar(a: AudioController) {
    var position by remember { mutableLongStateOf(a.positionMs()) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            if (dragging == null) position = a.positionMs()
            delay(250)
        }
    }
    val duration = a.durationMs
    val fraction = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val shown = if (duration > 0) (fraction * duration).toLong() else position
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = fraction,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { f ->
                    val target = (f * duration).toLong()
                    a.seekTo(target)
                    position = target
                }
                dragging = null
            },
            enabled = duration > 0,
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = MaterialTheme.typography.labelMedium
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Text(clock(shown), style = style, color = color)
            Text(if (duration > 0) "-" + clock(duration - shown) else "", style = style, color = color)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Controls(a: AudioController) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Tip("Previous") { IconButton(onClick = a::previous, Modifier.size(52.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(32.dp)) } }
            Tip("Back 10 seconds") { IconButton(onClick = a::skipBack, Modifier.size(52.dp)) { Icon(Icons.Rounded.Replay10, "Back 10 seconds", Modifier.size(32.dp)) } }
            Tip(if (a.playing) "Pause" else "Play") {
                FilledIconButton(onClick = a::togglePlay, Modifier.size(76.dp)) {
                    if (a.buffering) LoadingIndicator(Modifier.size(40.dp), color = MaterialTheme.colorScheme.onPrimary)
                    else Icon(
                        if (a.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (a.playing) "Pause" else "Play", Modifier.size(40.dp),
                    )
                }
            }
            Tip("Forward 10 seconds") { IconButton(onClick = a::skipForward, Modifier.size(52.dp)) { Icon(Icons.Rounded.Forward10, "Forward 10 seconds", Modifier.size(32.dp)) } }
            Tip("Next") { IconButton(onClick = a::next, Modifier.size(52.dp)) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(32.dp)) } }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Tip(if (a.shuffle) "Shuffle on" else "Shuffle off") {
                FilledTonalIconToggleButton(checked = a.shuffle, onCheckedChange = { a.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, if (a.shuffle) "Shuffle on" else "Shuffle off")
                }
            }
            SpeedButton(a)
            val repeatLabel = when (a.repeatMode) {
                Player.REPEAT_MODE_ONE -> "Repeat one"
                Player.REPEAT_MODE_ALL -> "Repeat all"
                else -> "Repeat off"
            }
            Tip(repeatLabel) {
                FilledTonalIconToggleButton(checked = a.repeatMode != Player.REPEAT_MODE_OFF, onCheckedChange = { a.cycleRepeat() }) {
                    Icon(
                        if (a.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        repeatLabel,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedButton(a: AudioController) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(speedLabel(a.speed), style = MaterialTheme.typography.titleMedium)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SpeedChoices.forEach { s ->
                DropdownMenuItem(
                    text = { Text(speedLabel(s)) },
                    onClick = { a.changeSpeed(s); open = false },
                    trailingIcon = { if (s == a.speed) Icon(Icons.Rounded.Check, null) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(a: AudioController, onDismiss: () -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (a.index - 2).coerceAtLeast(0))
    AppBottomSheet(onDismissRequest = onDismiss) {
        Text(
            if (a.queue.size == 1) "Queue · 1 track" else "Queue · ${a.queue.size} tracks",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge,
        )
        LazyColumn(Modifier.weight(1f, fill = false), state = list) {
            itemsIndexed(a.queue, key = { _, it -> it.location.toString() }) { i, item ->
                val now = i == a.index
                ListItem(
                    headlineContent = {
                        Text(item.name.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingContent = {
                        if (now) Icon(Icons.Rounded.GraphicEq, "Playing", tint = MaterialTheme.colorScheme.primary)
                        else Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(
                        containerColor = Color.Transparent,
                        headlineColor = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier.clickable { a.playAt(i) },
                )
            }
        }
    }
}
