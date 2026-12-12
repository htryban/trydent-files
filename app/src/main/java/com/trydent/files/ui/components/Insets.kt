package com.trydent.files.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt

/**
 * Pads the bottom by however much of the keyboard covers this, and no more: a bottom bar or the
 * system's navigation may already sit under it, and plain imePadding would count those twice.
 */
fun Modifier.aboveKeyboard(): Modifier = composed {
    val density = LocalDensity.current
    val ime = WindowInsets.ime.getBottom(density)
    var below by remember { mutableIntStateOf(0) }
    val pad = with(density) { (ime - below).coerceAtLeast(0).toDp() }
    onGloballyPositioned { coords ->
        below = (coords.findRootCoordinates().size.height - coords.boundsInRoot().bottom).roundToInt()
    }.padding(bottom = pad)
}
