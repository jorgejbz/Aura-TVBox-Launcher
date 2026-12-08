package com.jajua.aura;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.util.Log;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Aura 1.5.7: Xuper TV and Xuper GM replace Xuper (Magis TV) and Xuper Crystal Clear, once per box, by themselves.
 *
 * For each pair of {@link Favorites#XUPER_SWAPS}: the new app is downloaded from the "xupers" release and installed
 * ({@link XuperApps}, the file checked against SHA256SUMS.txt); only when it is really installed does it take the old
 * one's place in the person's Favorites and remote buttons, and then the old app is uninstalled. The old one is never
 * removed while the new one is missing, and never while another app is in front (it may be the one being watched):
 * only with Aura's home screen showing. Anything that fails (no internet, no space) is tried again later; a pair that
 * finished is not done again, so a new Xuper the person removes on purpose stays removed. A factory reset forgets it
 * and the swap runs again, which brings the new ones back over the old ones of the factory image.
 */
final class XuperSwap {
    private static final String TAG = "AuraXuperSwap";
    private static final String PREFS = "xuper_swap";
    private static final String LAST_TRY = "last_try";
    /** Not more often than this when the home screen comes back. */
    private static final long RETRY_MS = 10 * 60_000L;

    /** Aura's home screen is showing (HomeActivity between onStart and onStop). */
    static volatile boolean homeShown;
    private static volatile boolean running;

    private XuperSwap() {}

    static boolean allDone(Context c) {
        SharedPreferences p = prefs(c);
        for (String[] s : Favorites.XUPER_SWAPS) if (!p.getBoolean(s[1], false)) return false;
        return true;
    }

    /** True when a try is due: something left to do, and the last try was long enough ago (or {@code now}). */
    static boolean due(Context c, boolean now) {
        if (running || allDone(c)) return false;
        if (now || System.currentTimeMillis() - prefs(c).getLong(LAST_TRY, 0) > RETRY_MS) return true;
        // Only the removal of an old one is left (it waited for the home screen): no download, so right away.
        for (String[] s : Favorites.XUPER_SWAPS) {
            if (!prefs(c).getBoolean(s[1], false) && !installed(c, s[1])) return false;
        }
        return true;
    }

    /** Worker thread. True when every pair is done. */
    static boolean run(Context c) {
        synchronized (XuperSwap.class) {
            if (running) return false;
            running = true;
        }
        try {
            prefs(c).edit().putLong(LAST_TRY, System.currentTimeMillis()).apply();
            boolean all = true;
            for (String[] s : Favorites.XUPER_SWAPS) {
                if (prefs(c).getBoolean(s[1], false)) continue;
                if (!swap(c, s[0], s[1])) all = false;
            }
            return all;
        } finally {
            XuperApps.cleanup(c);
            running = false;
        }
    }

    private static boolean swap(Context c, String oldPkg, String newPkg) {
        XuperApps.Target t = XuperApps.target(newPkg);
        if (t == null) return false;
        if (!installed(c, newPkg)) {
            if (!install(c, t)) return false;
            XuperApps.grantStorage(c); // Its first start would otherwise ask for access to files.
        }
        // The new app is there: it takes the old one's place before the old one goes.
        Favorites.replace(c, oldPkg, newPkg);
        for (Map.Entry<Integer, String> k : KeyMap.all(c).entrySet()) {
            if (oldPkg.equals(k.getValue())) KeyMap.set(c, k.getKey(), newPkg);
        }
        if (installed(c, oldPkg)) {
            if (!homeShown) {
                Log.i(TAG, oldPkg + ": waiting for the home screen to remove it");
                return false;
            }
            String out = StaleSessions.runCommand(c, "pm uninstall " + oldPkg);
            Log.i(TAG, "pm uninstall " + oldPkg + ": " + (out == null ? "(no adb)" : out.trim()));
            if (installed(c, oldPkg)) return false;
        }
        prefs(c).edit().putBoolean(newPkg, true).apply();
        Log.i(TAG, oldPkg + " -> " + newPkg + " done");
        return true;
    }

    /** Downloads, checks and installs the new app without asking (Aura is a privileged app). */
    private static boolean install(Context c, XuperApps.Target t) {
        if (!XuperApps.enoughSpace(c)) {
            Log.w(TAG, t.pkg + ": not enough space");
            return false;
        }
        final XuperApps.Check check;
        try {
            check = XuperApps.download(c, t, null);
        } catch (XuperApps.Problem p) {
            Log.w(TAG, t.pkg + ": download " + p.getMessage());
            return false;
        }
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicInteger status = new AtomicInteger(PackageInstaller.STATUS_FAILURE);
        Installer.install(c, Collections.singletonList(check.apk), t.pkg, false, false, (st, message) -> {
            Log.i(TAG, t.pkg + ": install " + st + " " + message);
            status.set(st);
            done.countDown();
        });
        try {
            if (!done.await(10, TimeUnit.MINUTES)) return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return status.get() == PackageInstaller.STATUS_SUCCESS && installed(c, t.pkg);
    }

    private static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
