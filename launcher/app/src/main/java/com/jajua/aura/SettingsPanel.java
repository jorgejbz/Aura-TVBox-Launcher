package com.jajua.aura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * "Ajustes": Aura's own side panel with the settings people actually use, most common first
 * (network, apps, storage, sound, time, language, restart, factory reset...), each opening the
 * matching TV settings panel. "Todos los ajustes" at the end opens the full TV settings menu.
 * Answers android.settings.SETTINGS through {@link SettingsRedirect} and the Ajustes tile.
 */
public final class SettingsPanel extends Activity {
    private static final String TAG = "AuraAjustes";
    private static final String TV = SettingsRedirect.TV;

    private SidePanel.Row network, storage, time, resolution;

    /** True when this device has the TV settings this panel opens. */
    static boolean available(Context c) {
        try {
            c.getPackageManager().getPackageInfo(TV, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        SidePanel p = SidePanel.show(this, getString(R.string.sp_title));
        p.setSubtitle(getString(R.string.sp_subtitle, version()));

        p.section(this, R.string.sp_sec_connection);
        network = p.row(this, icon(R.drawable.ic_network), getString(R.string.sp_network), null, null,
                v -> openTv(".connectivity.NetworkActivity"));

        p.section(this, R.string.sp_sec_apps);
        p.row(this, icon(R.drawable.ic_s_apps), getString(R.string.sp_apps), getString(R.string.sp_apps_sub), null,
                v -> openTv(".device.apps.AppsActivity"));
        storage = p.row(this, icon(R.drawable.ic_s_storage), getString(R.string.sp_storage), null, null,
                v -> openTv(".device.StorageResetActivity"));

        p.section(this, R.string.sp_sec_prefs);
        resolution = p.row(this, icon(R.drawable.ic_settings), getString(R.string.res_title), null, null,
                v -> open(new Intent(this, ResolutionActivity.class)));
        p.row(this, icon(R.drawable.ic_s_sound), getString(R.string.sp_sound), getString(R.string.sp_sound_sub), null,
                v -> openTv(".device.sound.SoundActivity"));
        time = p.row(this, icon(R.drawable.ic_s_time), getString(R.string.sp_time), null, null,
                v -> openTv(".system.DateTimeActivity"));
        p.row(this, icon(R.drawable.ic_s_language), getString(R.string.sp_language),
                capitalize(Locale.getDefault().getDisplayName()), null, v -> openTv(".system.LanguageActivity"));
        p.row(this, icon(R.drawable.ic_s_keyboard), getString(R.string.sp_keyboard), null, null,
                v -> openTv(".system.KeyboardActivity", ".inputmethod.KeyboardActivity"));
        if (tvScreen(".system.AccessibilityActivity", ".accessibility.AccessibilityActivity") != null) {
            p.row(this, icon(R.drawable.ic_s_accessibility), getString(R.string.sp_accessibility),
                    getString(R.string.sp_accessibility_sub), null, v -> openTv(".system.AccessibilityActivity", ".accessibility.AccessibilityActivity"));
        } else {
            // The Hi3798MV300 box only has it inside Android's own menu, but subtitles have their screen.
            p.row(this, icon(R.drawable.ic_s_accessibility), getString(R.string.sp_captions),
                    getString(R.string.sp_captions_sub), null, v -> openTv(".system.CaptionSetupActivity"));
        }

        p.section(this, R.string.sp_sec_system);
        p.row(this, icon(R.drawable.ic_s_restart), getString(R.string.sp_restart), getString(R.string.sp_restart_sub), null,
                v -> confirmRestart());
        p.row(this, icon(R.drawable.ic_s_reset), getString(R.string.sp_reset), getString(R.string.sp_reset_sub), null,
                v -> confirmReset());
        p.row(this, icon(R.drawable.ic_update), getString(R.string.sp_update), null, null,
                v -> open(new Intent(this, UpdateActivity.class)));
        p.row(this, icon(R.drawable.ic_settings), getString(R.string.sp_upgrade), getString(R.string.sp_upgrade_sub), null,
                v -> open(new Intent(this, SystemUpgradeActivity.class)));
        p.row(this, icon(R.drawable.ic_info), getString(R.string.sp_about), getString(R.string.sp_about_sub), null,
                v -> openTv(".about.AboutActivity"));
        p.row(this, icon(R.drawable.ic_settings), getString(R.string.sp_all), getString(R.string.sp_all_sub), null,
                v -> openTv(".MainSettings"));
        // Last of all: for the seller, before handing the box over (not something the owner needs).
        p.row(this, icon(R.drawable.ic_s_restart), getString(R.string.sp_client), getString(R.string.sp_client_sub), null,
                v -> confirmClient());

        network.view.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Coming back from a TV panel: the network, free space or time may have changed.
        network.setSub(networkState());
        long[] s = SystemInfo.storage();
        storage.setSub(getString(R.string.sp_storage_sub, SystemInfo.size(s[1]), SystemInfo.size(s[0])));
        resolution.setSub(Hdmi.AUTO.equals(Hdmi.choice(this)) ? getString(R.string.res_auto)
                : getString(R.string.res_manual));
        time.setSub(DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date())
                + "  ·  " + java.util.TimeZone.getDefault().getDisplayName(Locale.getDefault()));
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    // ------------------------------------------------------------ rows

    @SuppressWarnings("deprecation")
    private String networkState() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
        if (ni == null || !ni.isConnected()) return getString(R.string.sp_net_none);
        if (ni.getType() == ConnectivityManager.TYPE_ETHERNET) return getString(R.string.sp_net_cable);
        if (ni.getType() == ConnectivityManager.TYPE_WIFI) {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            WifiInfo wi = wm == null ? null : wm.getConnectionInfo();
            String ssid = wi == null ? null : wi.getSSID();
            if (ssid != null && ssid.length() > 1 && !ssid.contains("unknown ssid")) {
                return getString(R.string.sp_net_wifi, ssid.replace("\"", ""));
            }
            // Android 9+ hides the network name from apps without location access.
            return getString(R.string.sp_net_wifi_plain);
        }
        return ni.getTypeName();
    }

    private void confirmRestart() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.sp_restart_q)
                .setMessage(R.string.sp_restart_msg)
                .setPositiveButton(R.string.sp_restart_yes, (d, w) -> {
                    try {
                        ((PowerManager) getSystemService(POWER_SERVICE)).reboot(null);
                    } catch (SecurityException e) {
                        Log.w(TAG, "no REBOOT permission", e);
                        openTv(".about.AboutActivity"); // "Reiniciar" is there too.
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Factory reset, explained first and confirmed twice. Sends the same broadcast the TV settings'
     * own reset screen sends; without the MASTER_CLEAR permission it opens that screen instead.
     */
    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.sp_reset_q)
                .setMessage(R.string.sp_reset_msg)
                .setPositiveButton(R.string.sp_reset_next, (d, w) -> new AlertDialog.Builder(this)
                        .setTitle(R.string.sp_reset_q2)
                        .setMessage(R.string.sp_reset_msg2)
                        .setPositiveButton(R.string.sp_reset_yes, (d2, w2) -> factoryReset())
                        .setNegativeButton(android.R.string.cancel, null)
                        .show())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** For the seller: the next start is the owner's first start, without formatting (apps and updates stay). */
    private void confirmClient() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.sp_client_q)
                .setMessage(R.string.sp_client_msg)
                .setPositiveButton(R.string.sp_client_yes, (d, w) -> {
                    WelcomeActivity.markForClient(this);
                    int left = forgetWifi();
                    Log.i(TAG, "ready for the client; Wi-Fi networks not forgotten: " + left);
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.sp_client_done)
                            .setMessage(left > 0 ? getString(R.string.sp_client_done_wifi, left)
                                    : getString(R.string.sp_client_done_msg))
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Forgets every saved Wi-Fi network; returns how many Android refused to forget. */
    @SuppressWarnings("deprecation")
    private int forgetWifi() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm == null) return 0;
        int left = 0;
        try {
            java.util.List<android.net.wifi.WifiConfiguration> saved = wm.getConfiguredNetworks();
            if (saved == null) return 0;
            for (android.net.wifi.WifiConfiguration n : saved) {
                if (!wm.removeNetwork(n.networkId)) left++;
            }
            wm.saveConfiguration();
        } catch (SecurityException e) {
            Log.w(TAG, "Wi-Fi networks not forgotten", e);
            return 1;
        }
        return left;
    }

