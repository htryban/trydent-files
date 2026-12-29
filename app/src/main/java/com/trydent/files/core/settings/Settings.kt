package com.trydent.files.core.settings

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.trydent.files.core.open.OpenChoice
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategoryLayout
import com.trydent.files.core.storage.CategoryRef
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.core.storage.PanePair
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

enum class ThemeMode { System, Light, Dark }
enum class SortBy(val label: String, val ascLabel: String, val descLabel: String) {
    Name("Name", "A to Z", "Z to A"),
    Date("Date modified", "Oldest first", "Newest first"),
    /** When the file arrived here (POSIX ctime: a move, rename or download sets it), which mtime keeps from the old place. */
    Added("Date added", "Oldest first", "Newest first"),
    Size("Size", "Smallest first", "Largest first"),
    Type("Type", "A to Z", "Z to A"),
    ;

    /** Dates and sizes read best newest/biggest first; names A to Z. */
    val descendingByDefault: Boolean get() = this == Date || this == Added || this == Size
    /** Sorted on a date: lists are grouped by day. */
    val isDate: Boolean get() = this == Date || this == Added
}

/** A sort order: the default for every folder, or one remembered for a single folder. */
data class SortSpec(val by: SortBy, val descending: Boolean) {
    val label: String get() = "${by.label} · ${if (descending) by.descLabel else by.ascLabel}"
    fun encode() = "${by.name}:${if (descending) 1 else 0}"

    companion object {
        val DEFAULT = SortSpec(SortBy.Date, descending = true)
        fun decode(s: String?): SortSpec? {
            if (s == null) return null
            val by = runCatching { SortBy.valueOf(s.substringBefore(':')) }.getOrNull() ?: return null
            return SortSpec(by, s.substringAfter(':') == "1")
        }
    }
}
enum class ViewMode { List, Grid }

/** How the storage card on Home draws used and free space. */
enum class StorageCardStyle(val label: String, val description: String) {
    Wavy("Wavy bar", "An animated squiggly progress bar"),
    Bar("Flat bar", "A standard progress bar, no animation"),
    Pie("Pie chart", "File types and free space at a glance"),
    Stacked("Stacked bar", "One bar split by file type"),
    Grid("Grid", "100 squares, one per percent of storage"),
}

/** How a built-in category (Downloads, Images...) shows its files and the folders they are in. */
enum class CategoryViewStyle(val label: String, val description: String) {
    Flat("All files", "Every file in one list, as before"),
    Folders("Folders", "Like a file explorer: Downloads shows its folders and files; other categories show the folders their files are in"),
    FoldersOnTop("Folders on top", "A row of folders to swipe through, then every file below"),
    Grouped("Grouped by folder", "One list with a heading for each folder"),
}

/** What happens to an APK file on this device once the app in it was installed from here. */
enum class AfterInstall(val label: String) {
    Ask("Ask every time"),
    Delete("Delete it automatically"),
    Keep("Keep it, don't ask"),
}

