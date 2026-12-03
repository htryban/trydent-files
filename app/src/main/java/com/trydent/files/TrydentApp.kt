package com.trydent.files

import android.app.Application
import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import com.trydent.files.core.ops.OperationsManager
import com.trydent.files.core.root.ModulesRepository
import com.trydent.files.core.root.RootAccess
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.root.RootState
import com.trydent.files.core.search.FileIndex
import com.trydent.files.core.search.IndexJobService
import com.trydent.files.core.search.SearchEngine
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.core.settings.FolderSortStore
import com.trydent.files.core.settings.SettingsRepository
import com.trydent.files.core.storage.CategoryRepository
import com.trydent.files.core.storage.StorageRepository
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private data class IndexConfig(val on: Boolean, val system: Boolean, val excluded: Set<String>, val loaded: Boolean)

/** Hand-wired dependencies; one per process. */
class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(context, scope)
    val root = RootManager(context)
    val localFs = LocalFileSystem()
    val rootFs = RootFileSystem(root)
    val fileSystems = FileSystems(localFs, rootFs)
    val storage = StorageRepository(context)
    val categories = CategoryRepository(context)
    val ops = OperationsManager(fileSystems, scope)
    val rootAccess = RootAccess(context, root, settings, ops, scope)
    val modules = ModulesRepository(context, root)
    val folderSort = FolderSortStore(context, scope)
    val index = FileIndex(context, root, scope) { storage.volumes().map { it.path } }
    val search = SearchEngine(context, fileSystems, index)

    init {
        // Module lists follow the grant; the manager lookup reruns when root arrives (Magisk can
        // only be found through its database once root is granted).
        scope.launch {
            root.state.map { it is RootState.Granted }.distinctUntilChanged().collect { granted ->
                if (granted) launch { modules.refresh() }
                rootAccess.refreshManager()
            }
        }
        // The search index follows its settings (and root, for system files).
        scope.launch {
            combine(settings.settings, root.state.map { it is RootState.Granted }.distinctUntilChanged()) { s, granted ->
                IndexConfig(s.searchIndex, s.searchIndexSystem && granted, SearchExclusions.devicePaths(s.searchExcluded), settings.loaded.value)
            }.distinctUntilChanged().collect { cfg ->
                if (!cfg.loaded) return@collect
                index.configure(cfg.on, cfg.system, cfg.excluded)
                IndexJobService.schedule(context, cfg.on)
            }
        }
        // Our own changes reach the index right away; the rest is picked up on refresh.
        scope.launch { ops.changes.collect { index.changed() } }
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
        container = AppContainer(this)
        FileOpener.cleanCache(this)
        container.scope.launch {
            // Reconnect silently if root was granted before; otherwise only look around.
            if (container.settings.load().rootEnabled) container.root.request() else container.root.probe()
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}
