package com.trydent.files.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.delay

private const val EnterMs = 220
private const val HoldMs = 600L
private const val ExitMs = 200

/**
 * The one toast on screen. A new [show] while one is up swaps its label and restarts the timer,
 * so confirmations never queue. Whichever host is on top renders it.
 */
@Stable
class DoneToastState {
    internal var label by mutableStateOf("")
    internal var visible by mutableStateOf(false)
    internal var tick by mutableIntStateOf(0)
    /** The last [tick] a host has played. A host that (re)enters composition must not replay an old toast. */
    internal var shown = 0

    fun show(text: String) { label = text; tick++ }
}

/**
 * A small green "done" pill with a check, for confirmations the user doesn't need to read
 * (copied, moved, saved). Slides up from below and fades in, holds briefly, then slides back out.
 * It takes no touches, so it never gets in the way of what's under it.
 */
@Composable
fun DoneToastHost(state: DoneToastState, modifier: Modifier = Modifier) {
    LaunchedEffect(state.tick) {
        if (state.tick == 0) return@LaunchedEffect
        if (state.tick == state.shown) {
            // Already played: a host that took over mid-toast only finishes hiding it.
            if (state.visible) { delay(HoldMs); state.visible = false }
            return@LaunchedEffect
        }
        state.shown = state.tick
        state.visible = true
        delay(EnterMs + HoldMs)
        state.visible = false
    }
    val decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val accelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    AnimatedVisibility(
        visible = state.visible,
        modifier = modifier,
        enter = slideInVertically(tween(EnterMs, easing = decelerate)) { it } + fadeIn(tween(EnterMs, easing = decelerate)),
        exit = slideOutVertically(tween(ExitMs, easing = accelerate)) { it } + fadeOut(tween(ExitMs, easing = accelerate)),
    ) {
        // The snackbar's inverse look: a dark pill with pale text in light theme, the reverse in dark.
        val tone = Accent.Green.tone()
        Surface(
            modifier = Modifier.padding(12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            shape = CircleShape,
            color = tone.content,
            contentColor = tone.container,
            shadowElevation = 6.dp,
            tonalElevation = 6.dp,
        ) {
            Row(
                Modifier.height(40.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(state.label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
