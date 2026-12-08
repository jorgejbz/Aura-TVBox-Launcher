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
 * Aura 1.5.8: Xuper X1X replaces Xuper GM (or Magis TV, on a box that never had Xuper GM).
 *
 * For each pair of {@link Favorites#XUPER_SWAPS}: the new app is downloaded from the "xupers" release and checked
 * against SHA256SUMS.txt ({@link XuperApps}); it takes the old one's place in the person's Favorites and remote
 * buttons; then (1.5.8) the old app is uninstalled first and the new one installed right after, so the box never has
 * both. That runs while Aura's usage guide is on screen after the update ({@link RecommendationsActivity} opens it
 * once for this), so by the time the person presses «Continuar» the new Xuper is ready. The old one is only removed
 * with Aura in front (home screen or guide), never while another app is (it may be the one being watched): if the
 * person left Aura during the download, the new one is installed first and the old one waits for the home screen.
 * Nothing is removed before the new file is downloaded and checked, so no internet never leaves the box without
 * either. Anything that fails (no internet, no space) is tried again later; a pair that finished is not done again,
 * so a new Xuper the person removes on purpose stays removed. A factory reset forgets it and the swap runs again,
 * which brings the new ones back over the old ones of the factory image.
 */
final class XuperSwap {
    private static final String TAG = "AuraXuperSwap";
    private static final String PREFS = "xuper_swap";
    private static final String LAST_TRY = "last_try";
    /** Not more often than this when the home screen comes back. */
    private static final long RETRY_MS = 10 * 60_000L;

    /** Aura's home screen is showing (HomeActivity between onStart and onStop). */
    static volatile boolean homeShown;
    /** Aura's usage guide is showing (RecommendationsActivity between onStart and onStop). */
    static volatile boolean guideShown;
    private static volatile boolean running;

    /** A swap is under way right now (the guide shows it). */
    static boolean running() {
        return running;
    }

    /** Aura is in front: an old Xuper can go, nobody is watching it. */
    private static boolean auraShown() {
        return homeShown || guideShown;
    }

    private XuperSwap() {}

    static boolean allDone(Context c) {
        for (String[] s : Favorites.XUPER_SWAPS) if (!done(c, s)) return false;
        return true;
    }

    /** The preference that marks a pair done: its third element, or (the pairs of 1.5.7) the new app's package. */
    private static String key(String[] s) {
        return s.length > 2 ? s[2] : s[1];
    }

    /**
     * The pair is done, or an earlier Aura already swapped its old app away (fourth element): then an old app found
     * on the box now was put back on purpose with "Reinstalar Xuper’s", and stays.
     */
    private static boolean done(Context c, String[] s) {
        SharedPreferences p = prefs(c);
        return p.getBoolean(key(s), false) || (s.length > 3 && p.getBoolean(s[3], false));
    }

    /** True when a try is due: something left to do, and the last try was long enough ago (or {@code now}). */
    static boolean due(Context c, boolean now) {
        if (running || allDone(c)) return false;
        if (now || System.currentTimeMillis() - prefs(c).getLong(LAST_TRY, 0) > RETRY_MS) return true;
        // Only the removal of an old one is left (it waited for the home screen): no download, so right away.
        for (String[] s : Favorites.XUPER_SWAPS) {
            if (!done(c, s) && !installed(c, s[1])) return false;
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
                if (done(c, s)) continue;
                if (!swap(c, s)) all = false;
            }
            return all;
        } finally {
            XuperApps.cleanup(c);
            running = false;
        }
    }

    private static boolean swap(Context c, String[] pair) {
        String oldPkg = pair[0], newPkg = pair[1];
        XuperApps.Target t = XuperApps.target(newPkg);
        if (t == null) return false;
        XuperApps.Check check = null;
        if (!installed(c, newPkg)) {
            check = download(c, t);
            if (check == null) return false; // Nothing removed: the box keeps the old one until the new one is here.
        }
        // The new app takes the old one's place in the person's row and buttons.
        Favorites.replace(c, oldPkg, newPkg);
        for (Map.Entry<Integer, String> k : KeyMap.all(c).entrySet()) {
            if (oldPkg.equals(k.getValue())) KeyMap.set(c, k.getKey(), newPkg);
        }
        // First the old ones go (only with Aura in front), then the new one is installed: this pair's old app and
        // any other one still waiting for the same new app (a box with Magis TV and Xuper GM both).
        if (check != null && auraShown()) {
            for (String[] s : Favorites.XUPER_SWAPS) {
                if (s[1].equals(newPkg) && (s == pair || !done(c, s)) && installed(c, s[0])) uninstall(c, s[0]);
            }
        }
        if (check != null) {
            if (!install(c, t, check)) return false;
            XuperApps.grantStorage(c); // Its first start would otherwise ask for access to files.
        }
        if (installed(c, oldPkg)) {
            // The person left Aura during the download: the old one waits for the home screen.
            if (!auraShown()) {
                Log.i(TAG, oldPkg + ": waiting for the home screen to remove it");
                return false;
            }
            if (!uninstall(c, oldPkg)) return false;
        }
        prefs(c).edit().putBoolean(key(pair), true).apply();
        Log.i(TAG, oldPkg + " -> " + newPkg + " done");
        return true;
    }

    /** True when the app is gone. */
    private static boolean uninstall(Context c, String pkg) {
        String out = StaleSessions.runCommand(c, "pm uninstall " + pkg);
        Log.i(TAG, "pm uninstall " + pkg + ": " + (out == null ? "(no adb)" : out.trim()));
        return !installed(c, pkg);
    }

    /** Downloads the new app and checks it against SHA256SUMS.txt; null if it could not. */
    private static XuperApps.Check download(Context c, XuperApps.Target t) {
        if (!XuperApps.enoughSpace(c)) {
            Log.w(TAG, t.pkg + ": not enough space");
            return null;
        }
        try {
            return XuperApps.download(c, t, null);
        } catch (XuperApps.Problem p) {
            Log.w(TAG, t.pkg + ": download " + p.getMessage());
            return null;
        }
    }

    /** Installs the checked file without asking (Aura is a privileged app). */
    private static boolean install(Context c, XuperApps.Target t, XuperApps.Check check) {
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
