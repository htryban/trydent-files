package com.trydent.files.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Where a screen can hand its floating button to the window's bottom corner, over the navigation
 * rail (the screens are clipped, so they can't reach it). NavFrame draws whatever is registered.
 */
class CornerFabHost {
    private var owner by mutableStateOf<Any?>(null)
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
        private set

    fun register(key: Any, content: @Composable () -> Unit) { owner = key; this.content = content }
    fun unregister(key: Any) { if (owner == key) { owner = null; content = null } }
}

/** A snackbar is on screen at the bottom, so the browser's floating button lifts above it. */
val LocalSnackbarShowing = compositionLocalOf { false }

val LocalCornerFabHost = staticCompositionLocalOf<CornerFabHost?> { null }

/** The host for a screen that owns the corner (top of the active pane, on a rail), else null. */
val LocalCornerFab = compositionLocalOf<CornerFabHost?> { null }

/**
 * True for a screen that shares the corner's one button with others (the Browse panes) but doesn't own it
 * now: it shows no button of its own, so there is only ever one, and it acts on the active pane.
 */
val LocalFabElsewhere = compositionLocalOf { false }

/**
 * Gives [content] the corner when [owns]: its pane is the active one and the screen is on top. With
 * [shared], a screen that doesn't own it shows no button at all (rather than one of its own in its pane).
 */
@Composable
fun CornerFabScope(owns: Boolean, shared: Boolean = false, content: @Composable () -> Unit) {
    val host = LocalCornerFabHost.current
    CompositionLocalProvider(
        LocalCornerFab provides if (owns) host else null,
        LocalFabElsewhere provides (shared && host != null && !owns),
        content = content,
    )
}
