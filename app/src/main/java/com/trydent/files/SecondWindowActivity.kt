package com.trydent.files

import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.AppWindows

/** The file browser on the device's other screen, next to [MainActivity] on the first (see [AppWindows]). */
class SecondWindowActivity : MainActivity() {
    override val windowId get() = AppWindows.SECOND
    override val startAt: FsLocation?
        get() = intent?.getStringExtra(EXTRA_START)?.split('\n', limit = 2)?.takeIf { it.size == 2 }?.let { FsLocation(it[0], it[1]) }

    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {}
        // The other screen went away: Android would move this window on top of the main one.
        override fun onDisplayRemoved(displayId: Int) {
            if (AppWindows.otherDisplay(this@SecondWindowActivity, AppWindows.displayOf(this@SecondWindowActivity)) == null) finishAndRemoveTask()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppWindows.onSecondCreated { finishAndRemoveTask() }
        getSystemService(DisplayManager::class.java).registerDisplayListener(displays, Handler(Looper.getMainLooper()))
    }

    override fun onDestroy() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displays)
        if (isFinishing) AppWindows.onSecondFinished((application as TrydentApp).container)
        super.onDestroy()
    }

    companion object {
        /** "<fsId>\n<path>": the folder to open in. */
        const val EXTRA_START = "start_location"
    }
}
