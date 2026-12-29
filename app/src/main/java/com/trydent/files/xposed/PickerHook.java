package com.trydent.files.xposed;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.UserHandle;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * Optional LSPosed module (libxposed API 102), scope: system framework.
 *
 * <p>Android only ever offers its own document picker when an app asks for a file: its priority beats what
 * other apps may declare. This sends those requests to Trydent Files' PickActivity instead, and only while
 * that activity is enabled (Settings › Opening files › "When an app asks for a file"), so the setting takes
 * effect at once and the default changes nothing.
 *
 * <p>Left alone: requests naming an app, ones that expect no answer, other profiles, photo-only GET_CONTENT
 * (the photo picker), saving and choosing folders. Any error here means Android's usual picker.
 */
public class PickerHook extends XposedModule {
    static final String TAG = "TrydentPickHook";
    static final String PKG = "com.trydent.files";
    static final ComponentName PICKER = new ComponentName(PKG, PKG + ".PickActivity");

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        try {
            Class<?> atms = param.getClassLoader().loadClass("com.android.server.wm.ActivityTaskManagerService");
            Field contextField = atms.getDeclaredField("mContext");
            contextField.setAccessible(true);
            Method start = null;
            int intentAt = -1;
            // The overload every startActivityForResult goes through; the longest one, whatever this version adds to it.
            for (Method m : atms.getDeclaredMethods()) {
                if (!m.getName().equals("startActivityAsUser") || m.getReturnType() != int.class) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length < 10 || p[1] != String.class || p[3] != Intent.class || p[5] != IBinder.class) continue;
                if (start == null || p.length > start.getParameterCount()) { start = m; intentAt = 3; }
            }
            if (start == null) { log(Log.WARN, TAG, "startActivityAsUser not found; not hooked"); return; }
            final int at = intentAt;
            hook(start).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Intent sent = null;
                try {
                    List<Object> args = chain.getArgs();
                    Intent asked = (Intent) args.get(at);
                    // Cheap checks first: this runs for every activity start on the phone.
                    if (asked != null && args.get(5) != null) {
                        sent = redirect((Context) contextField.get(chain.getThisObject()), asked, (String) args.get(1));
                    }
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "left to Android's picker", t);
                    sent = null;
                }
                if (sent == null) return chain.proceed();
                Object[] changed = chain.getArgs().toArray();
                changed[at] = sent;
                return chain.proceed(changed);
            });
            log(Log.INFO, TAG, "file picker hook installed");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "install failed", t);
        }
    }

    /** The intent to start instead, or null to leave it as it is. */
    private Intent redirect(Context context, Intent asked, String caller) {
        Intent pick = asked;
        if (Intent.ACTION_CHOOSER.equals(asked.getAction())) {
            // A chooser around just a file request. One with entries of its own (a camera, say) stays.
            if (asked.hasExtra(Intent.EXTRA_INITIAL_INTENTS)) return null;
            pick = asked.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            if (pick == null) return null;
        }
        String action = pick.getAction();
        boolean get = Intent.ACTION_GET_CONTENT.equals(action);
        if (!get && !Intent.ACTION_OPEN_DOCUMENT.equals(action)) return null;
        if (pick.getComponent() != null || pick.getPackage() != null || pick.getSelector() != null) return null;
        if (PKG.equals(caller)) return null;
        if (UserHandle.getUserHandleForUid(Binder.getCallingUid()).hashCode() != 0) return null;
        if (get && !wantsFiles(pick)) return null;

        long id = Binder.clearCallingIdentity();
        try {
            // Throws when the activity is disabled (the setting is off) or the app is gone.
            context.getPackageManager().getActivityInfo(PICKER, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return null;
        } finally {
            Binder.restoreCallingIdentity(id);
        }
        return new Intent(pick).setComponent(PICKER);
    }

    /** False for photos and videos only, which have a picker of their own, and for things that aren't files (contacts). */
    private static boolean wantsFiles(Intent pick) {
        String[] types = pick.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        if (types == null || types.length == 0) types = new String[] {pick.getType()};
        for (String t : types) {
            if (t == null) return true;
            if (!t.startsWith("image/") && !t.startsWith("video/") && !t.startsWith("vnd.android.cursor")) return true;
        }
        return false;
    }
}
