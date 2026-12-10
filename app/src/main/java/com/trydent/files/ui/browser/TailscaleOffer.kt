package com.trydent.files.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.trydent.files.core.net.NetProblem
import com.trydent.files.core.net.NetRoutes
import com.trydent.files.core.net.Tailscale
import com.trydent.files.core.net.Unreachable
import com.trydent.files.AppContainer
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.components.tone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The "Connect to Tailscale?" step when a network location can't be reached. Tailscale only starts after
 * a tap on Connect: this class never starts it on its own.
 */
class TailscaleOffer(
    private val c: AppContainer,
    private val scope: CoroutineScope,
    private val reload: () -> Unit,
) {
    enum class Step { None, Ask, Offer, Connecting, Failed }

    private val _step = MutableStateFlow(Step.None)
    val step: StateFlow<Step> = _step
    private var connId: String? = null

    /** The name of the connection the offer is about. */
    val name: String get() = connId?.let { c.network.find(it)?.name } ?: "this server"

    /** A listing failed with [e]: offer Tailscale when it could help. */
    fun onError(e: NetProblem) {
        if (_step.value == Step.Connecting) return
        val conn = c.network.find(e.connId)
        val cantReach = e is Unreachable || e.message?.startsWith("Can't reach") == true
        val state = Tailscale.state.value
        val could = conn != null && cantReach && state != Tailscale.State.NotInstalled && state != Tailscale.State.On &&
            (conn.altHost.isNotBlank() || NetRoutes.isPrivateHost(conn.host))
        connId = e.connId
        _step.value = when {
            !could -> Step.None
            e.connId in declined -> Step.Offer
            else -> Step.Ask
        }
    }

    fun onLoaded() { _step.value = Step.None }

    /** "Not now": no more automatic prompts for this connection in this app session. */
    fun decline() {
        connId?.let { declined += it }
        _step.value = Step.Offer
    }

    fun connect() {
        val id = connId ?: return
        _step.value = Step.Connecting
        Tailscale.connect()
        scope.launch {
            val up = Tailscale.awaitOn(20_000)
            NetRoutes.forget(id)
            if (up) { _step.value = Step.None; reload() } else _step.value = Step.Failed
        }
    }

    private companion object {
        val declined = HashSet<String>()
    }
}

/** The question, shown over the error. */
@Composable
fun TailscaleAskDialog(offer: TailscaleOffer) {
    AlertDialog(
        onDismissRequest = offer::decline,
        title = { Text("Can't reach ${offer.name}") },
        text = { Text("Connect to Tailscale and try again?") },
        confirmButton = { TextButton(onClick = offer::connect) { Text("Connect") } },
        dismissButton = { TextButton(onClick = offer::decline) { Text("Not now") } },
    )
}

/** Shown in place of the error while Tailscale comes up, and when it didn't. */
@Composable
fun TailscaleProgress(offer: TailscaleOffer, failed: Boolean) {
    val context = LocalContext.current
    if (!failed) EmptyState(icon = Icons.Rounded.VpnKey, title = "Connecting to Tailscale…", tone = Accent.Teal.tone()) {
        CircularProgressIndicator()
    } else EmptyState(
        icon = Icons.Rounded.VpnKey,
        title = "Tailscale didn't connect",
        message = "It may need you to sign in.",
        tone = Accent.Red.tone(),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = offer::connect) { Text("Try again") }
            Button(onClick = { Tailscale.openApp(context) }) { Text("Open Tailscale") }
        }
    }
}
