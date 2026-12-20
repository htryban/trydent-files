package com.trydent.files.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/** Unfolded with the tabs docked across the top (see WideDock): the screens sit right under the dock. */
val LocalDockOnTop = compositionLocalOf { false }

/**
 * A tab's first screen's bar: Material's large bar (an action row, the big title under it), except
 * under the dock across the top, where that row would only be a gap between the dock and the title:
 * there it is one row, the big title with the actions beside it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabTopBar(
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
    colors: TopAppBarColors,
) {
    if (LocalDockOnTop.current) TopAppBar(
        title = { ProvideTextStyle(MaterialTheme.typography.headlineMedium, title) },
        actions = actions,
        scrollBehavior = scrollBehavior,
        colors = colors,
    ) else LargeTopAppBar(title = title, actions = actions, scrollBehavior = scrollBehavior, colors = colors)
}
