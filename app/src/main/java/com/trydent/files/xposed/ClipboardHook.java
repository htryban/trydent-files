package com.trydent.files.xposed;

import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.PersistableBundle;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * Optional LSPosed module (libxposed API 102), scope: System UI.
 *
 * <p>System UI pops up its clipboard overlay ("Copied") for every new clip and only lets the adb shell
 * opt out. When Trydent Files exports a copy to the system clipboard it marks the clip with
 * {@link #QUIET}; this hook skips the overlay for exactly those clips, so other apps keep theirs.
 * Without the module (or with the setting off) nothing changes.
 */
public class ClipboardHook extends XposedModule {
    static final String TAG = "TrydentClipHook";
    static final String PKG = "com.trydent.files";
    /** Must match OperationsManager.CLIP_QUIET. */
    static final String QUIET = "com.trydent.files.QUIET";
    static final String SYSTEMUI = "com.android.systemui";

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!SYSTEMUI.equals(param.getPackageName()) || !param.isFirstPackage()) return;
        try {
            Class<?> listener = param.getClassLoader().loadClass("com.android.systemui.clipboardoverlay.ClipboardListener");
            Method changed = listener.getDeclaredMethod("onPrimaryClipChanged");
            Field managerField = null;
            for (Field f : listener.getDeclaredFields()) {
                if (ClipboardManager.class.isAssignableFrom(f.getType())) { managerField = f; break; }
            }
            if (managerField == null) { log(Log.WARN, TAG, "no ClipboardManager field; not hooked"); return; }
            managerField.setAccessible(true);
            final Field manager = managerField;
            hook(changed)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (isQuiet((ClipboardManager) manager.get(chain.getThisObject()))) return null;
                        return chain.proceed();
                    });
            log(Log.INFO, TAG, "clipboard overlay hook installed");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "install failed", t);
        }
    }

    private static boolean isQuiet(ClipboardManager cm) {
        if (cm == null) return false;
        try {
            // Only our own clips: the source is set by the clipboard service, so other apps can't borrow the mark.
            Method source = ClipboardManager.class.getMethod("getPrimaryClipSource");
            if (!PKG.equals(source.invoke(cm))) return false;
            ClipDescription d = cm.getPrimaryClipDescription();
            PersistableBundle extras = d == null ? null : d.getExtras();
            return extras != null && extras.getBoolean(QUIET, false);
        } catch (Throwable t) {
            return false;
        }
    }
}
