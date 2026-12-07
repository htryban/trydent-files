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

val LocalCornerFabHost = staticCompositionLocalOf<CornerFabHost?> { null }

/** The host for a screen that owns the corner (top of the pane whose edge touches the rail), else null. */
val LocalCornerFab = compositionLocalOf<CornerFabHost?> { null }

/** Gives [content] the corner when [owns]: its pane touches the rail and the screen is on top. */
@Composable
fun CornerFabScope(owns: Boolean, content: @Composable () -> Unit) {
    val host = LocalCornerFabHost.current
    CompositionLocalProvider(LocalCornerFab provides if (owns) host else null, content = content)
}