/** Which picker opens when another app asks for a file (needs the LSPosed hook, xposed/PickerHook). */
enum class PickerMode(val label: String) {
    System("Android's file picker"),
    Ask("Ask every time"),
    Trydent("Trydent Files"),
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val pureBlack: Boolean = false,
    val showHidden: Boolean = false,
    /** Copy also puts the files on the system clipboard, to paste in other apps. */
    val copyForOtherApps: Boolean = true,
    /** Mark exported clips so the optional LSPosed hook hides System UI's "Copied" popup for them. */
    val quietCopy: Boolean = true,
    /** Backups and transfers turn Tailscale on when a server answers only through it (see core/net/Tailscale.hold). */
    val autoTailscale: Boolean = true,
    /** Live logs: the size the stored log lines are kept under, in MB. */
    val liveLogMaxMb: Int = 200,
    /** Live logs: how long lines are kept, in hours. */
    val liveLogMaxHours: Int = 24,
    /** Live logs: on start, also take what logd still holds from the last few minutes. */
    val liveLogBacklog: Boolean = true,
    /** Live logs: which logd buffers to read (main, system, crash, events). */
    val liveLogBuffers: Set<String> = setOf("main", "system", "crash"),
    /** Live logs: the default "My apps" list, as package names. */
    val liveLogApps: Set<String> = emptySet(),
    /** Live logs: the scope Start used last is "My apps" (else Everything). */
    val liveLogMyApps: Boolean = false,
    /** Deleting on this device moves files to Android's trash (30 days) instead of deleting them for good. */
    val useTrash: Boolean = true,
    /** With the trash on, files only root can reach (app data, Android/data) go to a trash in /data/trydent-trash. */
    val rootTrash: Boolean = true,
    /** The APK file after an install: ask, delete or keep (see core/apk/InstalledApkWatch). */
    val afterInstall: AfterInstall = AfterInstall.Ask,
    /** This app's places are listed in Android's own file picker (core/provide/FilesProvider). */
    val showInPicker: Boolean = true,
    val pickerMode: PickerMode = PickerMode.System,
    val foldersFirst: Boolean = true,
    /** Sort order for folders without one of their own. */
    val defaultSort: SortSpec = SortSpec.DEFAULT,
    val viewMode: ViewMode = ViewMode.List,
    /** Set once root was granted: reconnect silently on launch. */
    val rootEnabled: Boolean = false,
    /** User hid the Home root card (non-rooted device). */
    val rootCardHidden: Boolean = false,
    val storageCardStyle: StorageCardStyle = StorageCardStyle.Wavy,
    val categoryView: CategoryViewStyle = CategoryViewStyle.FoldersOnTop,
    /** Package of a root manager the user linked by hand (hidden or renamed managers). */
    val linkedManager: String? = null,
    /** Keep a private index of file names for instant search. */
    val searchIndex: Boolean = false,
    /** The user answered the "build an index?" prompt (either way). */
    val searchIndexPrompted: Boolean = false,
    /** Also index system partitions through root. */
    val searchIndexSystem: Boolean = false,
    /** Network locations to index too, by file system id ([com.trydent.files.core.net.NetConnection.fsId]). */
    val searchIndexNetwork: Set<String> = emptySet(),
    val recentSearches: List<String> = emptyList(),
    /** Kept out of search and the index (see [SearchExclusions]), sorted by path. */
    val searchExcluded: List<FsLocation> = emptyList(),
    /** Two Browse panes side by side on wide screens (unfolded). */
    val dualPane: Boolean = true,
    /** The two panes sit one above the other instead of side by side. */
    val paneStacked: Boolean = false,
    /** The panes trade places: pane 1 is at the start (left, or top). */
    val panesSwapped: Boolean = false,
    /** Where the divider between the two panes sits: the start pane's share of the room. */
    val paneSplit: Float = 0.5f,
    /** Pairs of panes saved as tiles on Home. */
    val panePairs: List<PanePair> = emptyList(),
    /** Where the app opens, instead of Home (any file system). */
    val startFolder: FsLocation? = null,
    /** A light tick under the finger when switching tabs. */
    val navHaptics: Boolean = true,
    /** Unfolded, the tabs dock down the right side (true) or across the top (false). The dock's own button switches it. */
    val dockSide: Boolean = true,
    /** A Backups tab in the navigation bar: null = automatic (shown once a backup exists), else the user's choice. */
    val backupsTab: Boolean? = null,
    /** Set once these are the stored values, not the defaults a screen sees before DataStore has loaded. */
    val loaded: Boolean = false,
    /** Pictures open in the app's own viewer (otherwise in another app). */
    val builtInViewer: Boolean = true,
    /** Text files (scripts, configs, Markdown, code) open in the app's own editor. */
    val textEditor: Boolean = true,
    /** PDFs open in the app's own viewer. */
    val pdfViewer: Boolean = true,
    /** Audio files open in the app's own player. */
    val audioPlayer: Boolean = true,
    /** Videos open in the app's own player. */
    val videoPlayer: Boolean = true,
    /** Vertical swipes in the video player change brightness (left) and volume (right). */
    val videoSwipeControls: Boolean = false,
    /**
     * What opens files of a type, by lowercase extension, overriding the built-in viewers and the
     * system's default app (Settings › Opening files, and "Always open with" in a file's ⋮ menu).
     */
    val defaultApps: Map<String, OpenChoice> = emptyMap(),
    /** The text editor wraps long lines to the screen (otherwise they scroll sideways). */
    val textWrap: Boolean = true,
    /** Keys of the categories Home shows, in order (see [CategoryLayout]); null: the default ones. */
    val categoryOrder: List<String>? = null,
    /** Categories the user made, on Home or not. */
    val customCategories: List<CustomCategory> = emptyList(),
    /** Home's sections in the user's order (keys in HomeLayout); null: the usual order. */
    val homeSections: List<String>? = null,
    /** Per Home section, the user's order of its rows (keys in HomeLayout); a section left out keeps the usual order. */
    val homeRows: Map<String, List<String>> = emptyMap(),
    /** Look for a new version on GitHub when the app starts (at most every 6 hours). */
    val autoUpdateCheck: Boolean = true,
    /** Offer pre-releases too. */
    val updatePrereleases: Boolean = false,
    /** Folders holding the user's own module projects (git checkouts), searched for zips, APKs and git remotes. */
    val projectFolders: List<String> = emptyList(),
    /** Source links the user set by hand, keyed "module:<id>" or "lsposed:<package>". */
    val sourceLinks: Map<String, String> = emptyMap(),
) {
    /** What Home's Categories section shows, in order. Empty: the user hid the section. */
    val categories: List<CategoryRef> get() = CategoryLayout.shown(categoryOrder, customCategories, panePairs)
}

