package com.trydent.files.ui.livelog

import kotlinx.coroutines.flow.MutableStateFlow

/** The live logs notification was tapped: MainActivity sets it, AppRoot opens the screen and clears it. */
object LiveLogDeepLink {
    val open = MutableStateFlow(false)
}
