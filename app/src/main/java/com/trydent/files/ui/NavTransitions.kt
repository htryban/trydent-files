package com.trydent.files.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation3.scene.Scene
import androidx.navigationevent.NavigationEvent

/**
 * Screen transitions. A new screen slides in over the current one; going back slides it off and
 * uncovers the previous screen, which drifts in from a little to the side. The back gesture plays
 * the same motion, scrubbed by the finger: linear while dragging, so the page stays under the
 * thumb, then finished from wherever it was let go.
 */
object NavTransitions {
    /** Material 3 "emphasized decelerate". */
    private val Decelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    private const val PUSH_MS = 400
    private const val POP_MS = 350
    private const val PARALLAX = 4 // the uncovered screen starts a quarter of the width off

    val push: AnimatedContentTransitionScope<Scene<Route>>.() -> ContentTransform = {
        ContentTransform(
            targetContentEnter = slideInHorizontally(tween(PUSH_MS, easing = Decelerate)) { it },
            initialContentExit = slideOutHorizontally(tween(PUSH_MS, easing = Decelerate)) { -it / PARALLAX } +
                fadeOut(tween(PUSH_MS), targetAlpha = 0.7f),
        )
    }

    val pop: AnimatedContentTransitionScope<Scene<Route>>.() -> ContentTransform = {
        popTransform(POP_MS, Decelerate, fromRight = false)
    }

    val predictivePop: AnimatedContentTransitionScope<Scene<Route>>.(Int) -> ContentTransform = { edge ->
        popTransform(POP_MS, LinearEasing, fromRight = edge == NavigationEvent.EDGE_RIGHT)
    }

    /** [fromRight]: swiping in from the right edge pushes the page off to the left instead. */
    private fun popTransform(ms: Int, easing: Easing, fromRight: Boolean): ContentTransform {
        val dir = if (fromRight) -1 else 1
        return ContentTransform(
            targetContentEnter = slideInHorizontally(tween(ms, easing = easing)) { -dir * it / PARALLAX } +
                fadeIn(tween(ms, easing = easing), initialAlpha = 0.7f),
            initialContentExit = slideOutHorizontally(tween(ms, easing = easing)) { dir * it },
            // The page going away stays on top while it slides off.
            targetContentZIndex = -1f,
        )
    }
}
