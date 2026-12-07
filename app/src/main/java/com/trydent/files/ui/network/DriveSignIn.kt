package com.trydent.files.ui.network

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import com.trydent.files.core.cloud.drive.DriveAccount
import com.trydent.files.core.cloud.drive.MicrogAuth
import com.trydent.files.core.cloud.drive.PlayServicesBlind
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.launch

/**
 * Signing in to Google Drive: returns a function that starts it. With an email it renews that
 * account the way it was added; with null it adds an account. Google accounts come either from
 * Google Play services or, when it is installed, from microG (which still works when an
 * app-hiding module keeps this app out of Play services' sight); the user picks.
 * [onSignedIn] runs once Drive access is granted.
 */
@Composable
fun rememberDriveSignIn(onSignedIn: (DriveAccount) -> Unit = {}): (email: String?) -> Unit {
    val c = LocalAppContainer.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onSignedIn)
    var choosing by remember { mutableStateOf<List<MicrogAuth.Provider>?>(null) }
    val playBlind by c.drive.playServicesBlind.collectAsStateWithLifecycle()

    suspend fun finish(block: suspend () -> DriveAccount) {
        try {
            val account = block()
            c.ops.message("Connected Google Drive for ${account.email}")
            done(account)
        } catch (e: PlayServicesBlind) {
            c.drive.playServicesBlind.value = true
            val microg = c.drive.microg.providers()
            if (microg.isNotEmpty()) choosing = microg else c.ops.message(e.message ?: "")
        } catch (e: Exception) {
            c.ops.message(e.message ?: "Couldn't connect Google Drive")
        }
    }

    // ---- Google Play services ----
    val playScreen = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        scope.launch {
            if (res.resultCode != Activity.RESULT_OK) c.ops.message("Google Drive sign-in cancelled")
            else finish { c.drive.signedIn(c.drive.auth.finish(res.data)) }
        }
    }

    fun viaPlay(email: String?) {
        scope.launch {
            val r = try {
                c.drive.auth.begin(email)
            } catch (e: Exception) {
                finish { throw e }
                return@launch
            }
            val screen = r.pendingIntent
            if (r.hasResolution() && screen != null) playScreen.launch(IntentSenderRequest.Builder(screen.intentSender).build())
            else finish { c.drive.signedIn(r) }
        }
    }

    // ---- microG ----
    fun viaMicrog(email: String, type: String) {
        val host = activity ?: return
        scope.launch {
            finish {
                val token = c.drive.microg.tokenInteractive(host, Account(email, type))
                c.drive.signedInMicrog(email, type, token)
            }
        }
    }

    val pickAccount = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val name = res.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        val type = res.data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE)
        if (res.resultCode != Activity.RESULT_OK || name == null || type == null) c.ops.message("Google Drive sign-in cancelled")
        else viaMicrog(name, type)
    }

    choosing?.let { providers ->
        AlertDialog(
            onDismissRequest = { choosing = null },
            title = { Text("Sign in to Google Drive") },
            text = {
                Column {
                    Text(
                        "Use the Google account from:",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    GroupCard {
                        providers.forEach { p ->
                            GroupRow(
                                p.label, Icons.Rounded.Hub, Accent.Teal.tone(),
                                subtitle = "microG · works with root apps hidden",
                                onClick = { choosing = null; pickAccount.launch(c.drive.microg.chooseAccount(p.type)) },
                            )
                        }
                        GroupRow(
                            "Google Play services", Icons.Rounded.Shield, Accent.Blue.tone(),
                            subtitle = if (playBlind) "Can't see this app: it's hidden from it" else "Google's own sign-in",
                            onClick = { choosing = null; viaPlay(null) },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { choosing = null }) { Text("Cancel") } },
        )
    }

    return remember {
        { email: String? ->
            val known = email?.let { c.drive.account(it) }
            val type = known?.microgType
            when {
                email != null && type != null -> viaMicrog(email, type)
                email != null -> viaPlay(email)
                else -> {
                    val microg = c.drive.microg.providers()
                    if (microg.isEmpty()) viaPlay(null) else choosing = microg
                }
            }
        }
    }
}