    private void factoryReset() {
        if (checkSelfPermission("android.permission.MASTER_CLEAR") != PackageManager.PERMISSION_GRANTED) {
            openTv(".device.StorageResetActivity");
            return;
        }
        Intent wipe = new Intent("android.intent.action.MASTER_CLEAR")
                .setPackage("android")
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("android.intent.extra.REASON", "Aura > Ajustes > Formatear");
        sendBroadcast(wipe);
    }

    // ------------------------------------------------------------ helpers

    /** The first of these TV settings screens that exists on this box (names differ between Android 7 and 9). */
    private void openTv(String... classes) {
        Intent i = tvScreen(classes);
        open(i != null ? i : new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(TV, TV + ".MainSettings")));
    }

    private Intent tvScreen(String... classes) {
        for (String cls : classes) {
            // Not Intent.resolveActivity: with a class name it answers yes without looking.
            ComponentName screen = new ComponentName(TV, TV + cls);
            try {
                getPackageManager().getActivityInfo(screen, 0);
                return new Intent(Intent.ACTION_MAIN).setComponent(screen);
            } catch (PackageManager.NameNotFoundException e) {
                // The next name.
            }
        }
        return null;
    }

    private void open(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(TAG, "cannot open " + i, e);
            startActivity(new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(TV, TV + ".MainSettings")));
        }
    }

    private android.graphics.drawable.Drawable icon(int res) {
        return getDrawable(res);
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.getDefault()) + s.substring(1);
    }
}