private val Context.dataStore by preferencesDataStore("settings")

class SettingsRepository(context: Context, private val scope: CoroutineScope) {
    private val store = context.dataStore

    private object K {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val black = booleanPreferencesKey("pure_black")
        val hidden = booleanPreferencesKey("show_hidden")
        val copyForOtherApps = booleanPreferencesKey("copy_for_other_apps")
        val quietCopy = booleanPreferencesKey("quiet_copy")
        val autoTailscale = booleanPreferencesKey("auto_tailscale")
        val liveLogMaxMb = intPreferencesKey("livelog_max_mb")
        val liveLogMaxHours = intPreferencesKey("livelog_max_hours")
        val liveLogBacklog = booleanPreferencesKey("livelog_backlog")
        val liveLogBuffers = stringSetPreferencesKey("livelog_buffers")
        val liveLogApps = stringSetPreferencesKey("livelog_apps")
        val liveLogMyApps = booleanPreferencesKey("livelog_my_apps")
        val useTrash = booleanPreferencesKey("use_trash")
        val rootTrash = booleanPreferencesKey("root_trash")
        val afterInstall = stringPreferencesKey("after_install")
        val showInPicker = booleanPreferencesKey("show_in_picker")
        val pickerMode = stringPreferencesKey("picker_mode")
        val foldersFirst = booleanPreferencesKey("folders_first")
        val defaultSort = stringPreferencesKey("default_sort")
        val view = stringPreferencesKey("view_mode")
        val root = booleanPreferencesKey("root_enabled")
        val rootCardHidden = booleanPreferencesKey("root_card_hidden")
        val storageCardStyle = stringPreferencesKey("home_storage_style")
        val categoryView = stringPreferencesKey("category_view")
        val linkedManager = stringPreferencesKey("linked_manager")
        val searchIndex = booleanPreferencesKey("search_index")
        val searchIndexPrompted = booleanPreferencesKey("search_index_prompted")
        val searchIndexSystem = booleanPreferencesKey("search_index_system")
        val searchIndexNetwork = stringSetPreferencesKey("search_index_network")
        val recentSearches = stringPreferencesKey("recent_searches")
        val searchExcluded = stringSetPreferencesKey("search_excluded")
        val dualPane = booleanPreferencesKey("dual_pane")
        val paneStacked = booleanPreferencesKey("pane_stacked")
        val panesSwapped = booleanPreferencesKey("panes_swapped")
        val paneSplit = androidx.datastore.preferences.core.floatPreferencesKey("pane_split")
        val panePairs = stringPreferencesKey("pane_pairs")
        val startFolder = stringPreferencesKey("start_folder")
        val navHaptics = booleanPreferencesKey("nav_haptics")
        val dockSide = booleanPreferencesKey("dock_side")
        val backupsTab = booleanPreferencesKey("backups_tab")
        val builtInViewer = booleanPreferencesKey("builtin_viewer")
        val textEditor = booleanPreferencesKey("text_editor")
        val textWrap = booleanPreferencesKey("text_wrap")
        val pdfViewer = booleanPreferencesKey("pdf_viewer")
        val audioPlayer = booleanPreferencesKey("audio_player")
        val videoPlayer = booleanPreferencesKey("video_player")
        val videoSwipeControls = booleanPreferencesKey("video_swipe_controls")
        val defaultApps = stringPreferencesKey("default_apps")
        val categoryOrder = stringPreferencesKey("category_order")
        val customCategories = stringPreferencesKey("custom_categories")
        val homeSections = stringPreferencesKey("home_sections")
        val homeRows = stringPreferencesKey("home_rows")
        val logsCategoryOffered = booleanPreferencesKey("logs_category_offered")
        val autoUpdateCheck = booleanPreferencesKey("auto_update_check")
        val updatePrereleases = booleanPreferencesKey("update_prereleases")
        val projectFolders = stringSetPreferencesKey("project_folders")
        val sourceLinks = stringPreferencesKey("source_links")
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val customListSerializer = ListSerializer(CustomCategory.serializer())
    private val pairListSerializer = ListSerializer(PanePair.serializer())
    private val homeRowsSerializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
    private val defaultAppsSerializer = MapSerializer(String.serializer(), OpenChoice.serializer())

