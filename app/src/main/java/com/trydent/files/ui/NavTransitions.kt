package com.trydent.files.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.navigation3.scene.Scene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Screen transitions. A new screen slides in over the current one; going back slides it off and
 * uncovers the previous screen, which drifts in from a little to the side. The back gesture plays
 * the same motion, scrubbed by the finger: linear while dragging, so the page stays under the
 * thumb, then finished from wherever it was let go.
 *
 * Opening a screen and going back with a button don't use NavDisplay's own animation. Its clock
 * starts before the new screen has composed, and a big screen can take a good part of the slide
 * to compose and lay out, so the slide used to show up most of the way done. Instead each screen
 * moves itself ([Slide], applied by the screen's frame), starting once the screen that's coming
 * into view has been drawn; NavDisplay only keeps both screens around until then.
 */
object NavTransitions {
    /**
     * Material 3 "emphasized": it eases out of the start before it travels, so a frame that runs
     * late near the start doesn't show as a jump. (Emphasized decelerate went 40% of the way in
     * its first 16 ms.)
     */
    val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val PUSH_MS = 450
    const val POP_MS = 400
    const val PARALLAX = 4 // the uncovered screen starts a quarter of the width off

    /**
     * For a [slide] made with a button: no motion of NavDisplay's own. The screens' frames move
     * them, and keep the one going away there (with an animation of their own on the transition)
     * until it's done.
     */
    fun selfDriven(slide: Slide) = ContentTransform(
        EnterTransition.None,
        ExitTransition.None,
        // Going back, the page going away stays on top while it slides off.
        targetContentZIndex = if (slide.kind == SlideKind.Pop) -1f else 0f,
    )

    val predictivePop: AnimatedContentTransitionScope<Scene<Route>>.(Int) -> ContentTransform = { edge ->
        // Back always moves the same way, from either edge: the page goes off to the right and the
        // one before it comes in from the left, as going back with a button does.
        val dir = 1
        val linear = tween<Float>(POP_MS, easing = LinearEasing)
        ContentTransform(
            targetContentEnter = slideInHorizontally(tween(POP_MS, easing = LinearEasing)) { -dir * it / PARALLAX } +
                fadeIn(linear, initialAlpha = 0.7f),
            initialContentExit = slideOutHorizontally(tween(POP_MS, easing = LinearEasing)) { dir * it },
            targetContentZIndex = -1f,
        )
    }
}

enum class SlideKind(val durationMs: Int) {
    Push(NavTransitions.PUSH_MS),
    Pop(NavTransitions.POP_MS),
    /** The back gesture: NavDisplay animates it, following the finger. */
    Gesture(NavTransitions.POP_MS),
}

/** One change of screen in a pane, from scene [from] to scene [to] (their keys): which way, and how far it has got. */
class Slide internal constructor(
    val kind: SlideKind,
    val from: Any,
    val to: Any,
    start: Float,
    /** Turned back part-way through another slide: it starts from where that one had got to. */
    internal val reversal: Boolean,
) {
    val progress = Animatable(start)
    /** The motion has run to the end (not state: nothing redraws for it). */
    var finished = start >= 1f
        private set
    private var job: Job? = null

    internal fun start(scope: CoroutineScope) {
        if (job != null || finished) return
        // Turned back, only as long as the way it has left to go.
        val ms = if (reversal) (kind.durationMs * (1f - progress.value)).toInt().coerceAtLeast(150) else kind.durationMs
        val spec = tween<Float>(ms, easing = NavTransitions.Emphasized)
        job = scope.launch {
            progress.animateTo(1f, spec)
            finished = true
        }
    }

    internal fun stop() { job?.cancel() }
}

/**
 * The slides of a pane. Its transition specs ask for one per change of screen and its screens'
 * frames follow it. The motion runs in [scope], the pane's, so it isn't cut short by what happens
 * to the screens meanwhile.
 */
class PaneMotion(private val scope: CoroutineScope) {
    var current: Slide? = null
        private set

    /** The slide for a change of screen, as NavDisplay saw it: a [kind] from scene [from] to scene [to]. */
    fun begin(kind: SlideKind, from: Any, to: Any): Slide {
        // Not a change (NavDisplay asks once at the start too).
        if (from == to) return Slide(kind, from, to, start = 1f, reversal = false)
        // NavDisplay asks more than once per change of screen, and not always with the same kind:
        // going back while a screen is still sliding in, it asks for a pop and then for a push.
        // The first one asked decides.
        val gesture = kind == SlideKind.Gesture
        current?.let { if (it.from == from && it.to == to && (it.kind == SlideKind.Gesture) == gesture) return it }
        val now = current?.takeIf { !it.finished && it.kind != SlideKind.Gesture }
        val slide = if (now != null && !gesture && now.from == to) {
            // Back to where the running slide came from (back pressed while a screen slides in):
            // the same motion played backwards from where it is.
            now.stop()
            Slide(
                if (now.kind == SlideKind.Push) SlideKind.Pop else SlideKind.Push,
                from, to, start = 1f - now.progress.value, reversal = true,
            )
        } else {
            // With animations turned off, there's nothing to wait for: the screens are in place.
            Slide(kind, from, to, start = if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f, reversal = false)
        }
        current = slide
        return slide
    }

    /** Starts [slide]'s motion (once). The screen coming into view calls it when it has been drawn. */
    fun start(slide: Slide) = slide.start(scope)
}

val LocalPaneMotion = staticCompositionLocalOf<PaneMotion> { error("PaneMotion not provided") }

/**
 * True while the screen it's read in is sliding, into view or out of it. See [heldWhileSliding].
 */
val LocalSliding = compositionLocalOf { false }

/**
 * [value] as it was when this screen started to slide, for as long as it slides; the latest
 * [value] once it's in place. What a screen has when it first composes is laid out before its
 * slide starts, so it costs the slide nothing. Something that turns up while it slides (a folder's
 * listing, a category's files) would take its frames out of the slide, so it waits until the
 * screen is in place, or gone.
 */
@Composable
fun <T> heldWhileSliding(value: T): T {
    val sliding = LocalSliding.current
    val held = remember(sliding) { value }
    return if (sliding) held else value
}
