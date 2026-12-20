package com.trydent.files.ui.autobackup

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.autobackup.BackupPlan
import com.trydent.files.core.autobackup.BackupTemplate
import com.trydent.files.core.autobackup.HeldBack
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.FlowRow
import kotlinx.coroutines.delay
import com.trydent.files.core.autobackup.PlanActivity
import com.trydent.files.core.autobackup.PlanDirection
import com.trydent.files.core.autobackup.PlanStatus
import com.trydent.files.core.util.Format
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.launch

/** Small right-pointing arrow at the end of a row that opens something. */
@Composable
fun BackupChevron() = Icon(
    Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

private fun isMetered(context: Context): Boolean =
    context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true

/** Scheduled backups: one card per plan with its state, and the setup nudges on top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupsScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val plans by c.backups.plans.collectAsStateWithLifecycle()
    val status by c.backups.status.collectAsStateWithLifecycle()
    val env by c.backups.environment.collectAsStateWithLifecycle()
    val is24 = rememberIs24Hour()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var meteredFor by remember { mutableStateOf<BackupPlan?>(null) }

    // Back from a system page (battery optimization, notification settings): read the state again.
    LifecycleResumeEffect(Unit) {
        c.backups.refreshEnvironment()
        onPauseOrDispose { }
    }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Denied twice, Android shows no dialog any more: send the user to the page where it can be turned on.
        if (!granted) context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        c.backups.refreshEnvironment()
    }

    fun runNow(plan: BackupPlan) {
        if (isMetered(context)) meteredFor = plan else { c.backups.runNow(plan.id); nav.push(Route.BackupRunning(plan.id)) }
    }

    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backups") },
                // As the Backups tab's start screen there is nothing to go back to.
                navigationIcon = { if (!nav.atRoot) TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            if (plans.isNotEmpty()) ExtendedFloatingActionButton(
                onClick = { choosing = true },
                icon = { Icon(Icons.Rounded.Add, null) },
                text = { Text("New backup") },
            )
        },
    ) { pad ->
        if (plans.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(pad)) {
                EmptyState(
                    Icons.Rounded.Backup,
                    "No backups yet",
                    "Copy your phone's files to your NAS or a cloud account, on a schedule.",
                    action = { Button(onClick = { choosing = true }) { Text("New backup") } },
                )
            }
        } else {
            val now = System.currentTimeMillis()
            val showSetup = plans.any { it.enabled && it.schedule.kind != com.trydent.files.core.autobackup.ScheduleKind.Manual }
            LazyColumn(
                // Only the top: the list runs on under the floating dock and pads its end instead.
                Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = pad.calculateBottomPadding() + 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showSetup && !env.unrestricted) item(key = "setup-battery") {
                    SetupCard(
                        Icons.Rounded.BatteryChargingFull,
                        "Let backups run on time",
                        "Android can delay or block scheduled backups while battery optimization is on for Trydent Files.",
                        if (env.rootGranted) "Allow with root" else "Allow",
                    ) {
                        if (env.rootGranted) scope.launch {
                            if (c.backups.allowBackgroundWithRoot()) c.ops.done("Allowed")
                            else c.ops.message("Couldn't change the battery setting")
                            c.backups.refreshEnvironment()
                        } else runCatching { context.startActivity(c.backups.allowBackgroundIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { c.ops.message("Couldn't open the battery setting") }
                    }
                }
                if (showSetup && !env.notificationsAllowed && Build.VERSION.SDK_INT >= 33) item(key = "setup-notify") {
                    SetupCard(
                        Icons.Rounded.Notifications,
                        "Turn on notifications",
                        "Trydent Files reports backup problems there.",
                        "Turn on",
                    ) { notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
                items(plans, key = { it.id }) { plan ->
                    PlanCard(
                        plan, status[plan.id] ?: PlanStatus(), now, is24,
                        onOpen = { nav.push(Route.BackupEditor(planId = plan.id)) },
                        onRunNow = { runNow(plan) },
                        onHistory = { nav.push(Route.BackupHistory(plan.id)) },
                        onDetails = { nav.push(Route.BackupRunning(plan.id)) },
                    )
                }
            }
        }
    }

    if (choosing) TemplateSheet(
        swift = env.swiftBackup != null,
        rooted = env.rootGranted,
        onDismiss = { choosing = false },
        onPick = { choosing = false; nav.push(Route.BackupEditor(template = it)) },
    )

    meteredFor?.let { plan ->
        AlertDialog(
            onDismissRequest = { meteredFor = null },
            title = { Text("You're on mobile data") },
            text = { Text("This backup could use a lot of data. Back up now anyway?") },
            confirmButton = { TextButton(onClick = { meteredFor = null; c.backups.runNow(plan.id); nav.push(Route.BackupRunning(plan.id)) }) { Text("Back up now") } },
            dismissButton = { TextButton(onClick = { meteredFor = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SetupCard(icon: ImageVector, title: String, text: String, button: String, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Spacer(Modifier.width(12.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Spacer(Modifier.height(6.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onClick) { Text(button) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlanCard(
    plan: BackupPlan,
    status: PlanStatus,
    now: Long,
    is24: Boolean,
    onOpen: () -> Unit,
    onRunNow: () -> Unit,
    onHistory: () -> Unit,
    /** The live view of this run. */
    onDetails: () -> Unit,
) {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val activity = status.activity
    val busy = activity !is PlanActivity.Idle
    // A job whose time has come but whose conditions don't hold: what it waits for. Read again every
    // 15 s, so "trying again at 9:00" turns into what is missing once 9:00 has passed.
    val held by produceState<HeldBack?>(null, plan, activity) {
        while (true) {
            value = c.backups.heldBack(plan.id)
            delay(15_000)
        }
    }
    val clock by produceState(now) { while (true) { delay(15_000); value = System.currentTimeMillis() } }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(plan.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Switch(checked = plan.enabled, onCheckedChange = { on -> scope.launch { c.backups.save(plan.copy(enabled = on)); if (on) c.ops.maybeAskBattery() } })
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                if (plan.direction == PlanDirection.Download) {
                    Icon(Icons.Rounded.Download, "Download", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    routeText(c, plan),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                scheduleSummary(plan, is24),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
            Spacer(Modifier.height(10.dp))
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (activity) {
                    is PlanActivity.Copying -> {
                        val f = if (activity.bytesTotal > 0) (activity.bytesDone.toFloat() / activity.bytesTotal).coerceIn(0f, 1f)
                        else if (activity.filesTotal > 0) (activity.filesDone.toFloat() / activity.filesTotal).coerceIn(0f, 1f) else 0f
                        LinearWavyProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                        Text(
                            "${count(activity.filesDone)} of ${count(activity.filesTotal)} files · ${Format.size(activity.bytesDone)} of ${Format.size(activity.bytesTotal)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        activity.current?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.StartEllipsis)
                        }
                    }
                    is PlanActivity.Scanning -> {
                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Checking files · ${count(activity.filesSeen)}", style = MaterialTheme.typography.bodySmall)
                    }
                    is PlanActivity.Waiting -> {
                        Text(activity.reason, style = MaterialTheme.typography.bodyMedium)
                        val h = held
                        val next = when {
                            activity.retryAt > clock -> "Trying again ${whenText(activity.retryAt, clock, is24)}"
                            h != null -> if (h.missing.isEmpty()) "Trying again shortly" else waitingForText(h.missing) + " to try again"
                            else -> null
                        }
                        next?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    is PlanActivity.Preparing -> {
                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(activity.what, style = MaterialTheme.typography.bodySmall)
                    }
                    PlanActivity.Idle -> {
                        status.lastRun?.let {
                            Text(
                                lastRunText(it, now, is24),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (status.lastFailed()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                        } ?: Text("Hasn't run yet", style = MaterialTheme.typography.bodyMedium)
                        val h = held
                        if (plan.enabled && h != null) Text(
                            "Due ${whenText(h.due, clock, is24)} · ${waitingForText(h.missing)}",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ) else if (plan.enabled) status.nextRun?.let {
                            Text("Next: ${whenText(it, now, is24)}" + status.skipping?.let { sk -> " · skipping ${whenText(sk, now, is24)}" }.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else Text("Off", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val waiting = activity is PlanActivity.Waiting
            val scheduled = plan.enabled && plan.schedule.kind != com.trydent.files.core.autobackup.ScheduleKind.Manual
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Waiting isn't running: Run now starts it at once, Skip drops this run.
                if (busy && !waiting) {
                    FilledTonalButton(onClick = onDetails) { Text("Details") }
                    OutlinedButton(onClick = { c.backups.cancel(plan.id) }) { Text("Cancel") }
                } else FilledTonalButton(onClick = onRunNow) { Text("Run now") }
                TextButton(onClick = onHistory) { Text("History") }
                if (scheduled) when {
                    waiting || (!busy && held != null) -> TextButton(onClick = { c.backups.skip(plan.id) }) { Text("Skip this run") }
                    status.skipping != null -> TextButton(onClick = { c.backups.unskip(plan.id) }) { Text("Undo skip") }
                    !busy && status.nextRun != null -> TextButton(onClick = { c.backups.skip(plan.id) }) { Text("Skip next") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplateSheet(swift: Boolean, rooted: Boolean, onDismiss: () -> Unit, onPick: (BackupTemplate) -> Unit) {
    AppBottomSheet(onDismissRequest = onDismiss) {
        Text("New backup or download", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            GroupCard {
                GroupRow(
                    "Whole phone", Icons.Rounded.PhoneAndroid, primaryTone(),
                    subtitle = "Everything in internal storage" + if (rooted) ", app files too" else "",
                    onClick = { onPick(BackupTemplate.WholePhone) }, trailing = { BackupChevron() },
                )
                GroupRow(
                    "Photos and videos", Icons.Rounded.CameraAlt, Accent.Green.tone(),
                    subtitle = "Camera, Pictures",
                    onClick = { onPick(BackupTemplate.Photos) }, trailing = { BackupChevron() },
                )
                if (swift) GroupRow(
                    "Swift Backup", Icons.Rounded.Restore, Accent.Orange.tone(),
                    subtitle = "Copy Swift Backup's app backups",
                    onClick = { onPick(BackupTemplate.SwiftBackup) }, trailing = { BackupChevron() },
                )
                if (rooted) GroupRow(
                    "Phone setup", Icons.Rounded.SettingsBackupRestore, Accent.Purple.tone(),
                    subtitle = "Root modules, LSPosed, home screen, settings",
                    onClick = { onPick(BackupTemplate.PhoneSetup) }, trailing = { BackupChevron() },
                )
                GroupRow(
                    "Choose folders", Icons.Rounded.FolderOpen, Accent.Amber.tone(),
                    subtitle = "Pick what to copy yourself",
                    onClick = { onPick(BackupTemplate.Custom) }, trailing = { BackupChevron() },
                )
                GroupRow(
                    "Download to this phone", Icons.Rounded.Download, Accent.Blue.tone(),
                    subtitle = "Copy folders from a NAS or cloud account to the phone",
                    onClick = { onPick(BackupTemplate.Download) }, trailing = { BackupChevron() },
                )
            }
        }
    }
}
