package com.trydent.files.ui.browser

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

private val quickExtensions = listOf("txt", "md", "json", "csv", "sh", "py", "html", "xml", "yaml")

/** The extension picked last (or typed last), for the next new file. Lives as long as the process. */
private var lastExtension = "txt"

/** Asks for a new file's name, with the common extensions a tap away. Any extension can be typed. */
@Composable
fun NewFileDialog(
    taken: (String) -> Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    val initial = if (lastExtension.isEmpty()) "Untitled" else "Untitled.$lastExtension"
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, "Untitled".length))) }
    val focus = remember { FocusRequester() }
    val name = value.text.trim()
    val exists = taken(name)
    val valid = name.isNotEmpty() && '/' !in name && name != "." && name != ".." && !exists
    val dot = name.lastIndexOf('.')
    val ext = if (dot > 0 && dot < name.length - 1) name.substring(dot + 1).lowercase() else ""
    fun create() {
        if (ext.isNotEmpty() || '.' !in name) lastExtension = ext
        onCreate(name)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun withExtension(new: String) {
        val text = value.text
        val d = text.lastIndexOf('.')
        val stem = if (d > 0) text.substring(0, d) else text.trimEnd('.')
        val result = if (new.isEmpty()) stem else "$stem.$new"
        value = TextFieldValue(result, TextRange(0, stem.length))
        lastExtension = new
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New file") },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text("Name") },
                    isError = name.isNotEmpty() && !valid,
                    supportingText = if (exists) ({ Text("Already exists") }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) create() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Row(
                    Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    quickExtensions.forEach { e ->
                        FilterChip(selected = ext == e, onClick = { withExtension(e) }, label = { Text(e) })
                    }
                    FilterChip(selected = ext.isEmpty(), onClick = { withExtension("") }, label = { Text("None") })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = ::create) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
