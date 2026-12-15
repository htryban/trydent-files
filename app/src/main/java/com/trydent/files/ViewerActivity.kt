package com.trydent.files

import android.content.ClipData
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.trydent.files.core.audio.AudioFiles
import com.trydent.files.core.open.ExternalOpen
import com.trydent.files.core.open.ExternalTarget
import com.trydent.files.core.open.ViewerEntries
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.video.VideoFiles
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.NavState
import com.trydent.files.ui.Navigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.Tab
import com.trydent.files.ui.audio.AudioPlayerHost
import com.trydent.files.ui.components.DoneToastHost
import com.trydent.files.ui.components.DoneToastState
import com.trydent.files.ui.pdf.PdfViewerScreen
import com.trydent.files.ui.text.TextEditorScreen
import com.trydent.files.ui.theme.TrydentTheme
import com.trydent.files.ui.video.VideoPip
import com.trydent.files.ui.video.VideoPlayerHost
import com.trydent.files.ui.viewer.PhotoViewerHost
import com.trydent.files.ui.viewer.Pictures
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How many viewer windows are open: the main window leaves the players to them (they share one player). */
object ExternalViewing {
    var count by mutableIntStateOf(0)
}

/** A folder or file in the main window that the viewer asked to be shown (see [MainActivity.EXTRA_SHOW]). */
object ShowRequest {
    class Show(val location: FsLocation, val folder: Boolean)
    val pending = kotlinx.coroutines.flow.MutableStateFlow<Show?>(null)
}

/**
 * Where "Open with" from other apps lands (the ViewerPhotos, ViewerVideo... aliases in the manifest): the
 * built-in viewers in a window of their own, without the file browser. It joins the caller's task, so
 * Back returns to the app that asked; started with a task of its own it gets one separate from the
 * browser's (taskAffinity), so the browser is never dragged along.
 *
 * Content Uris are read through ContentFileSystem for as long as this activity lives (Android's grant);
 * a Uri that maps to a real file on storage opens as that file, so the folder's other files, "Show in
 * folder" and delete work.
 */
