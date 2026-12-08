package com.trydent.files.ui.network

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.cloud.oauth.CloudAccount
import com.trydent.files.core.cloud.oauth.CloudKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Starts Dropbox / OneDrive sign-in, and edits the app key / client id the user pasted. */
class CloudSignIn(val start: (CloudKind) -> Unit, val editKey: (CloudKind) -> Unit)

/**
 * Sign-in for the OAuth clouds. [CloudSignIn.start] opens the browser (or, while the provider
 * has no client id yet, asks for it first, with the setup steps). [onSignedIn] runs once connected.
 */
@Composable
fun rememberCloudSignIn(onSignedIn: (CloudKind, CloudAccount) -> Unit = { _, _ -> }): CloudSignIn {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onSignedIn)
    /** The provider whose key dialog is open, and whether saving also signs in. */
    var asking by remember { mutableStateOf<Pair<CloudKind, Boolean>?>(null) }
    val stored by c.cloudKeys.stored.collectAsStateWithLifecycle()

    fun run(kind: CloudKind) {
        scope.launch {
            try {
                val tokens = c.oauth.signIn(kind)
                val account = c.accounts(kind).signedIn(tokens)
                c.ops.done("Connected")
                done(kind, account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                c.ops.message(e.message ?: "Couldn't connect ${kind.label}")
            }
        }
    }

    asking?.let { (kind, thenSignIn) ->
        var text by remember(kind) { mutableStateOf(stored[kind].orEmpty()) }
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text("${kind.label} needs an ${kind.keyName}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Register this app once on ${kind.label}'s site:", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    kind.setupSteps.forEachIndexed { i, step ->
                        Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(4.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.trim() }, singleLine = true,
                        label = { Text(kind.keyName.replaceFirstChar { it.uppercase() }) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    asking = null
                    scope.launch {
                        c.cloudKeys.set(kind, text)
                        if (thenSignIn) run(kind)
                    }
                }) { Text(if (thenSignIn) "Save and sign in" else "Save") }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel") } },
        )
    }

    return remember {
        CloudSignIn(
            start = { kind ->
                scope.launch { if (c.cloudKeys.clientId(kind).isBlank()) asking = kind to true else run(kind) }
            },
            editKey = { kind -> asking = kind to false },
        )
    }
}

/** Row icon and tone of a provider. */
fun CloudKind.icon() = when (this) {
    CloudKind.Dropbox -> Icons.Rounded.CloudQueue
    CloudKind.OneDrive -> Icons.Rounded.CloudSync
}

fun CloudKind.accent() = when (this) {
    CloudKind.Dropbox -> com.trydent.files.ui.theme.Accent.Pink
    CloudKind.OneDrive -> com.trydent.files.ui.theme.Accent.Green
}