    private fun Preferences.defaultApps(): Map<String, OpenChoice> =
        this[K.defaultApps]?.let { runCatching { json.decodeFromString(defaultAppsSerializer, it) }.getOrNull() }.orEmpty()

    /** Absent: the default order. An empty string: no categories (the user removed them all). */
    private fun Preferences.categoryOrder(): List<String>? = this[K.categoryOrder]?.split('\n')?.filter { it.isNotBlank() }

    private fun Preferences.homeRows(): Map<String, List<String>> =
        this[K.homeRows]?.let { runCatching { json.decodeFromString(homeRowsSerializer, it) }.getOrNull() }.orEmpty()

    private fun Preferences.customCategories(): List<CustomCategory> =
        this[K.customCategories]?.let { runCatching { json.decodeFromString(customListSerializer, it) }.getOrNull() }.orEmpty()

    private fun Preferences.panePairs(): List<PanePair> =
        this[K.panePairs]?.let { runCatching { json.decodeFromString(pairListSerializer, it) }.getOrNull() }.orEmpty()

    val settings: StateFlow<AppSettings> = store.data.map { p -> p.toSettings() }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    /** True once the stored values have been read (the splash screen waits for it); [settings] holds them by then. */
    val loaded: StateFlow<Boolean> = settings.map { it.loaded }.stateIn(scope, SharingStarted.Eagerly, false)

    /** Reads the stored settings (the StateFlow starts with defaults until DataStore loads). */
    suspend fun load(): AppSettings = store.data.first().toSettings()

