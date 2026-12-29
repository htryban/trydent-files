package com.trydent.files

import android.app.Application
import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.addLastModifiedToFileCacheKey
import coil3.request.crossfade
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.video.VideoFrameDecoder
import com.trydent.files.core.apk.ApkScanner
import com.trydent.files.core.autobackup.BackupManager
import com.trydent.files.core.autobackup.Backups
import com.trydent.files.core.audio.AudioController
import com.trydent.files.core.video.VideoController
import com.trydent.files.core.modzip.ModuleZipScanner
import com.trydent.files.core.cloud.drive.DriveAccounts
import com.trydent.files.core.cloud.drive.DriveFileSystem
import com.trydent.files.core.cloud.drive.DriveThumbFetcher
import com.trydent.files.core.cloud.drive.DriveThumbKeyer
import com.trydent.files.core.cloud.dropbox.DropboxBackend
import com.trydent.files.core.cloud.onedrive.OneDriveBackend
import com.trydent.files.core.cloud.oauth.CloudAccounts
import com.trydent.files.core.cloud.oauth.CloudKeys
import com.trydent.files.core.cloud.oauth.CloudKind
import com.trydent.files.core.cloud.oauth.CloudOAuth
import com.trydent.files.core.cloud.oauth.CloudThumbFetcher
import com.trydent.files.core.cloud.oauth.CloudThumbKeyer
import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetSecretStore
import com.trydent.files.core.net.NetworkConnections
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import com.trydent.files.core.ops.OperationsManager
import com.trydent.files.core.root.ModulesRepository
import com.trydent.files.core.root.RootAccess
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.root.RootState
import com.trydent.files.core.search.FileIndex
import com.trydent.files.core.search.IndexJobService
import com.trydent.files.core.search.SearchEngine
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.settings.FolderSortStore
import com.trydent.files.core.settings.SettingsBackup
import com.trydent.files.core.settings.SettingsRepository
import com.trydent.files.core.storage.CategoryRepository
import com.trydent.files.core.update.Updater
import com.trydent.files.core.storage.StorageMapHolder
import com.trydent.files.core.storage.StorageOverview
import com.trydent.files.core.storage.StorageRepository
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.viewer.PhotoViewerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private data class IndexConfig(
    val on: Boolean,
    val system: Boolean,
    val excluded: List<FsLocation>,
    /** Network and cloud locations to index that are still connected. */
    val network: Set<String>,
    val loaded: Boolean,
)

