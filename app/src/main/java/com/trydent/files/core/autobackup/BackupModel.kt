package com.trydent.files.core.autobackup

import androidx.compose.runtime.Immutable
import com.trydent.files.core.vfs.FsLocation
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/*
 * Scheduled backups: copy files from the phone to a network share, a cloud account or another
 * storage volume, on a schedule, under conditions (charging, Wi-Fi, home Wi-Fi).
 * Shared by the engine (core/autobackup) and the screens (ui/autobackup).
 */

/** One backup the user set up: what, where to, when, and under which conditions. */
@Immutable
@Serializable
data class BackupPlan(
    val id: String,
    val name: String,
    /** Off: kept, but never runs on its schedule (Run now still works). */
    val enabled: Boolean = true,
    val sources: BackupSources = BackupSources(),
    /** The folder the backup goes into, on any file system (SMB, SFTP, Drive, an SD card...). Null until picked. */
    val destination: FsLocation? = null,
    val schedule: BackupSchedule = BackupSchedule(),
    val conditions: BackupConditions = BackupConditions(),
    val options: BackupOptions = BackupOptions(),
    val createdAt: Long = 0,
    /** Upload: a backup of the phone. Download: [BackupSources.folders] elsewhere copied to [destination] on the phone. */
    val direction: PlanDirection = PlanDirection.Upload,
)

/** Which way a plan copies. */
@Serializable
enum class PlanDirection {
    /** From the phone to [BackupPlan.destination] (a NAS, a cloud account, an SD card). */
    Upload,
    /** From folders on a NAS or cloud account ([BackupSources.folders]) to a folder on the phone. */
    Download,
}

/**
 * Parts of the phone's own setup a plan can save (root only), next to what Swift Backup keeps
 * (apps and their data, messages, call logs, Wi-Fi). Saved under [BackupRules.SETUP_FOLDER].
 */
@Serializable
enum class SetupPart {
    /** /data/adb: KernelSU or Magisk, their modules and module settings, root grants and app profiles. */
    RootModules,
    /** LSPosed: which modules are on and the apps they apply to (the modules themselves are apps). */
    LSPosed,
    /** The launcher's layout and data, widgets, wallpaper settings. */
    HomeScreen,
    /** System, secure and global settings, default apps, permissions, notification settings, disabled apps. */
    Settings,
    /** Saved Wi-Fi networks and Bluetooth pairings, with their passwords and keys. */
    Connections,
    /** Installed apps with their versions and where they came from. */
    AppList,
}

@Immutable
@Serializable
data class BackupSources(
    /** All of internal storage. */
    val wholeDevice: Boolean = false,
    /** With [wholeDevice]: Android/data and Android/obb too. Apps' own files; only readable with root. */
    val appFolders: Boolean = false,
    /** Folders or files picked one by one: on device storage ("local") or anywhere as root ("root"). */
    val folders: List<FsLocation> = emptyList(),
    /** Folders and files under the sources that are left out. */
    val excluded: List<FsLocation> = emptyList(),
    /** Leave out caches, thumbnails and trash (see [BackupRules.junkNames]). */
    val skipJunk: Boolean = true,
    /** Root: before copying, save these parts of the phone's setup and back them up too. */
    val setup: Set<SetupPart> = emptySet(),
)

@Serializable
enum class ScheduleKind { Manual, Daily, Weekly, Hours }

@Immutable
@Serializable
data class BackupSchedule(
    val kind: ScheduleKind = ScheduleKind.Daily,
    /** Minutes after midnight, local time (Daily, Weekly). */
    val minuteOfDay: Int = 2 * 60,
    /** ISO days of the week, 1 = Monday ... 7 = Sunday (Weekly). */
    val days: Set<Int> = setOf(7),
    /** Hours between runs (Hours). */
    val everyHours: Int = 6,
    /**
     * Conditions not met at the time: run as soon as they are, up to the next due time.
     * Off: a run that can't start within [BackupRules.WINDOW_MS] is skipped.
     */
    val catchUp: Boolean = true,
)

@Serializable
enum class NetworkRule {
    /** Any connection, mobile data included. */
    Any,
    /** Wi-Fi or Ethernet that isn't metered (no hotspots marked metered, no mobile data). */
    Unmetered,
    /** Only on the Wi-Fi networks in [BackupConditions.homeWifi]. */
    HomeWifi,
}

