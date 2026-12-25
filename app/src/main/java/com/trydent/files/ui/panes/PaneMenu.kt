package com.trydent.files.ui.panes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalFloatingToolbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.foundation.text.KeyboardActions
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.core.storage.PanePair
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent

/**
 * The little toolbar over the divider between two panes: swap them, change the split's direction,
 * save the pair to Home. Without [onDirection] the direction is fixed. [stacked]: the divider is horizontal, so the bar lies along it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PaneMenu(
    stacked: Boolean,
    onSwap: () -> Unit,
    onDirection: (() -> Unit)?,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val swap = if (stacked) "Swap top and bottom" else "Swap sides"
    val swapIcon = if (stacked) Icons.Rounded.SwapVert else Icons.Rounded.SwapHoriz
    val direction = if (stacked) "Side by side" else "Top and bottom"
    val directionIcon = if (stacked) Icons.Rounded.VerticalSplit else Icons.Rounded.ViewAgenda
    if (stacked) {
        HorizontalFloatingToolbar(expanded = true, modifier = modifier) {
            TipIconButton(swapIcon, swap, onSwap)
            onDirection?.let { TipIconButton(directionIcon, direction, it) }
            TipIconButton(Icons.Rounded.AddToHomeScreen, "Save pair to Home", onSave)
        }
    } else {
        VerticalFloatingToolbar(expanded = true, modifier = modifier) {
            TipIconButton(swapIcon, swap, onSwap)
            onDirection?.let { TipIconButton(directionIcon, direction, it) }
            TipIconButton(Icons.Rounded.AddToHomeScreen, "Save pair to Home", onSave)
        }
    }
}

/** Asks for a pair's name: when saving one, and when renaming one on Home. */
@Composable
fun PairNameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val ok = name.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Name") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ok) onConfirm(name.trim()) }),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name.trim()) }, enabled = ok) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The icon of a pair's Home tile: the two places' icons, side by side or one above the other like the panes. */
@Composable
fun PairIcon(pair: PanePair, custom: List<CustomCategory>, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val tone = Accent.Teal.tone()
    val inner = size * 0.36f
    val icons = @Composable {
        Icon(pair.first.icon(custom), null, Modifier.size(inner), tint = tone.content)
        Icon(pair.second.icon(custom), null, Modifier.size(inner), tint = tone.content)
    }
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.34f)).background(tone.container),
        contentAlignment = Alignment.Center,
    ) {
        if (pair.stacked) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(size * 0.06f)) { icons() }
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(size * 0.06f)) { icons() }
    }
}
