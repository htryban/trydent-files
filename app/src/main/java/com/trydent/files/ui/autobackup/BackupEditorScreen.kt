package com.trydent.files.ui.autobackup

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.autobackup.BackupPlan
import com.trydent.files.core.autobackup.BackupTemplate
import com.trydent.files.core.autobackup.NetworkRule
import com.trydent.files.core.autobackup.PlanDirection
import com.trydent.files.core.autobackup.RemovedFiles
import com.trydent.files.core.autobackup.ScheduleKind
import com.trydent.files.core.autobackup.nextAfter
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.components.FolderPickerDialog
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.displayPath
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

private val json = Json { ignoreUnknownKeys = true }
private const val SWIFT_PACKAGE = "org.swiftapps.swiftbackup"

/** Quick-add folders: label and the path under internal storage (the first that exists is used). */
private val quickFolders = listOf(
    "Camera" to listOf("DCIM/Camera", "DCIM"),
    "Pictures" to listOf("Pictures"),
    "Screenshots" to listOf("Pictures/Screenshots", "DCIM/Screenshots"),
    "Download" to listOf("Download"),
    "Documents" to listOf("Documents"),
    "Music" to listOf("Music"),
    "Movies" to listOf("Movies"),
    "Recordings" to listOf("Recordings", "Music/Recordings"),
)

private fun covers(a: FsLocation, b: FsLocation) =
    a.fsId == b.fsId && (a.path == b.path || b.path.startsWith(a.path.trimEnd('/') + "/"))