    private fun Preferences.toSettings() = AppSettings(
        themeMode = this[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.System,
        dynamicColor = this[K.dynamic] ?: true,
        pureBlack = this[K.black] ?: false,
        showHidden = this[K.hidden] ?: false,
        copyForOtherApps = this[K.copyForOtherApps] ?: true,
        quietCopy = this[K.quietCopy] ?: true,
        autoTailscale = this[K.autoTailscale] ?: true,
        liveLogMaxMb = this[K.liveLogMaxMb] ?: 200,
        liveLogMaxHours = this[K.liveLogMaxHours] ?: 24,
        liveLogBacklog = this[K.liveLogBacklog] ?: true,
        liveLogBuffers = this[K.liveLogBuffers]?.takeIf { it.isNotEmpty() } ?: setOf("main", "system", "crash"),
        liveLogApps = this[K.liveLogApps].orEmpty(),
        liveLogMyApps = this[K.liveLogMyApps] ?: false,
        useTrash = this[K.useTrash] ?: true,
        rootTrash = this[K.rootTrash] ?: true,
        afterInstall = this[K.afterInstall]?.let { runCatching { AfterInstall.valueOf(it) }.getOrNull() } ?: AfterInstall.Ask,
        showInPicker = this[K.showInPicker] ?: true,
        pickerMode = this[K.pickerMode]?.let { runCatching { PickerMode.valueOf(it) }.getOrNull() } ?: PickerMode.System,
        foldersFirst = this[K.foldersFirst] ?: true,
        defaultSort = SortSpec.decode(this[K.defaultSort]) ?: SortSpec.DEFAULT,
        viewMode = this[K.view]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() } ?: ViewMode.List,
        rootEnabled = this[K.root] ?: false,
        rootCardHidden = this[K.rootCardHidden] ?: false,
        storageCardStyle = this[K.storageCardStyle]?.let { runCatching { StorageCardStyle.valueOf(it) }.getOrNull() } ?: StorageCardStyle.Wavy,
        categoryView = this[K.categoryView]?.let { runCatching { CategoryViewStyle.valueOf(it) }.getOrNull() } ?: CategoryViewStyle.FoldersOnTop,
        linkedManager = this[K.linkedManager]?.takeIf { it.isNotBlank() },
        searchIndex = this[K.searchIndex] ?: false,
        searchIndexPrompted = this[K.searchIndexPrompted] ?: false,
        searchIndexSystem = this[K.searchIndexSystem] ?: false,
        searchIndexNetwork = this[K.searchIndexNetwork].orEmpty(),
        recentSearches = this[K.recentSearches]?.split('\n')?.filter { it.isNotBlank() } ?: emptyList(),
        searchExcluded = this[K.searchExcluded].orEmpty().mapNotNull(SearchExclusions::decode)
            .sortedWith(compareBy({ it.path.lowercase() }, { it.fsId })),
        dualPane = this[K.dualPane] ?: true,
        paneStacked = this[K.paneStacked] ?: false,
        panesSwapped = this[K.panesSwapped] ?: false,
        paneSplit = (this[K.paneSplit] ?: 0.5f).coerceIn(0.3f, 0.7f),
        panePairs = panePairs(),
        startFolder = this[K.startFolder]?.let(SearchExclusions::decode),
        navHaptics = this[K.navHaptics] ?: true,
        dockSide = this[K.dockSide] ?: true,
        backupsTab = this[K.backupsTab],
        loaded = true,
        builtInViewer = this[K.builtInViewer] ?: true,
        textEditor = this[K.textEditor] ?: true,
        textWrap = this[K.textWrap] ?: true,
        pdfViewer = this[K.pdfViewer] ?: true,
        audioPlayer = this[K.audioPlayer] ?: true,
        videoPlayer = this[K.videoPlayer] ?: true,
        videoSwipeControls = this[K.videoSwipeControls] ?: false,
        defaultApps = defaultApps(),
        categoryOrder = categoryOrder(),
        customCategories = customCategories(),
        homeSections = this[K.homeSections]?.split('\n')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() },
        homeRows = homeRows(),
        autoUpdateCheck = this[K.autoUpdateCheck] ?: true,
        updatePrereleases = this[K.updatePrereleases] ?: false,
        projectFolders = this[K.projectFolders].orEmpty().sorted(),
        sourceLinks = sourceLinks(),
    )

    /**
     * Writes go through one queue, applied in the order they were made: separately launched edits
     * can land in either order, and a later change must never be overwritten by an earlier one.
     */
    private val edits = Channel<(MutablePreferences) -> Unit>(Channel.UNLIMITED).also { ch ->
        scope.launch { for (block in ch) store.edit(block) }
    }

    private fun set(block: (MutablePreferences) -> Unit) {
        edits.trySend(block)
    }

