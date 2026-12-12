package com.trydent.files.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.findViewTreeNavigationEventDispatcherOwner
import kotlinx.coroutines.launch

/**
 * [ModalBottomSheet] that Back closes wherever it's shown. A sheet is a window of its own, but
 * its content inherits the back dispatcher of the pane that opened it (each pane provides one,
 * so only the active pane takes Back), and the sheet's built-in Back listens there instead of
 * on its own window. Here the content gets the sheet window's dispatcher, and Back hides the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState) {
        val column = this
        val own = LocalView.current.findViewTreeNavigationEventDispatcherOwner()
        if (own == null) {
            content()
        } else {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides own) {
                BackHandler {
                    scope.launch { sheetState.hide() }.invokeOnCompletion { if (!sheetState.isVisible) onDismissRequest() }
                }
                column.content()
            }
        }
    }
}
