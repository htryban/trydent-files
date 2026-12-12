package com.trydent.files.ui.viewer

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.trydent.files.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Debug builds: "info:open" / "info:close" over the debug bridge reach whichever viewer is open. */
object InfoPanelDebug {
    val commands = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
}

/**
 * The state of the in-window info panel the full-screen viewers share: how far it's come up
 * ([progress], 0 closed to 1 open), driven by drags and settled with a spring.
 */
@Stable
class InfoPanelState(private val scope: CoroutineScope) {
    var progress by mutableFloatStateOf(0f)
        private set

    /** The panel's own height in pixels, once it has been laid out. */
    internal var height = 0f
    internal var windowHeight = 0f
    private var job: Job? = null
    private var startedOpen = false

    val isOpen: Boolean get() = progress > 0f

    /** How tall the panel is, or a guess before the first layout, so a drag can start at once. */
    val span: Float get() = if (height > windowHeight * 0.15f) height else windowHeight * 0.4f

    /** How far the content above should move up: half of what the panel has revealed. */
    val lift: Float get() = progress * span / 2f

    fun dragStart() {
        job?.cancel()
        startedOpen = progress > 0.5f
    }

    /** Moves the panel by [up] pixels (negative: down). */
    fun dragBy(up: Float) {
        progress = (progress + up / span).coerceIn(0f, 1f)
    }

    /** Lets go at [velocityUp] px/s (negative: moving down): the position and the fling pick open or closed. */
    fun settle(velocityUp: Float) {
        val fling = 600f * (windowHeight / 800f).coerceAtLeast(1f)
        val open = when {
            velocityUp > fling -> true
            velocityUp < -fling -> false
            else -> progress > if (startedOpen) 0.65f else 0.35f
        }
        animateTo(if (open) 1f else 0f, velocityUp / span)
    }

    fun open() = animateTo(1f, 0f)
    fun close() = animateTo(0f, 0f)
    fun toggle() = if (progress > 0.5f) close() else open()

    private fun animateTo(target: Float, velocity: Float) {
        job?.cancel()
        job = scope.launch {
            animate(progress, target, velocity, spring(dampingRatio = 0.85f, stiffness = 380f)) { v, _ -> progress = v }
        }
    }

    internal val scrollConnection = object : NestedScrollConnection {
        // Dragging up opens the rest of the panel before its content scrolls.
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (available.y < 0f && progress < 1f) {
                if (progress == 0f || job?.isActive == true) dragStart()
                val before = progress
                dragBy(-available.y)
                return Offset(0f, -(progress - before) * span)
            }
            // A drag down while the panel is partly open keeps pulling it down.
            if (available.y > 0f && progress in 0.0001f..0.9999f) {
                val before = progress
                dragBy(-available.y)
                return Offset(0f, (before - progress) * span)
            }
            return Offset.Zero
        }

        // The content is at its top: the rest of a drag down closes the panel.
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y <= 0f || progress <= 0f) return Offset.Zero
            if (progress >= 1f) dragStart()
            val before = progress
            dragBy(-available.y)
            return Offset(0f, (before - progress) * span)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (progress in 0.0001f..0.9999f) {
                settle(-available.y)
                return available
            }
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (progress > 0f && available.y > 0f) {
                settle(-available.y)
                return available
            }
            return Velocity.Zero
        }
    }
}

@Composable
fun rememberInfoPanelState(): InfoPanelState {
    val scope = rememberCoroutineScope()
    val state = remember { InfoPanelState(scope) }
    if (BuildConfig.DEBUG) {
        LaunchedEffect(state) { InfoPanelDebug.commands.collect { if (it) state.open() else state.close() } }
    }
    return state
}

/**
 * The panel itself: it comes up from the bottom edge and follows the finger. It is in the window,
 * not a sheet's own window, so a drag that began on the picture can carry it. Height is the
 * content's, up to about 65% of the window; taller content scrolls.
 */
@Composable
fun BoxScope.InfoPanel(state: InfoPanelState, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        state.windowHeight = with(androidx.compose.ui.platform.LocalDensity.current) { maxHeight.toPx() }
        Surface(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxHeight * 0.65f)
                .onSizeChanged { state.height = it.height.toFloat() }
                .graphicsLayer { translationY = size.height * (1f - state.progress) }
                .nestedScroll(state.scrollConnection),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .pointerInput(state) {
                            detectLockedVerticalSwipe(
                                canStart = { true },
                                onStart = { state.dragStart() },
                                onDrag = { state.dragBy(-it) },
                                onEnd = { state.settle(-it) },
                                onCancel = { state.settle(0f) },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 32.dp, height = 4.dp)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(2.dp)),
                    )
                }
                if (state.isOpen) {
                    Column(
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .navigationBarsPadding()
                            .padding(bottom = 16.dp),
                    ) { content() }
                }
            }
        }
    }
}

/**
 * One vertical drag, locked to its direction: it starts after touch slop only if the finger went
 * more up or down than sideways (so a pager's horizontal swipes still work) and nothing below has
 * taken the touch. [onStart] gets the first direction (negative: up), [onEnd] the velocity in px/s.
 * A second finger cancels it.
 */
internal suspend fun PointerInputScope.detectLockedVerticalSwipe(
    canStart: (Offset) -> Boolean,
    onStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onEnd: (Float) -> Unit,
    onCancel: () -> Unit,
) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!canStart(down.position)) return@awaitEachGesture
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var total = Offset.Zero
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if (change.isConsumed || !change.pressed || event.changes.count { it.pressed } > 1) return@awaitEachGesture
            tracker.addPosition(change.uptimeMillis, change.position)
            total += change.positionChange()
            if (total.getDistance() > slop) {
                if (abs(total.y) <= abs(total.x)) return@awaitEachGesture
                break
            }
        }
        onStart(total.y)
        // The distance up to the slop is part of the drag.
        onDrag(total.y)
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || event.changes.count { it.pressed } > 1) { onCancel(); return@awaitEachGesture }
            tracker.addPosition(change.uptimeMillis, change.position)
            if (!change.pressed) {
                onEnd(tracker.calculateVelocity().y)
                return@awaitEachGesture
            }
            val dy = change.positionChange().y
            if (dy != 0f) onDrag(dy)
            change.consume()
        }
    }
}

@Composable
internal fun InfoTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        maxLines = 3,
        overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis,
        modifier = Modifier.padding(horizontal = 24.dp),
    )
    Spacer(Modifier.height(12.dp))
}

/** A label over a value, for panels that have no icons. */
@Composable
internal fun InfoField(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
