package com.trydent.files.core.storage

import androidx.compose.runtime.Immutable
import com.trydent.files.core.vfs.FsLocation
import kotlinx.serialization.Serializable

/** What one pane shows in a saved pair: a place, not a whole back stack. */
@Serializable
sealed interface PanePlace {
    @Serializable data object Home : PanePlace
    @Serializable data class Folder(val location: FsLocation) : PanePlace
    @Serializable data class Builtin(val category: Category) : PanePlace
    @Serializable data class Custom(val id: String) : PanePlace
}

/**
 * Two panes the user saved as one tile on Home. [first] is the pane at the start (left, or top when
 * [stacked]); [split] is the share of the room it gets.
 */
@Immutable
@Serializable
data class PanePair(
    val id: String,
    val name: String,
    val first: PanePlace,
    val second: PanePlace,
    val stacked: Boolean = false,
    val split: Float = 0.5f,
)