/** Hand-wired dependencies; one per process. */
class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(context, scope)
    val root = RootManager(context)
    /** Android's own trash for files on this device. */
    val trash = com.trydent.files.core.storage.SystemTrash(context)
    /** The trash for files only root can reach, kept in /data/trydent-trash. */
    val rootTrash = com.trydent.files.core.storage.RootTrash(root)
    private fun rootTrashOn() = settings.settings.value.let { it.useTrash && it.rootTrash }
    val localFs = LocalFileSystem(trash, { settings.settings.value.useTrash }, rootTrash, ::rootTrashOn)
    val rootFs = RootFileSystem(root, rootTrash, ::rootTrashOn)
    /** Files other apps open in the viewers (see ViewerActivity). */
    val contentFs = com.trydent.files.core.vfs.ContentFileSystem(context)
    val fileSystems = FileSystems(localFs, rootFs, contentFs)
    /** Connected Google Drive accounts; registers one file system per account. */
    val drive = DriveAccounts(context, fileSystems, scope)
    /** Dropbox and OneDrive: sign-in, saved client ids, and one set of accounts each. */
    val cloudKeys = CloudKeys(context, scope)
    val oauth = CloudOAuth(context, scope, cloudKeys)
    private val cloudSecrets = NetSecretStore(context, "cloud-secrets.json")
    val dropbox = CloudAccounts(CloudKind.Dropbox, context, fileSystems, scope, oauth, cloudSecrets, DropboxBackend)
    val onedrive = CloudAccounts(CloudKind.OneDrive, context, fileSystems, scope, oauth, cloudSecrets, OneDriveBackend)
    /** Saved SMB and SFTP connections; registers one file system per connection. */
    val network = NetworkConnections(context, fileSystems, scope)
    val storage = StorageRepository(context)
    /** Every APK file on the device, read for cleanup (APK cleanup and APK versions screens). */
    val apks = ApkScanner(context, scope)
    val categories = CategoryRepository(context, fileSystems, root) { settings.settings.value.searchExcluded }
    val ops = OperationsManager(fileSystems, scope, context,
        exportEnabled = { settings.settings.value.copyForOtherApps },
        quietEnabled = { settings.settings.value.quietCopy },
        trash = trash,
        rootTrash = rootTrash,
    )
    /** Offers to delete APK files once they are installed. */
    val installedApks = com.trydent.files.core.apk.InstalledApkWatch(context, fileSystems, settings, ops)
    val rootAccess = RootAccess(context, root, settings, ops, scope)
    val modules = ModulesRepository(context, root)
    val moduleZips = ModuleZipScanner(context, scope, modules)
    /** Zips, APKs and git links of modules, from the user's project folders and online. */
    val moduleSources = com.trydent.files.core.root.ModuleSources(root, settings, scope)
    val folderSort = FolderSortStore(context, scope)
    /** Settings export and import. */
    val backup = SettingsBackup(context, settings, folderSort, listOf(object : SettingsBackup.Section {
        private val list = ListSerializer(NetConnection.serializer())
        private val json = Json { ignoreUnknownKeys = true }
        override val key = "network"
        // Connections without their passwords and keys: those stay encrypted on this phone.
        override suspend fun export() = json.encodeToJsonElement(list, network.exportable())
        override suspend fun import(value: JsonElement) = network.import(json.decodeFromJsonElement(list, value))
    }, object : SettingsBackup.Section {
        private val list = ListSerializer(com.trydent.files.core.autobackup.BackupPlan.serializer())
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        override val key = "backupPlans"
        // The plans only: no history and no change records.
        override suspend fun export() = json.encodeToJsonElement(list, backups.plans.value)
        override suspend fun import(value: JsonElement) =
            (backups as BackupManager).importPlans(json.decodeFromJsonElement(list, value))
    }))
    val index = FileIndex(context, root, fileSystems, scope) { storage.volumes().map { it.path } }
    val search = SearchEngine(context, fileSystems, index)
    /** The built-in photo viewer: which pictures it shows, if it's open. */
    val viewer = PhotoViewerController()
    /** Storage map scans; they outlive the screen. */
    val storageMap = StorageMapHolder(storage, root, ops.changes, scope) { pkg ->
        runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
    }
    /** File-type breakdown of internal storage for the Home card; idle until a chart style asks for it. */
    val storageOverview = StorageOverview(context, storage, ops.changes, scope)
    /** The built-in audio player: its queue and state (the ExoPlayer itself lives in PlaybackService). */
    val audio = AudioController(context) { ops.message(it) }
    /** The built-in video player: its session and in-process ExoPlayer, while a video is open. */
    val video = VideoController(context, fileSystems) { ops.message(it) }
    /** Live logs: logcat collected as root while the user has it started, and its store. */
    val liveLogs = com.trydent.files.core.livelog.LiveLogRepository(context, root, settings, scope)
    /** Scheduled backups to network shares, clouds and other volumes. */
    val backups: Backups = BackupManager(context, fileSystems, root, storage, ops, scope)

    init {
        com.trydent.files.core.net.Tailscale.autoAllowed = { settings.settings.value.autoTailscale }
    }
    /** In-app updates from GitHub Releases; its state feeds Home's banner and Settings › About. */
    val updater = Updater(context, settings, ops, scope) {
        backups.status.value.values.any { it.activity !is com.trydent.files.core.autobackup.PlanActivity.Idle && it.activity !is com.trydent.files.core.autobackup.PlanActivity.Waiting }
    }

    init {
        com.trydent.files.core.ops.TransferNotifications.watch(context.applicationContext as android.app.Application, ops, scope)
        // A sign-in that came back after the process had died still gets finished.
        oauth.onOrphan = { kind, tokens ->
            accounts(kind).signedIn(tokens)
            ops.done("Connected")
        }
        // Module lists follow the grant; the manager lookup reruns when root arrives (Magisk can
        // only be found through its database once root is granted).
        scope.launch {
            root.state.map { it is RootState.Granted }.distinctUntilChanged().collect { granted ->
                if (granted) launch { modules.refresh() }
                if (granted) launch(Dispatchers.IO) { runCatching { rootTrash.sweep() } }
                rootAccess.refreshManager()
            }
        }
        // The search index follows its settings (and root, for system files).
        scope.launch {
            combine(
                settings.settings,
                root.state.map { it is RootState.Granted }.distinctUntilChanged(),
                combine(network.connections, drive.accounts, dropbox.accounts, onedrive.accounts) { nets, accounts, dbx, od ->
                    nets.mapTo(HashSet()) { it.fsId } + accounts.map { DriveFileSystem.idFor(it.email) } +
                        dbx.map { dropbox.fsId(it.id) } + od.map { onedrive.fsId(it.id) }
                }.distinctUntilChanged(),
            ) { s, granted, connected ->
                IndexConfig(s.searchIndex, s.searchIndexSystem && granted, s.searchExcluded, s.searchIndexNetwork intersect connected, settings.loaded.value)
            }.distinctUntilChanged().collect { cfg ->
                if (!cfg.loaded) return@collect
                index.configure(cfg.on, cfg.system, cfg.excluded, cfg.network)
                IndexJobService.schedule(context, cfg.on)
            }
        }
        // Other apps' "Open with" lists offer only the viewers that are on.
        scope.launch {
            settings.settings.filter { it.loaded }
                .map { listOf(it.builtInViewer, it.videoPlayer, it.audioPlayer, it.pdfViewer, it.textEditor) }
                .distinctUntilChanged().collect { com.trydent.files.core.open.ViewerEntries.sync(context, settings.settings.value) }
        }
        // Other apps' file requests: the picker activity follows its setting, Android's picker lists our places again when they change.
        scope.launch {
            settings.settings.filter { it.loaded }.map { it.pickerMode }.distinctUntilChanged()
                .collect { com.trydent.files.PickActivity.sync(context, it) }
        }
        scope.launch {
            combine(
                settings.settings.filter { it.loaded }.map { it.showInPicker }.distinctUntilChanged(),
                network.connections, drive.accounts, dropbox.accounts, onedrive.accounts,
            ) { on, nets, d, b, o -> listOf(on, nets.map { it.name to it.fsId }, d.map { it.email }, b.map { it.id }, o.map { it.id }) }
                .distinctUntilChanged().collect { com.trydent.files.core.provide.FilesProvider.rootsChanged(context) }
        }
        // Our own changes reach the index right away; the rest is picked up on refresh.
        scope.launch { ops.changes.collect { index.changed(it) } }
    }

    /** The accounts of one OAuth cloud provider. */
    fun accounts(kind: CloudKind): CloudAccounts = when (kind) {
        CloudKind.Dropbox -> dropbox
        CloudKind.OneDrive -> onedrive
    }

    /** Ask for root and remember a grant, so later launches reconnect without asking. */
    suspend fun requestRoot(): RootState = rootAccess.requestRoot()
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }

class TrydentApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.trydent.files.core.diag.DiagLog.init(this)
        com.trydent.files.core.net.Tailscale.init(this)
        com.trydent.files.core.net.NetRoutes.init(this)
        container = AppContainer(this)
        ready.countDown()
        container.updater.start()
        container.scope.launch(Dispatchers.IO) { runCatching { container.trash.sweep() } }
        FileOpener.cleanCache(this)
        container.scope.launch {
            // Reconnect silently if root was granted before; otherwise only look around.
            if (container.settings.load().rootEnabled) container.root.request() else container.root.probe()
        }
    }

    companion object {
        /** For debug hooks that have no container at hand. */
        lateinit var instance: TrydentApp
            private set

        private val ready = java.util.concurrent.CountDownLatch(1)

        /** For content providers: Android lets other apps in before [onCreate] has run. Null if it takes too long. */
        fun awaitContainer(): AppContainer? =
            if (ready.await(10, java.util.concurrent.TimeUnit.SECONDS)) instance.container else null
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(VideoFrameDecoder.Factory())
                // Animated GIF and WebP in the photo viewer.
                add(if (android.os.Build.VERSION.SDK_INT >= 28) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
                add(DriveThumbFetcher.Factory { container.fileSystems })
                add(DriveThumbKeyer())
                add(CloudThumbFetcher.Factory { container.fileSystems })
                add(CloudThumbKeyer())
            }
            // An overwritten picture (an edit saved over the original) must not keep its old thumbnail.
            .addLastModifiedToFileCacheKey(true)
            .crossfade(true)
            .build()
}