class ViewerActivity : ComponentActivity() {
    private var doc by mutableStateOf<NavState?>(null)
    private var counted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val container = (application as TrydentApp).container
        installSplashScreen().setKeepOnScreenCondition { !container.settings.settings.value.loaded }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ExternalViewing.count++
        counted = true
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            TrydentTheme(settings.themeMode, settings.dynamicColor, settings.pureBlack) {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    ViewerContent()
                }
            }
        }
        // Rotation brings the same activity back with the same intent: the viewers still hold their state.
        if (savedInstanceState == null) lifecycleScope.launch { open(container, intent) }
    }

    @androidx.compose.runtime.Composable
    private fun ViewerContent() {
        val c = LocalAppContainer.current
        val snackbar = remember { SnackbarHostState() }
        val toast = remember { DoneToastState() }
        LaunchedEffect(Unit) { c.ops.messages.collect { snackbar.showSnackbar(it) } }
        LaunchedEffect(Unit) { c.ops.done.collect { toast.show(it) } }
        LaunchedEffect(Unit) {
            c.ops.undo.collect { offer ->
                snackbar.currentSnackbarData?.dismiss()
                if (snackbar.showSnackbar(offer.text, offer.label, withDismissAction = true) == androidx.compose.material3.SnackbarResult.ActionPerformed) offer.run()
            }
        }

        val nav = doc
        val openNow = c.viewer.session != null || c.video.active || c.audio.expanded || (nav != null && nav.panes[0].size > 1)
        // Closing the last viewer (Back, swipe down, the close button) closes the window.
        var started by remember { mutableStateOf(false) }
        LaunchedEffect(openNow) {
            if (openNow) started = true
            else if (started) { delay(260); finish() }
        }

        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                if (!openNow && !started) CircularProgressIndicator(Modifier.align(Alignment.Center))
                if (nav != null) {
                    val navigator = remember(nav) { Navigator(nav, 0) }
                    BackHandler(enabled = nav.panes[0].size > 1) { navigator.back() }
                    // "Show in folder" in the editor's menu browses to the folder: do that in the main window.
                    LaunchedEffect(nav) {
                        snapshotFlow { nav.panes[0].lastOrNull() }.collect { top ->
                            if (top is Route.Browse) showInMain(top.location, folder = true)
                        }
                    }
                    CompositionLocalProvider(LocalNavigator provides navigator) {
                        when (val top = nav.panes[0].lastOrNull()) {
                            is Route.PdfViewer -> PdfViewerScreen(top.location)
                            is Route.TextEditor -> TextEditorScreen(top.location)
                            else -> {}
                        }
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                    DoneToastHost(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
                }
                PhotoViewerHost(snackbar, toast, onShowInFolder = { showInMain(it, folder = false) })
                VideoPlayerHost(onShowInFolder = { showInMain(it, folder = false) })
                AudioPlayerHost(onShowInFolder = { showInMain(it, folder = false) })
            }
        }
    }

    private suspend fun open(c: AppContainer, intent: Intent) {
        val uri = ExternalOpen.uriOf(intent) ?: return fail("Nothing to open")
        val target = try {
            ExternalOpen.resolve(this, c, uri, intent.type)
        } catch (e: Exception) {
            return fail("Couldn't open the file: ${e.message ?: "it can't be read"}")
        }
        val s = c.settings.settings.first { it.loaded }
        val item = target.item
        val text = TextFiles.isText(item) || item.mimeType?.startsWith("text/") == true
        when {
            s.builtInViewer && Pictures.viewable(item) -> c.viewer.open(target.siblings, item)
            s.videoPlayer && VideoFiles.playable(item) -> c.video.open(target.siblings, item)
            s.audioPlayer && AudioFiles.playable(item) -> openAudio(c, target)
            s.pdfViewer && item.kind == FileKind.Pdf -> showDoc(Route.PdfViewer(item.location))
            s.textEditor && text -> showDoc(Route.TextEditor(item.location))
            else -> forward(intent)
        }
    }

    /**
     * The audio plays in PlaybackService, which outlives this window while Android's read grant for a
     * content Uri doesn't: such a file is copied to the cache first and played from there.
     */
    private suspend fun openAudio(c: AppContainer, t: ExternalTarget) {
        if (t.local) return c.audio.open(c.fileSystems, t.siblings, t.item)
        val copy = try {
            FileOpener.readableFile(this, c.fileSystems[t.item.location], t.item)
        } catch (e: Exception) {
            return fail("Couldn't read the file: ${e.message}")
        }
        val item = c.localFs.stat(copy.path)
        c.audio.open(c.fileSystems, listOf(item), item)
    }

    private fun showDoc(route: Route) {
        doc = NavState(
            Tab.Browse,
            // Home underneath: the screens' Back pops to it, which closes the window.
            listOf(mutableStateListOf(Route.Home, route), mutableStateListOf(Route.Home)),
            Tab.entries.filter { it != Tab.Browse }.associateWith { mutableStateListOf(it.root) },
            0,
        )
    }

    /** Not a type the built-in viewers take (or its viewer is off): hand it to another app, never back to this one. */
    private fun forward(original: Intent) {
        val uri = ExternalOpen.uriOf(original) ?: return fail("Nothing to open")
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, original.type ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        view.clipData = ClipData.newRawUri("", uri)
        val chooser = Intent.createChooser(view, "Open with")
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ViewerEntries.components(this))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        chooser.clipData = view.clipData
        try {
            startActivity(chooser)
        } catch (_: Exception) {
            Toast.makeText(this, "No app can open this file", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    private fun fail(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    /** The main window opens the folder (or the file's folder, scrolled to it) and this one closes. */
    private fun showInMain(location: FsLocation, folder: Boolean) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_SHOW, "${if (folder) "folder" else "file"}\n${location.fsId}\n${location.path}"),
        )
        finish()
    }

    // Picture-in-picture for the video player (see ui/video/VideoPip.kt), as in MainActivity.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        VideoPip.onUserLeaveHint(this, (application as TrydentApp).container.video)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        VideoPip.onModeChanged(this, (application as TrydentApp).container.video, isInPictureInPictureMode)
    }

    override fun onStop() {
        super.onStop()
        VideoPip.onStop(this, (application as TrydentApp).container.video)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (counted) { counted = false; ExternalViewing.count-- }
        if (isFinishing) {
            // The grant for a content Uri ends with this window: nothing may keep reading it. Music goes on from its copy.
            val c = (application as TrydentApp).container
            c.video.close()
            c.viewer.close()
            c.audio.expanded = false
        }
    }
}
