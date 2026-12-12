@file:OptIn(UnstableApi::class)

package com.trydent.files.ui.video

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.runtime.collectAsState
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.ContentFrame
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.shareItems
import com.trydent.files.ui.viewer.InfoPanel
import com.trydent.files.ui.viewer.detectLockedVerticalSwipe
import com.trydent.files.ui.viewer.rememberInfoPanelState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.drawBehind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The built-in video player, over the whole window while a video is open. [onShowInFolder]
 * closes it and opens the video's folder in the app, scrolled to the video.
 */
@Composable
fun VideoPlayerHost(onShowInFolder: (FsLocation) -> Unit) {
    val v = LocalAppContainer.current.video
    val player = v.player ?: return
    key(player) { VideoScreen(player, onShowInFolder) }
}

private const val MaxZoom = 5f

/**
 * Keeps the zoomed picture's edges from coming in past the screen's. Uses the picture's own size
 * (fit or fill), so a letterboxed video stays centred until it's zoomed wider than the screen.
 */
private fun clampPan(pan: Offset, zoom: Float, w: Float, h: Float, aspect: Float, fill: Boolean): Offset {
    var cw = w
    var ch = h
    if (aspect > 0f) {
        val wider = aspect > w / h
        if (wider != fill) ch = w / aspect else cw = h * aspect
    }
    val mx = ((zoom * cw - w) / 2f).coerceAtLeast(0f)
    val my = ((zoom * ch - h) / 2f).coerceAtLeast(0f)
    return Offset(pan.x.coerceIn(-mx, mx), pan.y.coerceIn(-my, my))
}

private enum class Sheet { None, Speed, Audio, Subtitles }

internal enum class Level { Brightness, Volume }