    fun setThemeMode(v: ThemeMode) = set { it[K.theme] = v.name }
    fun setDynamicColor(v: Boolean) = set { it[K.dynamic] = v }
    fun setPureBlack(v: Boolean) = set { it[K.black] = v }
    fun setShowHidden(v: Boolean) = set { it[K.hidden] = v }
    fun setCopyForOtherApps(v: Boolean) = set { it[K.copyForOtherApps] = v }
    fun setQuietCopy(v: Boolean) = set { it[K.quietCopy] = v }
    fun setAutoTailscale(v: Boolean) = set { it[K.autoTailscale] = v }
    fun setLiveLogMaxMb(v: Int) = set { it[K.liveLogMaxMb] = v }
    fun setLiveLogMaxHours(v: Int) = set { it[K.liveLogMaxHours] = v }
    fun setLiveLogBacklog(v: Boolean) = set { it[K.liveLogBacklog] = v }
    fun setLiveLogBuffers(v: Set<String>) = set { it[K.liveLogBuffers] = v }
    fun setLiveLogApps(v: Set<String>) = set { it[K.liveLogApps] = v }
    fun setLiveLogMyApps(v: Boolean) = set { it[K.liveLogMyApps] = v }
    fun setUseTrash(v: Boolean) = set { it[K.useTrash] = v }
    fun setRootTrash(v: Boolean) = set { it[K.rootTrash] = v }
    fun setAfterInstall(v: AfterInstall) = set { it[K.afterInstall] = v.name }
    fun setShowInPicker(v: Boolean) = set { it[K.showInPicker] = v }
    fun setPickerMode(v: PickerMode) = set { it[K.pickerMode] = v.name }
    fun setFoldersFirst(v: Boolean) = set { it[K.foldersFirst] = v }
    fun setDefaultSort(spec: SortSpec) = set { it[K.defaultSort] = spec.encode() }
    fun setViewMode(v: ViewMode) = set { it[K.view] = v.name }
    fun setRootEnabled(v: Boolean) = set { it[K.root] = v }
    fun setRootCardHidden(v: Boolean) = set { it[K.rootCardHidden] = v }
    fun setStorageCardStyle(v: StorageCardStyle) = set { it[K.storageCardStyle] = v.name }
    fun setCategoryView(v: CategoryViewStyle) = set { it[K.categoryView] = v.name }
    fun setSearchIndex(on: Boolean) = set { it[K.searchIndex] = on; it[K.searchIndexPrompted] = true }
    fun dismissIndexPrompt() = set { it[K.searchIndexPrompted] = true }
    /** Index off and the opt-in question unanswered, as on a fresh install. */
    fun resetSearchIndex() = set { it[K.searchIndex] = false; it.remove(K.searchIndexPrompted) }
    fun setSearchIndexSystem(v: Boolean) = set { it[K.searchIndexSystem] = v }
    fun setSearchIndexNetwork(fsId: String, on: Boolean) = set { p ->
        val left = p[K.searchIndexNetwork].orEmpty().let { if (on) it + fsId else it - fsId }
        if (left.isEmpty()) p.remove(K.searchIndexNetwork) else p[K.searchIndexNetwork] = left
    }
    fun setDualPane(v: Boolean) = set { it[K.dualPane] = v }
    fun setPaneStacked(v: Boolean) = set { it[K.paneStacked] = v }
    fun setPanesSwapped(v: Boolean) = set { it[K.panesSwapped] = v }
    fun setPaneSplit(v: Float) = set { it[K.paneSplit] = v }
    fun setNavHaptics(v: Boolean) = set { it[K.navHaptics] = v }
    fun setDockSide(v: Boolean) = set { it[K.dockSide] = v }
    fun setBackupsTab(v: Boolean) = set { it[K.backupsTab] = v }
    fun setAutoUpdateCheck(v: Boolean) = set { it[K.autoUpdateCheck] = v }
    fun setUpdatePrereleases(v: Boolean) = set { it[K.updatePrereleases] = v }
    fun setStartFolder(loc: FsLocation?) = set { if (loc == null) it.remove(K.startFolder) else it[K.startFolder] = SearchExclusions.encode(loc) }
    fun setBuiltInViewer(v: Boolean) = set { it[K.builtInViewer] = v }
    fun setTextEditor(v: Boolean) = set { it[K.textEditor] = v }
    fun setTextWrap(v: Boolean) = set { it[K.textWrap] = v }
    fun setPdfViewer(v: Boolean) = set { it[K.pdfViewer] = v }
    fun setAudioPlayer(v: Boolean) = set { it[K.audioPlayer] = v }
    fun setVideoPlayer(v: Boolean) = set { it[K.videoPlayer] = v }
    fun setVideoSwipeControls(v: Boolean) = set { it[K.videoSwipeControls] = v }

    /** Files ending in [ext] open with [choice]; null: back to the built-in viewers and the system's default. */
    fun setDefaultApp(ext: String, choice: OpenChoice?) = set { p ->
        val map = p.defaultApps().toMutableMap()
        if (choice == null) map.remove(ext) else map[ext] = choice
        if (map.isEmpty()) p.remove(K.defaultApps) else p[K.defaultApps] = json.encodeToString(defaultAppsSerializer, map)
    }

    fun clearDefaultApps() = set { it.remove(K.defaultApps) }

    private val sourceLinksSerializer = MapSerializer(String.serializer(), String.serializer())

    private fun Preferences.sourceLinks(): Map<String, String> =
        this[K.sourceLinks]?.let { runCatching { json.decodeFromString(sourceLinksSerializer, it) }.getOrNull() }.orEmpty()

    /** The source link for [key] ("module:<id>" or "lsposed:<package>"); null or blank: found by itself again. */
    fun setSourceLink(key: String, url: String?) = set { p ->
        val map = p.sourceLinks().toMutableMap()
        if (url.isNullOrBlank()) map.remove(key) else map[key] = url.trim()
        if (map.isEmpty()) p.remove(K.sourceLinks) else p[K.sourceLinks] = json.encodeToString(sourceLinksSerializer, map)
    }