@Immutable
@Serializable
data class BackupConditions(
    val charging: Boolean = true,
    val batteryNotLow: Boolean = true,
    val network: NetworkRule = NetworkRule.Unmetered,
    /** Wi-Fi names (SSIDs, without quotes) counted as home for [NetworkRule.HomeWifi]. */
    val homeWifi: List<String> = emptyList(),
    /** Only while the phone isn't being used. */
    val idle: Boolean = false,
)

@Serializable
enum class RemovedFiles {
    /** Files deleted from the phone stay in the backup. */
    Keep,
    /** Files deleted from the phone are deleted from the backup too (a mirror). */
    Remove,
}

@Immutable
@Serializable
data class BackupOptions(
    val removed: RemovedFiles = RemovedFiles.Keep,
    /** Before copying, wait until Swift Backup has stopped writing its backups. */
    val waitForSwiftBackup: Boolean = false,
    /** A notification when a backup finishes fine (problems always notify). */
    val notifyDone: Boolean = false,
    /**
     * Free up space: once a file is in the backup (checked there, same size) and was last changed more than this
     * many days ago, delete it from the phone. 0 = never. Upload plans of picked folders only (see [offloads]);
     * the backup then always keeps what the phone no longer has.
     */
    val keepOnPhoneDays: Int = 0,
)

/** Whether this plan deletes backed-up files from the phone after [BackupOptions.keepOnPhoneDays]. Never for the whole phone. */
val BackupPlan.offloads: Boolean
    get() = direction == PlanDirection.Upload && !sources.wholeDevice && sources.folders.isNotEmpty() && options.keepOnPhoneDays > 0

/** Mirrors: removes from the backup what is gone from the source. Never while the plan frees up space on the phone. */
val BackupPlan.mirrors: Boolean
    get() = options.removed == RemovedFiles.Remove && !offloads

/** Starting points offered when making a new plan. */
@Serializable
enum class BackupTemplate { WholePhone, Photos, SwiftBackup, Custom, PhoneSetup, Download }

@Serializable
enum class RunTrigger { Scheduled, Manual }

@Serializable
enum class RunResult {
    Done, DoneWithErrors, Failed, Cancelled, Skipped,
    /** A scheduled time held back because the destination didn't answer; still being retried. One entry per due time. */
    Retrying,
    /** Was [Retrying], then got through (the run that followed has its own entry). */
    Retried,
}

/** One finished (or abandoned) run, kept in the plan's history. */
@Immutable
@Serializable
data class BackupRun(
    val startedAt: Long,
    val endedAt: Long,
    val trigger: RunTrigger,
    val result: RunResult,
    /** Files found in the sources (after exclusions). */
    val filesChecked: Int = 0,
    val filesCopied: Int = 0,
    val bytesCopied: Long = 0,
    /** Files removed from the backup ([RemovedFiles.Remove]). */
    val filesDeleted: Int = 0,
    /** Files deleted from the phone after they were safely in the backup ([BackupOptions.keepOnPhoneDays]). */
    val filesFreed: Int = 0,
    val bytesFreed: Long = 0,
    val errorCount: Int = 0,
    /** The first errors, "path: message", at most [BackupRules.MAX_ERRORS_KEPT]. */
    val errors: List<String> = emptyList(),
    /** Why it failed, was skipped or was cancelled, in a few plain words. */
    val message: String? = null,
)

/** A pending job whose time has come but whose conditions don't hold yet: what it still waits for. */
@Immutable
data class HeldBack(
    /** The scheduled time it is for. */
    val due: Long,
    /** When the job may start at the earliest (a retry's time, or [due]). */
    val runAt: Long,
    /** What is missing, in words: "charging", "phone not in use", "Wi-Fi"... Empty when nothing is known to be. */
    val missing: List<String>,
)

/** What a plan is doing right now. */
@Immutable
sealed interface PlanActivity {
    data object Idle : PlanActivity
    /**
     * Due, but held back: "Waiting for Swift Backup to finish", "Can't reach RAFT (connect timed out)"...
     * [retryAt]: when it looks again (0 = unknown); after that it also waits for the plan's conditions.
     */
    data class Waiting(val reason: String, val retryAt: Long = 0) : PlanActivity
    /** Getting ready before the scan: "Saving phone setup: root modules"... */
    data class Preparing(val what: String, val startedAt: Long = 0) : PlanActivity
    /** Walking the sources and comparing them with the backup. */
    data class Scanning(val filesSeen: Int, val startedAt: Long = 0) : PlanActivity
    data class Copying(
        val filesDone: Int,
        val filesTotal: Int,
        val bytesDone: Long,
        val bytesTotal: Long,
        /** The file being copied, relative to the source ("Normal/20261210_0042_CAM.MP4"). */
        val current: String?,
        /** When the run began, and when copying began (after the scan). */
        val startedAt: Long = 0,
        val copyStartedAt: Long = 0,
        /** The current file's size and how much of it is sent. */
        val currentSize: Long = 0,
        val currentDone: Long = 0,
        val filesChecked: Int = 0,
        val errorCount: Int = 0,
        /** Bytes sent in each of the last seconds of copying, oldest first (at most [BackupRules.SPEED_SECONDS]). */
        val perSecond: List<Long> = emptyList(),
    ) : PlanActivity
}

