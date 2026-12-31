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
 * Aura 1.6: Xuper GM comes back next to Xuper X1X, in its developer's new build ({@link #ADDS}).
 * Aura 1.6.2: the Xupers on the box are kept on the release's builds ({@link #builds}), so a new build of an app reaches
 * the boxes by replacing its file in the "xupers" release, with no new Aura.
 * Aura 1.6.3: Xuper GM moved to a new package ({@link #MOVES}): only a box that has the old one gets the new one.
 * Aura 1.6.4: Telelatino GM replaces XuperAmigOnlyTV, which stopped working (the last pair of the list).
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

    /**
     * 1.6.6: the app being downloaded or installed right now, or null. The guide shows it: the check of every
     * {@link #BUILDS_MS} also runs here, and with nothing to install it must say nothing.
     */
    private static volatile String working;

    static String working() {
        return working;
    }

    static boolean running() {
        return running;
    }

    /** 1.6.6: the Aura version whose {@link AppsNoticeActivity} was already settled (shown, or nothing to update). */
    private static final String NOTICE = "notice_version";
    /** Until then (elapsedRealtime) the builds wait for that notice, so they are not replaced before it shows. */
    private static volatile long holdUntil;

    /** Aura is new on this box since the last notice: the builds are held for it, 20 minutes at most. */
    static boolean noticeDue(Context c) {
        if (SystemInfo.auraVersion(c).equals(prefs(c).getString(NOTICE, null))) return false;
        holdUntil = android.os.SystemClock.elapsedRealtime() + 20 * 60_000L;
        return true;
    }

    /** {@code later}: the person said «Después»: the usual check, {@link #BUILDS_MS} from now. Else, right away. */
    static void noticeDone(Context c, boolean later) {
        holdUntil = 0;
        prefs(c).edit().putString(NOTICE, SystemInfo.auraVersion(c))
                .putLong(LAST_BUILDS, later ? System.currentTimeMillis() : 0).apply();
    }

    /** Names of the installed apps with another build in the release; null without internet. Worker thread. */
    static java.util.List<String> outdated(Context c) {
        String sums = XuperApps.publishedSums();
        if (sums == null) return null;
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String pkg : BUILDS) {
            XuperApps.Target t = XuperApps.target(pkg);
            if (t == null || !installed(c, pkg)) continue;
            String want = XuperApps.expectedHash(sums, t.file);
            if (want == null || want.equalsIgnoreCase(prefs(c).getString(SKIP + pkg, null))) continue;
            if (!current(c, pkg, want)) out.add(c.getString(t.label));
        }
        return out;
    }

    /** Aura is in front: an old Xuper can go, nobody is watching it. */
    private static boolean auraShown() {
        return homeShown || guideShown;
    }

    private XuperSwap() {}

    /**
     * 1.6: apps that must be on the box, with no old one to remove: {package, preference that marks it done}. Xuper
     * X1X (a box still on 1.5.7, whose Magis TV pair was already done, never got it) and Xuper GM (1.5.8 removed it).
     * Installed once: one the person removes later stays removed.
     */
    static final String[][] ADDS = {
            {XuperApps.X1X_PKG, "x1x_added_16"},
            {XuperApps.GM_PKG, "gm_added_16"},
    };
    /**
     * 1.6.3: apps whose developer moved them to a new package: {old, new, preference that marks it done}. Unlike
     * {@link Favorites#XUPER_SWAPS}, only a box that still has the old one gets the new one (in the old one's place in
     * Favorites and the remote buttons), so a Xuper GM the person removed does not come back.
     */
    static final String[][] MOVES = {
            {XuperApps.OLD_GM_PKG, XuperApps.GM_PKG, "gm_moved_163"},
    };
    /**
     * 1.6.2: the Xupers kept on the release's build. New builds often keep the version of the old one, so the installed
     * file is compared with the published hash, not the version.
     */
    static final String[] BUILDS = {XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG,
            XuperApps.TELELATINO_PKG};
    /** When the builds last matched the release; checked again after {@link #BUILDS_MS}. */
    private static final String LAST_BUILDS = "last_builds";
    private static final long BUILDS_MS = 6 * 3600_000L;
    /** + package: a published hash not to try again (other signer, older version, or failed {@link #MAX_FAILS} times). */
    private static final String SKIP = "skip_";
    /** + package: "hash:count" of failed installs of that hash. */
    private static final String FAILS = "fails_";
    private static final int MAX_FAILS = 3;
    /**
     * 1.6.6: apps that also update themselves (their developer's builds "GM 1.01" on), keeping version and signer.
     * Once the published build has been on the box ({@link #APPLIED}), another file is the app's own newer build:
     * putting the published one back would undo it, and the app would ask again, for ever. A new published build is
     * applied as always.
     */
    private static final java.util.List<String> SELF_UPDATING =
            java.util.Arrays.asList(XuperApps.GM_PKG, XuperApps.TELELATINO_PKG);
    /** + package: the last published hash seen installed on this box. */
    private static final String APPLIED = "applied_";

    /** The installed app needs nothing: it is the published file, or a newer one it installed itself. Reads the APK. */
    static boolean current(Context c, String pkg, String want) {
        if (want == null) return false;
        SharedPreferences p = prefs(c);
        if (want.equalsIgnoreCase(XuperApps.installedHash(c, pkg))) {
            if (!want.equalsIgnoreCase(p.getString(APPLIED + pkg, null))) p.edit().putString(APPLIED + pkg, want).apply();
            return true;
        }
        return SELF_UPDATING.contains(pkg) && want.equalsIgnoreCase(p.getString(APPLIED + pkg, null));
    }
    private static final String HAD_AMIGONLY = "had_amigonly";

    static boolean hadAmigOnly(Context c) {
        return prefs(c).getBoolean(HAD_AMIGONLY, false);
    }

    /** The swaps and adds are done (the builds check never ends: it runs every {@link #BUILDS_MS}). */
    static boolean allDone(Context c) {
        for (String[] s : Favorites.XUPER_SWAPS) if (!done(c, s)) return false;
        SharedPreferences p = prefs(c);
        for (String[] m : MOVES) if (!p.getBoolean(m[2], false)) return false;
        for (String[] a : ADDS) if (!p.getBoolean(a[1], false)) return false;
        return true;
    }

    private static boolean buildsDue(Context c) {
        if (android.os.SystemClock.elapsedRealtime() < holdUntil) return false;
        return System.currentTimeMillis() - prefs(c).getLong(LAST_BUILDS, 0) > BUILDS_MS;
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
        if (running) return false;
        boolean retry = now || System.currentTimeMillis() - prefs(c).getLong(LAST_TRY, 0) > RETRY_MS;
        if (allDone(c)) return retry && buildsDue(c);
        if (retry) return true;
        // Only the removal of an old one is left (it waited for the home screen): no download, so right away.
        for (String[] s : Favorites.XUPER_SWAPS) {
            if (!done(c, s) && !installed(c, s[1])) return false;
        }
        for (String[] m : MOVES) {
            if (!prefs(c).getBoolean(m[2], false) && installed(c, m[0]) && !installed(c, m[1])) return false;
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
            SharedPreferences p = prefs(c);
            for (String[] m : MOVES) {
                if (p.getBoolean(m[2], false)) continue;
                if (!installed(c, m[0])) p.edit().putBoolean(m[2], true).apply(); // Nothing to move.
                else if (!swap(c, m)) all = false;
            }
            for (String[] a : ADDS) {
                if (p.getBoolean(a[1], false)) continue;
                if (add(c, a[0])) p.edit().putBoolean(a[1], true).apply();
                else all = false;
            }
            if (buildsDue(c)) {
                if (builds(c)) p.edit().putLong(LAST_BUILDS, System.currentTimeMillis()).apply();
                else all = false;
            }
            return all;
        } finally {
            XuperApps.cleanup(c);
            working = null;
            running = false;
        }
    }

    private static boolean swap(Context c, String[] pair) {
        String oldPkg = pair[0], newPkg = pair[1];
        // The guide tells whoever had XuperAmigOnlyTV that Telelatino GM is there in its place.
        if (Favorites.AMIGONLY.equals(oldPkg) && installed(c, oldPkg)) prefs(c).edit().putBoolean(HAD_AMIGONLY, true).apply();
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

    /** 1.6: installs the app if it is missing. True when it is on the box. */
    private static boolean add(Context c, String pkg) {
        if (installed(c, pkg)) return true;
        XuperApps.Target t = XuperApps.target(pkg);
        if (t == null) return false;
        XuperApps.Check check = download(c, t);
        if (check == null || !install(c, t, check)) return false;
        XuperApps.grantStorage(c);
        Log.i(TAG, pkg + " added");
        return true;
    }

    /**
     * 1.6.2: each Xuper of {@link #BUILDS} on the box is the release's file. One whose file differs from the published
     * hash is replaced over (same signer: an update that keeps its data), only with Aura in front, so nobody is
     * watching it. One with another signer or a newer version (the person updated it) is left alone, and so is a
     * build that failed to install {@link #MAX_FAILS} times. Apps not on the box are not added here. True when every
     * one is settled (false: no internet, Aura not in front, or a failure: tried again later).
     */
    private static boolean builds(Context c) {
        String sums = XuperApps.publishedSums();
        if (sums == null) return false;
        SharedPreferences p = prefs(c);
        boolean ok = true;
        for (String pkg : BUILDS) {
            XuperApps.Target t = XuperApps.target(pkg);
            if (t == null || !installed(c, pkg)) continue;
            String want = XuperApps.expectedHash(sums, t.file);
            if (want == null || want.equalsIgnoreCase(p.getString(SKIP + pkg, null))) continue;
            if (current(c, pkg, want)) continue;
            if (!auraShown()) {
                ok = false;
                continue;
            }
            XuperApps.Check check = download(c, t);
            if (check == null) {
                ok = false;
                continue;
            }
            if (!check.sameSigner || check.downgrade()) {
                Log.w(TAG, pkg + ": published build not applied (" + (check.sameSigner ? "older" : "other signer") + ")");
                p.edit().putString(SKIP + pkg, want).apply();
                continue;
            }
            if (!auraShown() || !install(c, t, check)) {
                // Left Aura during the download (later), or the install failed (counted, given up after a few).
                if (auraShown()) failed(p, pkg, want);
                ok = false;
                continue;
            }
            p.edit().remove(FAILS + pkg).apply();
            Log.i(TAG, pkg + ": release build installed");
        }
        int left = 0;
        for (String pkg : BUILDS) {
            XuperApps.Target t = XuperApps.target(pkg);
            if (t == null || !installed(c, pkg)) continue;
            String want = XuperApps.expectedHash(sums, t.file);
            if (want != null && !current(c, pkg, want)) left++;
        }
        setPending(c, left);
        return ok;
    }

    /** Installed Xupers whose file is not the release's (the home tile shows the number). */
    private static final String PENDING = "pending";

    static int pending(Context c) {
        return prefs(c).getInt(PENDING, 0);
    }

    static void setPending(Context c, int n) {
        prefs(c).edit().putInt(PENDING, n).apply();
    }

    private static void failed(SharedPreferences p, String pkg, String hash) {
        String prev = p.getString(FAILS + pkg, "");
        int n = prev.startsWith(hash + ":") ? Integer.parseInt(prev.substring(hash.length() + 1)) + 1 : 1;
        SharedPreferences.Editor e = p.edit().putString(FAILS + pkg, hash + ":" + n);
        if (n >= MAX_FAILS) e.putString(SKIP + pkg, hash);
        e.apply();
        Log.w(TAG, pkg + ": install failed (" + n + ")");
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
        working = c.getString(t.label);
        try {
            return XuperApps.download(c, t, null);
        } catch (XuperApps.Problem p) {
            working = null;
            Log.w(TAG, t.pkg + ": download " + p.getMessage());
            return null;
        }
    }

    /** Installs the checked file without asking (Aura is a privileged app). */
    private static boolean install(Context c, XuperApps.Target t, XuperApps.Check check) {
        working = c.getString(t.label);
        try {
            if (!installNow(c, t, check)) return false;
            // Noted at once, not at the end of the check: the app may update itself, or the box be switched off, before.
            String hash = XuperApps.installedHash(c, t.pkg);
            if (hash != null) prefs(c).edit().putString(APPLIED + t.pkg, hash).commit();
            return true;
        } finally {
            working = null;
        }
    }

    private static boolean installNow(Context c, XuperApps.Target t, XuperApps.Check check) {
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