@Composable
private fun VideoScreen(player: ExoPlayer, onShowInFolder: (FsLocation) -> Unit) {
    val c = LocalAppContainer.current
    val v = c.video
    val context = LocalContext.current
    val activity = LocalActivity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val item = v.current
    val inPip = v.inPip

    var controls by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    var fill by rememberSaveable { mutableStateOf(false) }
    // Free zoom from the pinch, on top of fit or fill: 1 is as shown, pan is in pixels.
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var pinching by remember { mutableStateOf(false) }
    val swipeControls = c.settings.settings.collectAsState().value.videoSwipeControls
    var menu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(Sheet.None) }
    var scrubbing by remember { mutableStateOf(false) }
    val panel = rememberInfoPanelState()
    val panelOpen by remember { derivedStateOf { panel.isOpen } }
    // How far the video is pulled down to close, in pixels, and as a fraction of the height.
    var dragY by remember { mutableFloatStateOf(0f) }
    var pulled by remember { mutableFloatStateOf(0f) }
    // Where double taps have taken the video in this run of taps: -1 left, +1 right.
    var seekDir by remember { mutableIntStateOf(0) }
    var seekTotal by remember { mutableIntStateOf(0) }
    var seekStamp by remember { mutableIntStateOf(0) }
    var level by remember { mutableStateOf<Level?>(null) }
    var levelValue by remember { mutableFloatStateOf(0f) }
    var levelStamp by remember { mutableIntStateOf(0) }
    var position by remember { mutableLongStateOf(0L) }
    var bufferedTo by remember { mutableLongStateOf(0L) }
    val originalOrientation = remember(activity) { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }

    // System bars hidden, screen awake, and everything put back on close.
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val behavior = controller?.systemBarsBehavior
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (behavior != null) controller.systemBarsBehavior = behavior
            window?.let {
                val a = it.attributes
                a.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                it.attributes = a
            }
            activity?.requestedOrientation = originalOrientation
            view.keepScreenOn = false
            activity?.let(VideoPip::clear)
        }
    }
    SideEffect { view.keepScreenOn = v.playing }
    LaunchedEffect(controls, sheet, menu, inPip) {
        // A sheet or menu window can bring the bars back.
        if (!inPip) activity?.window?.let { WindowCompat.getInsetsController(it, view).hide(WindowInsetsCompat.Type.systemBars()) }
    }

    // Picture-in-picture: window ratio and play button follow the video; the play button's broadcast lands here.
    if (activity != null) {
        LaunchedEffect(v.playing, v.buffering, v.aspect) { VideoPip.update(activity, v) }
        DisposableEffect(activity) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == VideoPip.ACTION_AUDIO_ONLY) {
                        // From the small window: the audio goes on in the background, and the window goes away.
                        v.handOffToAudio(c.audio, expand = false)
                        activity.moveTaskToBack(true)
                    } else {
                        v.togglePlay()
                    }
                }
            }
            val filter = IntentFilter(VideoPip.ACTION_PLAY_PAUSE).apply { addAction(VideoPip.ACTION_AUDIO_ONLY) }
            ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            onDispose { activity.unregisterReceiver(receiver) }
        }
    }
    LaunchedEffect(inPip) {
        if (inPip) { menu = false; sheet = Sheet.None; zoom = 1f; pan = Offset.Zero; panel.close() }
    }
    LaunchedEffect(v.index) { zoom = 1f; pan = Offset.Zero }

    BackHandler(enabled = !inPip) { if (panel.isOpen) panel.close() else v.close() }

    // The player opens the way the phone is held (a landscape video in portrait is letterboxed) and turns
    // with it. The rotate button locks the other way round; once the phone is physically turned to match,
    // the lock lets go, so turning back later works again (as in most players).
    var lockedLandscape by remember { mutableStateOf<Boolean?>(null) }
    if (activity != null) {
        DisposableEffect(activity, lockedLandscape) {
            val want = lockedLandscape
            val listener = if (want == null) null else object : android.view.OrientationEventListener(activity) {
                override fun onOrientationChanged(deg: Int) {
                    if (deg == ORIENTATION_UNKNOWN) return
                    // Held within 25 degrees of the locked side: hand rotation back to the sensor.
                    val d = deg % 180
                    val heldLandscape = d in 65..115
                    val heldPortrait = d <= 25 || d >= 155
                    if ((want && heldLandscape) || (!want && heldPortrait)) {
                        activity.requestedOrientation = originalOrientation
                        lockedLandscape = null
                    }
                }
            }
            listener?.takeIf { it.canDetectOrientation() }?.enable()
            onDispose { listener?.disable() }
        }
    }

    // The bar follows the video while the controls are up.
    LaunchedEffect(controls, v.index, inPip) {
        while (controls && !inPip) {
            if (!scrubbing) position = v.position()
            bufferedTo = v.buffered()
            delay(250)
        }
    }
    // Controls fade after a few seconds of playing; they stay while paused, on an error, or while one is in use.
    LaunchedEffect(controls, v.playing, touch, menu, sheet, scrubbing, v.error) {
        if (controls && v.playing && !menu && sheet == Sheet.None && !scrubbing && v.error == null) {
            delay(3000)
            controls = false
        }
    }
    LaunchedEffect(v.ended, v.error) { if (v.ended || v.error != null) controls = true }
    LaunchedEffect(seekStamp) {
        if (seekStamp == 0) return@LaunchedEffect
        delay(800)
        seekDir = 0
        seekTotal = 0
    }
    LaunchedEffect(levelStamp) {
        if (levelStamp == 0) return@LaunchedEffect
        delay(900)
        level = null
    }
    LaunchedEffect(v.resumedAt) {
        if (v.resumedAt == null) return@LaunchedEffect
        delay(6000)
        v.resumedAt = null
    }

    // Taps: one shows or hides the controls, quick taps on the left or right third skip 10 s each.
    var lastTap by remember { mutableLongStateOf(0L) }
    var pendingToggle by remember { mutableStateOf<Job?>(null) }
    val tap: (Float, Float) -> Unit = tap@{ x, width ->
        // A tap on the video while the info panel is up closes the panel.
        if (panel.isOpen) { panel.close(); return@tap }
        val now = SystemClock.uptimeMillis()
        val quick = now - lastTap < 350
        lastTap = now
        val side = when {
            x < width / 3f -> -1
            x > width * 2f / 3f -> 1
            else -> 0
        }
        pendingToggle?.cancel()
        if (quick && side != 0) {
            if (side != seekDir) seekTotal = 0
            seekDir = side
            seekTotal += 10
            seekStamp++
            v.seekBy(side * 10_000L)
            position = v.position()
        } else {
            pendingToggle = scope.launch {
                delay(300)
                controls = !controls
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(Color.Black.copy(alpha = (1f - pulled * 1.6f).coerceIn(0f, 1f))) }
            // Pinch zooms around the fingers. It sits above the controls and runs first, so a pinch
            // that starts on a button zooms instead of pressing it.
            .pointerInput(inPip) {
                if (inPip) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.size >= 2) {
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            pinching = true
                            val newZoom = (zoom * event.calculateZoom()).coerceIn(1f, MaxZoom)
                            val focus = event.calculateCentroid() - Offset(w / 2f, h / 2f)
                            val ratio = newZoom / zoom
                            // Keep the picture under the fingers where it is.
                            pan = clampPan(focus - (focus - pan) * ratio + event.calculatePan(), newZoom, w, h, v.aspect, fill)
                            zoom = newZoom
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    pinching = false
                    if (zoom < 1.03f) { zoom = 1f; pan = Offset.Zero }
                }
            },
    ) {
        // A texture view, not the default surface view: a surface view doesn't follow graphicsLayer scaling.
        ContentFrame(
            player = player,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val away = 1f - 0.15f * pulled.coerceIn(0f, 1f)
                    scaleX = zoom * away
                    scaleY = zoom * away
                    translationX = pan.x
                    translationY = pan.y + dragY - panel.lift
                },
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            contentScale = if (fill) ContentScale.Crop else ContentScale.Fit,
        )
        if (inPip) return@Box

        Subtitles(v.cues, lifted = controls)

        // Touches: taps, vertical drags for brightness and volume, pinch for fit and fill.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { tap(it.x, size.width.toFloat()) }) }
                .pointerInput(swipeControls) {
                    var start = 0f
                    var travelled = 0f
                    // null: the swipe closes the player or opens the info panel.
                    var kind: Level? = null
                    var panelMode = false
                    val springBack = {
                        scope.launch {
                            animate(dragY, 0f, 0f, spring(dampingRatio = 0.85f, stiffness = 380f)) { x, _ ->
                                dragY = x
                                pulled = x / size.height
                            }
                        }
                        Unit
                    }
                    detectLockedVerticalSwipe(
                        canStart = { at ->
                            // Not while zoomed in (one finger pans then) or while the seek bar is in use.
                            kind = when {
                                !swipeControls -> null
                                at.x < size.width / 3f -> Level.Brightness
                                at.x > size.width * 2f / 3f -> Level.Volume
                                else -> null
                            }
                            !pinching && !scrubbing && (kind != null || zoom <= 1.01f)
                        },
                        onStart = { dy ->
                            val k = kind
                            if (k != null) {
                                start = if (k == Level.Brightness) currentBrightness(context, activity) else currentVolume(context)
                                travelled = 0f
                            } else {
                                panelMode = panel.isOpen || dy < 0f
                                if (panelMode) panel.dragStart()
                            }
                        },
                        onDrag = { dy ->
                            val k = kind
                            if (k != null) {
                                travelled -= dy
                                val next = (start + travelled / (size.height * 0.75f)).coerceIn(0f, 1f)
                                if (k == Level.Brightness) setBrightness(activity, next) else setVolume(context, next)
                                level = k
                                levelValue = next
                                levelStamp++
                            } else if (panelMode) {
                                panel.dragBy(-dy)
                            } else {
                                dragY = (dragY + dy).coerceAtLeast(0f)
                                pulled = dragY / size.height
                            }
                        },
                        onEnd = { vy ->
                            if (kind != null) return@detectLockedVerticalSwipe
                            if (panelMode) panel.settle(-vy)
                            else if (dragY > size.height * 0.1f || vy > 1500f) {
                                val h = size.height.toFloat()
                                scope.launch {
                                    animate(dragY, h * 1.1f, vy, spring(dampingRatio = 1f, stiffness = 600f)) { x, _ ->
                                        dragY = x
                                        pulled = (x / h).coerceAtMost(1f)
                                    }
                                    v.close()
                                }
                            } else springBack()
                        },
                        onCancel = {
                            if (kind != null) return@detectLockedVerticalSwipe
                            if (panelMode) panel.settle(0f) else springBack()
                        },
                    )
                }
                // One finger pans while zoomed. It runs first, so the swipes and taps above ignore
                // what it takes. (Pinch is on the outer box, above the controls.)
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var moved = Offset.Zero
                        var panning = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            if (zoom > 1f && event.changes.size == 1 && !event.changes[0].isConsumed) {
                                val change = event.changes[0]
                                moved += change.positionChange()
                                if (!panning && moved.getDistance() > slop) panning = true
                                if (panning) {
                                    pan = clampPan(pan + change.positionChange(), zoom, w, h, v.aspect, fill)
                                    change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        )

        if (zoom > 1.01f) {
            ZoomChip(zoom, pinching, onReset = { zoom = 1f; pan = Offset.Zero })
        }

        SeekIndicator(seekDir, seekTotal)
        LevelIndicator(level, levelValue)

        if (v.buffering && v.error == null && !controls) BufferingSpinner()

        InfoPanel(panel) { item?.let { VideoInfoContent(it, player) } }

        v.resumedAt?.let { at ->
            ResumedNotice(at, lifted = controls, onStartOver = v::startOver)
        }

        v.error?.let { error ->
            VideoError(
                error = error,
                hasNext = v.hasNext,
                onNext = v::next,
                onOpenWith = { item?.let { scope.launch { openItem(context, c, it, chooser = true) } } },
            )
        }

        AnimatedVisibility(controls && !panelOpen, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            VideoControls(
                title = item?.name.orEmpty(),
                playing = v.playing,
                buffering = v.buffering && v.error == null,
                failed = v.error != null,
                showSkip = v.items.size > 1,
                hasPrevious = v.hasPrevious,
                hasNext = v.hasNext,
                durationMs = v.durationMs,
                positionMs = position,
                bufferedMs = bufferedTo,
                fill = fill,
                canPip = activity != null && VideoPip.supported(activity),
                menuOpen = menu,
                hasAudioChoice = trackChoices(v.tracks, androidx.media3.common.C.TRACK_TYPE_AUDIO).size > 1,
                hasSubtitles = trackChoices(v.tracks, androidx.media3.common.C.TRACK_TYPE_TEXT).isNotEmpty(),
                canShowInFolder = item?.location?.parent != null,
                onBack = v::close,
                onMenu = { menu = it },
                onPlayPause = { touch++; v.togglePlay() },
                onPrevious = { touch++; v.previous() },
                onNext = { touch++; v.next() },
                onScrub = { scrubbing = true; position = (it * v.durationMs).toLong() },
                onScrubDone = { f -> v.seekTo((f * v.durationMs).toLong()); scrubbing = false },
                onToggleFill = { touch++; fill = !fill; zoom = 1f; pan = Offset.Zero },
                onAudioOnly = { menu = false; v.handOffToAudio(c.audio, expand = true) },
                onRotate = {
                    touch++
                    activity?.let {
                        val landscape = config.screenWidthDp > config.screenHeightDp
                        it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        lockedLandscape = !landscape
                    }
                },
                onPip = { activity?.let { VideoPip.enter(it, v) } },
                onSpeed = { menu = false; sheet = Sheet.Speed },
                onAudio = { menu = false; sheet = Sheet.Audio },
                onSubtitles = { menu = false; sheet = Sheet.Subtitles },
                onShowInFolder = { menu = false; item?.location?.let(onShowInFolder) },
                onShare = { menu = false; item?.let { scope.launch { shareItems(context, c, listOf(it)) } } },
                onOpenWith = { menu = false; item?.let { scope.launch { openItem(context, c, it, chooser = true) } } },
                onInfo = { menu = false; panel.open() },
            )
        }
    }

    when (sheet) {
        Sheet.None -> {}
        Sheet.Speed -> SpeedSheet(v.speed, onPick = { v.changeSpeed(it) }, onDismiss = { sheet = Sheet.None })
        Sheet.Audio -> TrackSheet(
            title = "Audio track", type = androidx.media3.common.C.TRACK_TYPE_AUDIO, tracks = v.tracks, allowOff = false,
            onPick = v::selectTrack, onDismiss = { sheet = Sheet.None },
        )
        Sheet.Subtitles -> TrackSheet(
            title = "Subtitles", type = androidx.media3.common.C.TRACK_TYPE_TEXT, tracks = v.tracks, allowOff = true,
            onPick = v::selectTrack, onDismiss = { sheet = Sheet.None },
        )
    }
}

private fun currentBrightness(context: Context, activity: android.app.Activity?): Float {
    val set = activity?.window?.attributes?.screenBrightness ?: -1f
    if (set >= 0f) return set
    val system = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
    return (system / 255f).coerceIn(0.02f, 1f)
}

private fun setBrightness(activity: android.app.Activity?, value: Float) {
    val window = activity?.window ?: return
    val a = window.attributes
    a.screenBrightness = value.coerceIn(0.01f, 1f)
    window.attributes = a
}

private fun currentVolume(context: Context): Float {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
}

private fun setVolume(context: Context, value: Float) {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max).roundToInt().coerceIn(0, max), 0)
}