/** Creates or edits one backup. Works on a draft that survives rotation; Save writes it. */
@Composable
fun BackupEditorScreen(planId: String?, template: BackupTemplate?) {
    val c = LocalAppContainer.current
    val plans by c.backups.plans.collectAsStateWithLifecycle()
    val existing = planId?.let { id -> plans.firstOrNull { it.id == id } }
    // The plans may still be loading: nothing to edit until this one shows up.
    if (planId != null && existing == null) { Spacer(Modifier.fillMaxSize()); return }
    BackupEditorContent(planId, template, existing)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BackupEditorContent(planId: String?, template: BackupTemplate?, existing: BackupPlan?) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val is24 = rememberIs24Hour()
    val env by c.backups.environment.collectAsStateWithLifecycle()

    // Both as text so they survive rotation and folding; the draft is compared with how it started.
    val original by rememberSaveable {
        mutableStateOf(json.encodeToString(BackupPlan.serializer(), existing ?: c.backups.newPlan(template ?: BackupTemplate.Custom)))
    }
    var draftText by rememberSaveable { mutableStateOf(original) }
    val draft = remember(draftText) { json.decodeFromString(BackupPlan.serializer(), draftText) }
    // Reads the current text, not [draft]: Compose may keep an older click handler around (function
    // references compare equal), and building on the draft it saw would undo later changes.
    fun update(f: (BackupPlan) -> BackupPlan) {
        draftText = json.encodeToString(BackupPlan.serializer(), f(json.decodeFromString(BackupPlan.serializer(), draftText)))
    }
    val dirty = draftText != original
    val isNew = planId == null

    var discarding by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var pickingFolders by rememberSaveable { mutableStateOf(false) }
    var pickingExcluded by rememberSaveable { mutableStateOf(false) }
    // A folder (or left-out folder) being changed in place: its index, -1 when none.
    var editingFolder by rememberSaveable { mutableStateOf(-1) }
    var editingExcluded by rememberSaveable { mutableStateOf(-1) }
    var pickingDestination by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var addingWifi by rememberSaveable { mutableStateOf(false) }
    val leave: () -> Unit = { if (dirty) discarding = true else nav.back() }
    BackHandler(onBack = leave)

    val volumes by produceState<List<Volume>>(emptyList()) { value = c.storage.volumes() }
    val primary = c.storage.primaryPath
    val src = draft.sources
    val swiftFolder = env.swiftBackup?.folder
    val download = draft.direction == PlanDirection.Download
    val inSwift = !download && src.folders.any { f ->
        (swiftFolder != null && (covers(swiftFolder, f) || covers(f, swiftFolder))) || f.path.contains("/SwiftBackup")
    }
    val canSave = (src.wholeDevice || src.folders.isNotEmpty() || src.setup.isNotEmpty()) && draft.destination != null &&
        (!download || downloadProblem(draft, volumes, primary) == null)
    val now = System.currentTimeMillis()

    // Common folders that exist on this phone.
    val quick by produceState<List<Pair<String, FsLocation>>>(emptyList(), primary, swiftFolder) {
        value = withContext(Dispatchers.IO) {
            val found = quickFolders.mapNotNull { (label, paths) ->
                paths.firstOrNull { File(primary, it).isDirectory }?.let { label to FsLocation(LocalFileSystem.ID, "$primary/$it") }
            }
            found.distinctBy { it.second } + listOfNotNull(swiftFolder?.let { "Swift Backup" to it })
        }
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) (if (download) "New download" else "New backup") else draft.name.ifBlank { if (download) "Download" else "Backup" }, maxLines = 1) },
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = leave) },
                actions = {
                    TextButton(
                        enabled = canSave,
                        onClick = {
                            val toSave = draft.copy(name = draft.name.trim().ifEmpty { sourceSummary(c, draft) })
                            scope.launch { c.backups.save(toSave); if (toSave.enabled) c.ops.maybeAskBattery(); nav.back() }
                        },
                    ) { Text("Save") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
        ) {
            // 1. Name
            OutlinedTextField(
                value = draft.name, onValueChange = { v -> update { it.copy(name = v) } },
                label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )

            if (download) DownloadSections(draft, volumes, ::update) else {
            // 2. What to back up
            SectionHeader("What to back up")
            GroupCard {
                SwitchRow(
                    "Whole phone", Icons.Rounded.PhoneAndroid, primaryTone(),
                    checked = src.wholeDevice, subtitle = "Everything in internal storage",
                    onChange = { on -> update { it.copy(sources = it.sources.copy(wholeDevice = on)) } },
                )
                if (src.wholeDevice) SwitchRow(
                    "App files", Icons.Rounded.Lock, Accent.Purple.tone(),
                    checked = src.appFolders && env.rootGranted, enabled = env.rootGranted,
                    subtitle = if (env.rootGranted) "Android/data and Android/obb" else "Needs root",
                    onChange = { on -> update { it.copy(sources = it.sources.copy(appFolders = on)) } },
                )
            }
            if (!src.wholeDevice) {
                Spacer(Modifier.height(12.dp))
                GroupCard {
                    src.folders.forEachIndexed { i, f ->
                        GroupRow(
                            f.name, Icons.Rounded.Folder, primaryTone(), subtitle = f.displayPath(volumes),
                            onClick = { editingFolder = i },
                            trailing = {
                                IconButton(onClick = { update { it.copy(sources = it.sources.copy(folders = it.sources.folders - f)) } }) {
                                    Icon(Icons.Rounded.Close, "Remove ${f.name}")
                                }
                            },
                        )
                    }
                    GroupRow("Add folders", Icons.Rounded.CreateNewFolder, Accent.Green.tone(), onClick = { pickingFolders = true })
                }
                val offered = quick.filter { (_, loc) -> src.folders.none { covers(it, loc) } }
                if (offered.isNotEmpty()) FlowRow(
                    Modifier.padding(top = 12.dp, start = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    offered.forEach { (label, loc) ->
                        AssistChip(
                            onClick = { update { it.copy(sources = it.sources.copy(folders = it.sources.folders + loc)) } },
                            label = { Text(label) },
                            leadingIcon = { Icon(Icons.Rounded.Add, null) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Leave out", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            GroupCard {
                src.excluded.forEachIndexed { i, f ->
                    GroupRow(
                        f.name, Icons.Rounded.FolderOff, Accent.Red.tone(), subtitle = f.displayPath(volumes),
                        onClick = { editingExcluded = i },
                        trailing = {
                            IconButton(onClick = { update { it.copy(sources = it.sources.copy(excluded = it.sources.excluded - f)) } }) {
                                Icon(Icons.Rounded.Close, "Remove ${f.name}")
                            }
                        },
                    )
                }
                GroupRow("Add", Icons.Rounded.Add, Accent.Slate.tone(), subtitle = "Folders to skip", onClick = { pickingExcluded = true })
                SwitchRow(
                    "Skip caches and thumbnails", Icons.Rounded.CleaningServices, Accent.Teal.tone(),
                    checked = src.skipJunk, onChange = { on -> update { it.copy(sources = it.sources.copy(skipJunk = on)) } },
                )
            }

            if (draft.direction == PlanDirection.Upload) {
                SetupSection(
                    draft, env,
                    update = { f -> update { it.copy(sources = it.sources.f()) } },
                    onStartSwift = { nav.push(Route.BackupEditor(template = BackupTemplate.SwiftBackup)) },
                )
            }

            // 3. Back up to
            SectionHeader("Back up to")
            GroupCard {
                GroupRow(
                    draft.destination?.let { destinationText(c, draft) } ?: "Choose where", Icons.Rounded.Storage, Accent.Blue.tone(),
                    subtitle = if (draft.destination == null) "A NAS, a cloud account or another storage" else null,
                    onClick = { pickingDestination = true },
                )
            }
            val dest = draft.destination
            val first = if (src.wholeDevice) FsLocation(LocalFileSystem.ID, primary) else src.folders.firstOrNull()
            if (dest != null && first != null) {
                val rel = if (src.wholeDevice) c.backups.destinationPathFor(first) else remember(draft) { c.backups.folderLayout(draft) }.first()
                val name = if (src.wholeDevice) "Whole phone" else first.name
                val base = destinationText(c, draft)
                val text = when {
                    src.wholeDevice -> "$name goes to " + (dest.path.trim('/').takeIf { it.isNotEmpty() }?.let { "$it/" }.orEmpty() + rel).trimStart('/')
                    rel.isEmpty() -> "What's in $name goes straight into $base"
                    src.folders.size == 1 -> "$name goes to $base › $rel"
                    else -> "Each folder goes to a folder of its own in $base, like $rel"
                }
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, top = 8.dp),
                )
            }

            }

            // 4. When
            SectionHeader("When")
            val sched = draft.schedule
            val kinds = listOf(ScheduleKind.Manual to "Manual", ScheduleKind.Daily to "Daily", ScheduleKind.Weekly to "Weekly", ScheduleKind.Hours to "Hours")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                kinds.forEachIndexed { i, (kind, label) ->
                    SegmentedButton(
                        selected = sched.kind == kind,
                        onClick = { update { it.copy(schedule = it.schedule.copy(kind = kind)) } },
                        shape = SegmentedButtonDefaults.itemShape(i, kinds.size),
                    ) { Text(label, maxLines = 1) }
                }
            }
            if (sched.kind != ScheduleKind.Manual) {
                Spacer(Modifier.height(12.dp))
                GroupCard {
                    GroupRow(
                        if (sched.kind == ScheduleKind.Hours) "Starting at" else "Time", Icons.Rounded.Schedule, Accent.Orange.tone(),
                        subtitle = clockText(sched.minuteOfDay, is24), onClick = { pickingTime = true },
                    )
                    if (sched.kind == ScheduleKind.Weekly) Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp)) {
                        FlowRow(
                            Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            (1..7).forEach { d ->
                                val on = d in sched.days
                                FilterChip(
                                    selected = on,
                                    // A weekly backup needs at least one day.
                                    onClick = { if (!(on && sched.days.size == 1)) update { it.copy(schedule = it.schedule.copy(days = if (on) it.schedule.days - d else it.schedule.days + d)) } },
                                    label = { Text(dayName(d)) },
                                )
                            }
                        }
                    }
                    if (sched.kind == ScheduleKind.Hours) Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("Every", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1, 2, 3, 4, 6, 8, 12).forEach { h ->
                                    FilterChip(
                                        selected = sched.everyHours == h,
                                        onClick = { update { it.copy(schedule = it.schedule.copy(everyHours = h)) } },
                                        label = { Text(if (h == 1) "1 hour" else "$h hours") },
                                    )
                                }
                            }
                        }
                    }
                    SwitchRow(
                        "Run as soon as it can", Icons.Rounded.Sync, Accent.Teal.tone(),
                        checked = sched.catchUp,
                        subtitle = if (sched.catchUp) "If it can't start on time, it starts when the conditions are met" else "Skip it until the next time",
                        onChange = { on -> update { it.copy(schedule = it.schedule.copy(catchUp = on)) } },
                    )
                }
            }
            sched.nextAfter(now)?.let {
                Text("Next: " + whenText(it, now, is24), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, top = 8.dp))
            }

            // 5. Only when
            SectionHeader("Only when")
            val cond = draft.conditions
            GroupCard {
                SwitchRow("Charging", Icons.Rounded.BatteryChargingFull, Accent.Green.tone(), cond.charging,
                    { on -> update { it.copy(conditions = it.conditions.copy(charging = on)) } })
                SwitchRow("Battery isn't low", Icons.Rounded.BatteryAlert, Accent.Amber.tone(), cond.batteryNotLow,
                    { on -> update { it.copy(conditions = it.conditions.copy(batteryNotLow = on)) } })
                SwitchRow("Phone not in use", Icons.Rounded.Bedtime, Accent.Purple.tone(), cond.idle,
                    { on -> update { it.copy(conditions = it.conditions.copy(idle = on)) } })
            }
            Spacer(Modifier.height(12.dp))
            GroupCard {
                RadioRow("Any network", Icons.Rounded.SignalCellularAlt, Accent.Red.tone(), cond.network == NetworkRule.Any,
                    { update { it.copy(conditions = it.conditions.copy(network = NetworkRule.Any)) } }, subtitle = "Uses mobile data")
                RadioRow("Wi-Fi", Icons.Rounded.Wifi, Accent.Blue.tone(), cond.network == NetworkRule.Unmetered,
                    { update { it.copy(conditions = it.conditions.copy(network = NetworkRule.Unmetered)) } })
                RadioRow("Home Wi-Fi only", Icons.Rounded.Home, Accent.Teal.tone(), cond.network == NetworkRule.HomeWifi,
                    { update { it.copy(conditions = it.conditions.copy(network = NetworkRule.HomeWifi)) } })
            }
            if (cond.network == NetworkRule.HomeWifi) {
                FlowRow(Modifier.padding(top = 12.dp, start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    cond.homeWifi.forEach { name ->
                        InputChip(
                            selected = false,
                            onClick = { update { it.copy(conditions = it.conditions.copy(homeWifi = it.conditions.homeWifi - name)) } },
                            label = { Text(name) },
                            trailingIcon = { Icon(Icons.Rounded.Close, "Remove $name") },
                        )
                    }
                    AssistChip(onClick = { addingWifi = true }, label = { Text("Add a network") }, leadingIcon = { Icon(Icons.Rounded.Add, null) })
                }
                if (cond.homeWifi.isEmpty()) Text(
                    "Add at least one network, or this backup never runs.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 8.dp, top = 8.dp),
                )
            }

            // 6. Options
            SectionHeader("Options")
            val opt = draft.options
            if (download) DownloadRemovedOptions(draft, volumes, primary, ::update) else {
                // Freeing up space deletes from the phone, so it is only offered for picked folders, never the whole phone.
                val canFree = !src.wholeDevice && src.folders.isNotEmpty()
                if (canFree) {
                    FreeUpOptions(opt.keepOnPhoneDays) { days ->
                        // The backup has to keep what the phone lets go: never a mirror while freeing up.
                        update { it.copy(options = it.options.copy(keepOnPhoneDays = days, removed = if (days > 0) RemovedFiles.Keep else it.options.removed)) }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (!(canFree && opt.keepOnPhoneDays > 0)) GroupCard {
                    RadioRow("Keep files deleted from the phone", Icons.Rounded.Restore, Accent.Green.tone(), opt.removed == RemovedFiles.Keep,
                        { update { it.copy(options = it.options.copy(removed = RemovedFiles.Keep)) } })
                    RadioRow("Delete them from the backup too", Icons.Rounded.DeleteSweep, Accent.Red.tone(), opt.removed == RemovedFiles.Remove,
                        { update { it.copy(options = it.options.copy(removed = RemovedFiles.Remove)) } },
                        subtitle = "Mirrors the phone. A file deleted by mistake goes from both.")
                }
            }
            Spacer(Modifier.height(12.dp))
            GroupCard {
                if (inSwift) SwitchRow("Wait for Swift Backup to finish", Icons.Rounded.Sync, Accent.Orange.tone(), opt.waitForSwiftBackup,
                    { on -> update { it.copy(options = it.options.copy(waitForSwiftBackup = on)) } })
                SwitchRow(if (download) "Notify when it's done" else "Notify when a backup finishes", Icons.Rounded.Notifications, Accent.Blue.tone(), opt.notifyDone,
                    { on -> update { it.copy(options = it.options.copy(notifyDone = on)) } }, subtitle = "Problems are always reported")
            }

            // 7. Swift Backup
            if (inSwift) {
                Spacer(Modifier.height(16.dp))
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Swift Backup can't be started by other apps. Turn on a schedule in Swift Backup that runs before this one " +
                                "(for example 3:00 for a 4:00 backup), and this copies its newest backups to ${draft.destination?.let { destinationText(c, draft) } ?: "the destination"}.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = {
                            val launch = context.packageManager.getLaunchIntentForPackage(SWIFT_PACKAGE)
                            if (launch != null) context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            else c.ops.message("Swift Backup isn't installed")
                        }) { Text("Open Swift Backup") }
                    }
                }
            }

            // Actions on a saved backup
            if (existing != null) {
                Spacer(Modifier.height(24.dp))
                GroupCard {
                    GroupRow("Run now", Icons.Rounded.PlayArrow, Accent.Green.tone(), onClick = {
                        if (dirty) c.ops.message("Save your changes first") else { c.backups.runNow(existing.id); nav.push(Route.BackupRunning(existing.id)) }
                    })
                    GroupRow("History", Icons.Rounded.History, Accent.Slate.tone(), onClick = { nav.push(Route.BackupHistory(existing.id)) })
                    GroupRow(if (download) "Delete download" else "Delete backup", Icons.Rounded.Delete, Accent.Red.tone(), onClick = { deleting = true })
                }
            }
        }
    }

    if (pickingFolders) FolderPickerDialog(
        initial = src.folders,
        onDismiss = { pickingFolders = false },
        onDone = { picked -> pickingFolders = false; update { it.copy(sources = it.sources.copy(folders = picked)) } },
    )
    // Tapping a folder opens the picker inside it, with it picked: Done keeps it, or pick another (a subfolder) instead.
    src.folders.getOrNull(editingFolder)?.let { f ->
        FolderPickerDialog(
            initial = listOf(f), single = true, start = f,
            onDismiss = { editingFolder = -1 },
            onDone = { picked ->
                val i = editingFolder
                editingFolder = -1
                val new = picked.singleOrNull() ?: return@FolderPickerDialog
                update { d ->
                    val list = d.sources.folders.toMutableList()
                    if (i in list.indices) list[i] = new
                    d.copy(sources = d.sources.copy(folders = list.distinct()))
                }
            },
        )
    }
    src.excluded.getOrNull(editingExcluded)?.let { f ->
        FolderPickerDialog(
            initial = listOf(f), single = true, start = f,
            onDismiss = { editingExcluded = -1 },
            onDone = { picked ->
                val i = editingExcluded
                editingExcluded = -1
                val new = picked.singleOrNull() ?: return@FolderPickerDialog
                update { d ->
                    val list = d.sources.excluded.toMutableList()
                    if (i in list.indices) list[i] = new
                    d.copy(sources = d.sources.copy(excluded = list.distinct()))
                }
            },
        )
    }
    if (pickingExcluded) FolderPickerDialog(
        initial = src.excluded,
        start = if (src.wholeDevice) null else src.folders.firstOrNull(),
        onDismiss = { pickingExcluded = false },
        onDone = { picked -> pickingExcluded = false; update { it.copy(sources = it.sources.copy(excluded = picked)) } },
    )
    if (pickingDestination) DestinationPicker(
        current = draft.destination,
        onDismiss = { pickingDestination = false },
        onPicked = { loc -> pickingDestination = false; update { it.copy(destination = loc) } },
    )
    if (pickingTime) TimeDialog(
        minuteOfDay = draft.schedule.minuteOfDay, is24 = is24,
        onDismiss = { pickingTime = false },
        onPicked = { m -> pickingTime = false; update { it.copy(schedule = it.schedule.copy(minuteOfDay = m)) } },
    )
    if (addingWifi) AddWifiDialog(
        have = draft.conditions.homeWifi,
        onDismiss = { addingWifi = false },
        onAdd = { name -> addingWifi = false; update { it.copy(conditions = it.conditions.copy(homeWifi = (it.conditions.homeWifi + name).distinct())) } },
    )
    if (discarding) AlertDialog(
        onDismissRequest = { discarding = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = { discarding = false; nav.back() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { discarding = false }) { Text("Keep editing") } },
    )
    if (deleting && existing != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(if (download) "Delete this download?" else "Delete this backup?") },
        text = {
            Text(
                if (download) "The files already downloaded stay on the phone."
                else "The files already backed up stay on ${c.fileSystems.find(existing.destination?.fsId ?: "")?.label ?: "the destination"}.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                scope.launch { c.backups.delete(existing.id); c.ops.done("Backup deleted") }
                nav.back()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
}