    fun setProjectFolders(folders: List<String>) = set { p ->
        val clean = folders.map { it.trimEnd('/').ifEmpty { "/" } }.toSet()
        if (clean.isEmpty()) p.remove(K.projectFolders) else p[K.projectFolders] = clean
    }

    /** Every stored value, for a settings export. */
    suspend fun snapshot(): Map<String, Any> = store.data.first().asMap().mapKeys { it.key.name }

    /**
     * Replaces the stored values with [values] (from an export), keeping the ones in [keep]
     * (things tied to this device, like the root grant).
     */
    suspend fun restore(values: Map<String, Any>, keep: Set<String>) {
        store.edit { p ->
            val kept = p.asMap().filterKeys { it.name in keep }
            p.clear()
            values.filterKeys { it !in keep }.forEach { (k, v) -> p.putAny(k, v) }
            kept.forEach { (k, v) -> p.putAny(k.name, v) }
        }
    }

    /** The categories Home shows, in this order (keys as in [CategoryRef.key]). */
    fun setCategoryOrder(keys: List<String>) = set { it[K.categoryOrder] = keys.joinToString("\n") }

    /** The order of Home's sections (keys as in HomeLayout). */
    fun setHomeSections(keys: List<String>) = set { it[K.homeSections] = keys.joinToString("\n") }

    /** The order of the rows in one of Home's sections. */
    fun setHomeRows(section: String, keys: List<String>) = set { p ->
        p[K.homeRows] = json.encodeToString(homeRowsSerializer, p.homeRows() + (section to keys))
    }

    /** Home's sections and their rows go back to the usual order (categories are reset on their own). */
    fun resetHomeLayout() = set { p ->
        p.remove(K.homeSections)
        p.remove(K.homeRows)
    }

    /** Updates the custom category with [cat]'s id, or adds [cat] at the end of Home's categories. */
    fun saveCustomCategory(cat: CustomCategory) = set { p ->
        val list = p.customCategories()
        val known = list.any { it.id == cat.id }
        p[K.customCategories] = json.encodeToString(customListSerializer, if (known) list.map { if (it.id == cat.id) cat else it } else list + cat)
        if (!known) p[K.categoryOrder] = ((p.categoryOrder() ?: CategoryLayout.defaultKeys) + CategoryRef.keyOf(cat.id)).joinToString("\n")
    }

    fun deleteCustomCategory(id: String) = set { p ->
        val left = p.customCategories().filterNot { it.id == id }
        if (left.isEmpty()) p.remove(K.customCategories) else p[K.customCategories] = json.encodeToString(customListSerializer, left)
        p.categoryOrder()?.let { order -> p[K.categoryOrder] = (order - CategoryRef.keyOf(id)).joinToString("\n") }
    }

    /** Adds [pair] at the end of Home's categories (or replaces the pair with its id). */
    fun savePanePair(pair: PanePair) = set { p ->
        val list = p.panePairs()
        val known = list.any { it.id == pair.id }
        p[K.panePairs] = json.encodeToString(pairListSerializer, if (known) list.map { if (it.id == pair.id) pair else it } else list + pair)
        if (!known) p[K.categoryOrder] = ((p.categoryOrder() ?: CategoryLayout.defaultKeys) + CategoryRef.pairKey(pair.id)).joinToString("\n")
    }

    fun deletePanePair(id: String) = set { p ->
        val left = p.panePairs().filterNot { it.id == id }
        if (left.isEmpty()) p.remove(K.panePairs) else p[K.panePairs] = json.encodeToString(pairListSerializer, left)
        p.categoryOrder()?.let { order -> p[K.categoryOrder] = (order - CategoryRef.pairKey(id)).joinToString("\n") }
    }

    /** Once: adds Logs to a Home order saved before it existed. Removing it later sticks. */
    fun offerLogsCategory() = set { p ->
        if (p[K.logsCategoryOffered] == true) return@set
        p[K.logsCategoryOffered] = true
        p.categoryOrder()?.takeIf { it.isNotEmpty() && Category.Logs.name !in it }
            ?.let { p[K.categoryOrder] = (it + Category.Logs.name).joinToString("\n") }
    }

