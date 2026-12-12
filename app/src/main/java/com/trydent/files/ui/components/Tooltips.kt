package com.trydent.files.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Says what an icon-only control does: hold it (the system's long-press time) or hover it with a
 * mouse and a small label pops up over it, then fades after a moment. The hold that shows the
 * label doesn't also press the control. A null [text] leaves the control as it is.
 *
 * [modifier] goes on an outer box, so a weight or an align from the surrounding row or column
 * still reaches it; size the control itself inside [content].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tip(text: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier, propagateMinConstraints = true) {
        // Composed the same way with or without text, so the control keeps its state if the text goes.
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(text.orEmpty()) } },
            state = rememberTooltipState(),
            enableUserInput = text != null,
            content = content,
        )
    }
}

/** An [IconButton] showing [icon], named by [label] both in its [Tip] and to screen readers. */
@Composable
fun TipIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
) {
    Tip(label, modifier) {
        IconButton(onClick = onClick, enabled = enabled, colors = colors) {
            if (tint == Color.Unspecified) Icon(icon, label) else Icon(icon, label, tint = tint)
        }
    }
}