@Immutable
data class PlanStatus(
    val activity: PlanActivity = PlanActivity.Idle,
    val lastRun: BackupRun? = null,
    /** When it's next due; null for manual or disabled plans. */
    val nextRun: Long? = null,
    /** A coming run the user skipped ([nextRun] is the one after it). */
    val skipping: Long? = null,
)

@Immutable
data class SwiftBackupInfo(
    /** Swift Backup's local backups folder, if it exists. */
    val folder: FsLocation?,
    /** Newest change in that folder, if known. */
    val lastWrite: Long?,
)

/** Facts about the phone that the backup screens show or need. */
@Immutable
data class BackupEnvironment(
    /**
     * Exempt from battery optimization. Without it Android may hold a scheduled backup back, and a
     * long one can't start its foreground service from the background.
     */
    val unrestricted: Boolean = false,
    val rootGranted: Boolean = false,
    /** Null when Swift Backup isn't installed. */
    val swiftBackup: SwiftBackupInfo? = null,
    /** Notifications allowed (progress and problems are shown there). */
    val notificationsAllowed: Boolean = true,
)

object BackupRules {
    /** A run that can't start this long after its time is skipped when catch-up is off. */
    const val WINDOW_MS = 2 * 60 * 60_000L
    const val MAX_ERRORS_KEPT = 200
    const val MAX_RUNS_KEPT = 30
    /** Folder names left out when [BackupSources.skipJunk] is on. */
    val junkNames = setOf(".thumbnails", ".Trash", ".Trash-1000", "cache", ".cache", "code_cache")
    /** Name prefixes left out when [BackupSources.skipJunk] is on (MediaStore's trashed files). */
    val junkPrefixes = listOf(".trashed-", ".pending-")
    /** Unfinished uploads are written under this suffix, then renamed. */
    const val PART_SUFFIX = ".tfpart"
    /** Seconds of throughput a running copy keeps for the live view's graph. */
    const val SPEED_SECONDS = 120
    /** The folder in a backup (and in the plan's private staging folder) that holds the phone setup. */
    const val SETUP_FOLDER = "Phone setup"
    /** MainActivity extra (a plan id): a backup notification was tapped; open that plan's history. */
    const val EXTRA_OPEN_BACKUP = "com.trydent.files.extra.OPEN_BACKUP"
}

/**
 * The first due time strictly after [after] (epoch ms), or null for [ScheduleKind.Manual].
 * [Hours] counts from local midnight plus [BackupSchedule.minuteOfDay], so the times stay put.
 */
fun BackupSchedule.nextAfter(after: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val now = Instant.ofEpochMilli(after).atZone(zone)
    val at = LocalTime.of((minuteOfDay / 60).coerceIn(0, 23), (minuteOfDay % 60).coerceIn(0, 59))
    fun ZonedDateTime.ms() = toInstant().toEpochMilli()
    return when (kind) {
        ScheduleKind.Manual -> null
        ScheduleKind.Daily -> {
            var d: LocalDate = now.toLocalDate()
            var t = d.atTime(at).atZone(zone)
            if (!t.isAfter(now)) { d = d.plusDays(1); t = d.atTime(at).atZone(zone) }
            t.ms()
        }
        ScheduleKind.Weekly -> {
            val days = days.filter { it in 1..7 }.ifEmpty { return null }
            (0..7).asSequence()
                .map { now.toLocalDate().plusDays(it.toLong()) }
                .filter { it.dayOfWeek.value in days }
                .map { it.atTime(at).atZone(zone) }
                .firstOrNull { it.isAfter(now) }?.ms()
        }
        ScheduleKind.Hours -> {
            val step = everyHours.coerceIn(1, 24).toLong()
            var t = now.toLocalDate().atTime(at).atZone(zone)
            while (t.isAfter(now)) t = t.minusHours(step)
            while (!t.isAfter(now)) t = t.plusHours(step)
            t.ms()
        }
    }
}

/** ISO day number for [DayOfWeek] (1 = Monday), for building [BackupSchedule.days]. */
val DayOfWeek.iso: Int get() = value