    /** Home shows the default categories in their usual order again. Custom ones are kept, off Home. */
    fun resetCategories() = set { p ->
        // Saved pairs have no other way back onto Home, so they stay.
        val pairs = p.panePairs().map { CategoryRef.pairKey(it.id) }
        if (pairs.isEmpty()) p.remove(K.categoryOrder) else p[K.categoryOrder] = (CategoryLayout.defaultKeys + pairs).joinToString("\n")
    }

    fun addRecentSearch(q: String) {
        val t = q.trim().replace('\n', ' ')
        if (t.length < 2) return
        set {
            val old = it[K.recentSearches]?.split('\n')?.filter { s -> s.isNotBlank() } ?: emptyList()
            it[K.recentSearches] = (listOf(t) + old.filterNot { s -> s.equals(t, true) }).take(8).joinToString("\n")
        }
    }

    fun removeRecentSearch(q: String) = set {
        val old = it[K.recentSearches]?.split('\n')?.filter { s -> s.isNotBlank() } ?: emptyList()
        it[K.recentSearches] = old.filterNot { s -> s == q }.joinToString("\n")
    }

    fun clearRecentSearches() = set { it.remove(K.recentSearches) }

    /** Keep these out of search and the index. */
    fun excludeFromSearch(locations: List<FsLocation>) = set { p ->
        val old = p[K.searchExcluded].orEmpty()
        p[K.searchExcluded] = old + locations.map { SearchExclusions.encode(it.copy(path = SearchExclusions.clean(it.path))) }
    }

    /** Search [location] again (it, and what's inside it, unless excluded separately). */
    fun includeInSearch(location: FsLocation) = set { p ->
        val old = p[K.searchExcluded].orEmpty()
        val left = old.filterNot { s -> SearchExclusions.decode(s)?.let { SearchExclusions.same(it, location) } ?: true }.toSet()
        if (left.isEmpty()) p.remove(K.searchExcluded) else p[K.searchExcluded] = left
    }

    fun clearSearchExclusions() = set { it.remove(K.searchExcluded) }

    suspend fun setLinkedManager(pkg: String?) {
        store.edit { if (pkg.isNullOrBlank()) it.remove(K.linkedManager) else it[K.linkedManager] = pkg }
    }
}

private val Context.folderSortStore by preferencesDataStore("folder_sort")

/**
 * Sort orders the user picked for single folders (and categories), keyed by location.
 * Only differences from the default are stored.
 */
class FolderSortStore(context: Context, private val scope: CoroutineScope) {
    private val store = context.folderSortStore

    val orders: StateFlow<Map<String, SortSpec>> = store.data
        .map { p -> p.asMap().mapNotNull { (k, v) -> SortSpec.decode(v as? String)?.let { k.name to it } }.toMap() }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** In order, like [SettingsRepository]'s writes: quick successive picks must end on the last one. */
    private val edits = Channel<(MutablePreferences) -> Unit>(Channel.UNLIMITED).also { ch ->
        scope.launch { for (block in ch) store.edit(block) }
    }

    fun set(key: String, spec: SortSpec, default: SortSpec) {
        edits.trySend { if (spec == default) it.remove(stringPreferencesKey(key)) else it[stringPreferencesKey(key)] = spec.encode() }
    }

    fun reset(key: String) { edits.trySend { it.remove(stringPreferencesKey(key)) } }

    suspend fun snapshot(): Map<String, String> =
        store.data.first().asMap().mapNotNull { (k, v) -> (v as? String)?.let { k.name to it } }.toMap()

    suspend fun restore(values: Map<String, String>) {
        store.edit { p -> p.clear(); values.forEach { (k, v) -> p[stringPreferencesKey(k)] = v } }
    }
    fun resetAll() { edits.trySend { it.clear() } }
}

/** Stores a value read back from an export under the key type that matches it. */
@Suppress("UNCHECKED_CAST")
internal fun MutablePreferences.putAny(name: String, v: Any) {
    when (v) {
        is Boolean -> this[booleanPreferencesKey(name)] = v
        is String -> this[stringPreferencesKey(name)] = v
        is Int -> this[androidx.datastore.preferences.core.intPreferencesKey(name)] = v
        is Long -> this[androidx.datastore.preferences.core.longPreferencesKey(name)] = v
        is Float -> this[androidx.datastore.preferences.core.floatPreferencesKey(name)] = v
        is Double -> this[androidx.datastore.preferences.core.doublePreferencesKey(name)] = v
        is Set<*> -> this[stringSetPreferencesKey(name)] = v.filterIsInstance<String>().toSet()
    }
}
