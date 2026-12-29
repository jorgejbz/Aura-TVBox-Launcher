package com.jajua.aura;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Collections;

/**
 * Aura updates itself at night (from {@link AutoUpdateJob}, 03:00-05:59, same "Actualizar apps de
 * madrugada" switch), so customers always have the newest version without pressing anything. Only when Aura may
 * install silently (privileged). System improvements still pending do not hold it back (up to 1.6.4 they did, and
 * those boxes never updated by themselves): they restart the box, so they wait for the person's OK on their usual
 * notice. Worker thread.
 */
final class AuraSelfUpdate {
    private static final String TAG = "AuraNocturna";

    private AuraSelfUpdate() {}

    @SuppressWarnings("deprecation")
    static void tryAtNight(Context c) {
        if (!Installer.quiet(c)) return;
        File apk = new File(c.getCacheDir(), "Aura-nocturna.apk");
        try {
            JSONObject release = new JSONObject(new String(UpdateActivity.read(UpdateActivity.LATEST), "UTF-8"));
            String version = release.getString("tag_name").replaceFirst("^[vV]", "");
            PackageManager pm = c.getPackageManager();
            PackageInfo mine = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
            if (!UpdateActivity.isNewer(version, mine.versionName)) return;
            String url = UpdateActivity.assetUrl(release.getJSONArray("assets"));
            if (url == null) return;
            byte[] bytes = UpdateActivity.read(url);
            try (OutputStream out = new FileOutputStream(apk)) {
                out.write(bytes);
            }
            PackageInfo update = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
            if (update == null || !c.getPackageName().equals(update.packageName)
                    || update.versionCode <= mine.versionCode
                    || !UpdateActivity.sameSigner(update.signatures, mine.signatures)) {
                Log.w(TAG, "downloaded file is not a valid newer Aura");
                return;
            }
            Log.i(TAG, "installing Aura " + version);
            // This process ends when Android replaces it; the new Aura starts on the next screen use. It must not take
            // this for an update the person asked for, which installs the improvements and restarts at once.
            SystemUpgrade.setRanVersion(c, update.versionName);
            try {
                Installer.installAndWait(c, Collections.singletonList(apk), c.getPackageName(), 15);
            } finally {
                SystemUpgrade.setRanVersion(c, mine.versionName); // Still here: it was not installed.
            }
        } catch (Exception e) {
            Log.i(TAG, "no night update: " + e);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
        }
    }
}
