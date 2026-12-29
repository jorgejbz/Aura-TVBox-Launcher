package com.jajua.aura;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * The chip's temperature, watched every 30 s from the button service (always running, also during videos).
 *
 * Measured on an RK3228A (2026-12-03): the chip resets itself at 120 °C (tsadc "ht-temp"), and the firmware has no
 * other brake that helps: the only one slows the processor, which is already at its lowest during a video. 1080p
 * video went 77 → 109 °C in 10 minutes and kept climbing. Worse, the storage (eMMC) gives up before that: around
 * 109-112 °C it stopped answering (mmcblk0 error -110, I/O errors on userdata) and the kernel panicked ("EXT4-fs
 * panic"), and the next boot had to repair three partitions. So heat also risks the box's data. Idle on the home
 * screen the box cooled 112 → 48 °C in 19 minutes. Aura warns early (a small banner over any app), and after a
 * reset that happened hot it says so on the home screen instead of leaving the person guessing.
 */
final class HeatGuard {
    private static final String TAG = "AuraCalor";
    private static final String[] SENSORS = {
            "/sys/devices/11150000.tsadc/temp0_input",       // Rockchip RK322x (°C)
            "/proc/msp/pm_cpu",                               // HiSilicon: "Tsensor: temperature = 86 degree"
            "/sys/class/thermal/thermal_zone0/temp",          // most chips (m°C)
            "/sys/class/hwmon/hwmon0/temp1_input",
            "/sys/devices/virtual/thermal/thermal_zone0/temp"};
    /** Warn here: a few minutes of video before the storage starts failing (~109-112 °C). */
    static final int WARN = 105;
    /** Second, stronger banner: the storage may stop answering any moment. */
    static final int URGENT = 110;
    /** A reset with the last reading at least this hot counts as a heat reset (readings are 30 s apart). */
    static final int RESET_HOT = 104;
    private static final long PERIOD_MS = 30_000;
    private static final long WARN_EVERY_MS = 10 * 60_000L, URGENT_EVERY_MS = 3 * 60_000L;
    private static final String PREFS = "heat";

    private static String sensor;
    private static boolean searched;

    private HeatGuard() {}

    /** Degrees Celsius, or -1 when this box has no readable sensor. */
    static synchronized int temperature() {
        // Tests only: `setprop persist.aura.calor.prueba 110` pretends that reading (empty = the real sensor).
        String fake = SystemInfo.prop("persist.aura.calor.prueba").trim();
        if (!fake.isEmpty()) {
            try {
                return Integer.parseInt(fake);
            } catch (NumberFormatException ignored) {
                // Not a number: the real sensor.
            }
        }
        if (!searched) {
            searched = true;
            for (String s : SENSORS) {
                if (read(s) > 0) {
                    sensor = s;
                    break;
                }
            }
        }
        return sensor == null ? -1 : read(sensor);
    }

    private static int read(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String line = r.readLine();
            while (line != null && path.startsWith("/proc/msp/") && !line.contains("temperature =")) line = r.readLine();
            if (line == null) return -1;
            if (path.startsWith("/proc/msp/")) line = line.replaceAll(".*temperature = (\\d+).*", "$1");
            int v = Integer.parseInt(line.trim());
            if (v > 1000) v = Math.round(v / 1000f);
            return v > 0 && v < 200 ? v : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * Worker thread. Waits (reading every 30 s, at most maxWaitMs) until the chip is below limit °C; true when it
     * is, or when the box has no sensor. Heavy work goes after this: on a box that idles at 85-88 °C, the work
     * right after updating 1.3.1 → 1.5.1 (system improvements, two restarts, copying Aura to /system) took it to
     * 114 °C and it reset itself (a test box, 2026-12-04).
     */
    static boolean waitCool(int limit, long maxWaitMs) {
        long until = SystemClock.elapsedRealtime() + maxWaitMs;
        while (true) {
            int t = temperature();
            if (t < 0 || t < limit) return true;
            if (SystemClock.elapsedRealtime() >= until) {
                Log.i(TAG, "still " + t + " °C: heavy work postponed");
                return false;
            }
            Log.i(TAG, t + " °C: waiting below " + limit + " °C before heavy work");
            try {
                Thread.sleep(PERIOD_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** The highest reading since the box was switched on (Sistema shows it). */
    static int maxThisBoot(Context c) {
        SharedPreferences p = prefs(c);
        return p.getInt("boot", -2) == BoxCare.bootCount(c) ? p.getInt("max", -1) : -1;
    }

    /**
     * Called once per boot from the home screen: the reading kept just before this boot. True when the box
     * restarted while it was {@link #RESET_HOT} or hotter, i.e. the chip's own heat reset. Returns that reading.
     */
    static int hotResetBeforeThisBoot(Context c) {
        SharedPreferences p = prefs(c);
        int boot = BoxCare.bootCount(c);
        if (boot < 0 || p.getInt("checked_boot", -1) == boot) return -1;
        int last = p.getInt("last", -1), lastBoot = p.getInt("boot", -2);
        if (lastBoot == boot) {
            // The watcher already wrote this boot's first reading: it kept the previous boot's aside.
            last = p.getInt("prev_last", -1);
            lastBoot = p.getInt("prev_boot", -2);
        }
        p.edit().putInt("checked_boot", boot).apply();
        // The previous boot's last reading (boot counts go up by one per switch-on).
        return lastBoot == boot - 1 && last >= RESET_HOT ? last : -1;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- the watcher (in KeyMapService)

    /** One per process, started by the button service. */
    static final class Watcher {
        private final Context ctx;
        private final WindowManager wm;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final android.os.HandlerThread thread = new android.os.HandlerThread("aura-calor");
        private Handler bg;
        private long lastWarn = -WARN_EVERY_MS, lastUrgent = -URGENT_EVERY_MS;
        private View banner;
        private final Runnable hide = this::hideBanner;
        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                check();
                if (bg != null) bg.postDelayed(this, PERIOD_MS);
            }
        };

        /** {@code wm} must come from the accessibility service, so its overlay needs no extra permission. */
        Watcher(Context service, WindowManager wm) {
            this.ctx = service;
            this.wm = wm;
        }

        void start() {
            if (temperature() < 0) {
                Log.i(TAG, "no temperature sensor");
                return;
            }
            thread.start();
            bg = new Handler(thread.getLooper());
            bg.postDelayed(tick, 5_000);
        }

        void stop() {
            if (bg != null) bg.removeCallbacksAndMessages(null);
            bg = null;
            thread.quitSafely();
            main.post(this::hideBanner);
        }

        private void check() {
            int t = temperature();
            if (t < 0) return;
            SharedPreferences p = prefs(ctx);
            int boot = BoxCare.bootCount(ctx);
            int max = p.getInt("boot", -2) == boot ? Math.max(p.getInt("max", -1), t) : t;
            // Written every 30 s while warm (it is what tells a heat reset apart afterwards); cool readings
            // only when they change the saved values by much, to spare the flash.
            int last = p.getInt("last", -1), savedBoot = p.getInt("boot", -2);
            if (savedBoot != boot) {
                // First reading of this boot: keep the previous boot's last reading for the home screen's check.
                p.edit().putInt("prev_last", last).putInt("prev_boot", savedBoot)
                        .putInt("last", t).putInt("boot", boot).putInt("max", max).commit();
            } else if (t >= 95 || Math.abs(t - last) >= 5) {
                p.edit().putInt("last", t).putInt("max", max).commit();
            }
            long now = SystemClock.elapsedRealtime();
            if (t >= URGENT && now - lastUrgent >= URGENT_EVERY_MS) {
                lastUrgent = now;
                lastWarn = now;
                Log.w(TAG, t + " °C: urgent banner");
                main.post(() -> showBanner(t, true));
            } else if (t >= WARN && t < URGENT && now - lastWarn >= WARN_EVERY_MS) {
                lastWarn = now;
                Log.w(TAG, t + " °C: banner");
                main.post(() -> showBanner(t, false));
            }
        }

        /** A small card at the top right, over whatever is on screen; never takes the focus or the keys. */
        private void showBanner(int t, boolean urgent) {
            hideBanner();
            Ui.init(ctx);
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(Ui.u(18), Ui.u(14), Ui.u(18), Ui.u(14));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.uf(16));
            bg.setColor(0xF0141218);
            bg.setStroke(Math.max(1, Ui.u(1.5f)), urgent ? 0xFFFF6B5B : 0xFFFFB74D);
            box.setBackground(bg);
            TextView title = Ui.text(ctx, 16, Ui.medium, 1f);
            title.setTextColor(urgent ? 0xFFFF8A7A : 0xFFFFC46B);
            title.setText(urgent ? ctx.getString(R.string.heat_banner_urgent_title, t)
                    : ctx.getString(R.string.heat_banner_title, t));
            box.addView(title);
            TextView text = Ui.text(ctx, 13.5f, Ui.regular, 0.92f);
            text.setSingleLine(false);
            text.setEllipsize(null);
            text.setLineSpacing(Ui.uf(2), 1f);
            text.setText(urgent ? R.string.heat_banner_urgent_text : R.string.heat_banner_text);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Ui.u(6);
            box.addView(text, lp);

            int type = Build.VERSION.SDK_INT >= 22 ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    : WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY;
            WindowManager.LayoutParams wl = new WindowManager.LayoutParams(Ui.u(380), -2, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            wl.gravity = Gravity.TOP | Gravity.END;
            wl.x = Ui.u(Ui.SAFE_X);
            wl.y = Ui.u(Ui.SAFE_Y + 10);
            try {
                box.setAlpha(0f);
                wm.addView(box, wl);
                box.animate().alpha(1f).setDuration(400).start();
                banner = box;
                main.postDelayed(hide, urgent ? 25_000 : 15_000);
            } catch (RuntimeException e) {
                Log.w(TAG, "banner refused: " + e);
            }
        }

        private void hideBanner() {
            main.removeCallbacks(hide);
            if (banner == null) return;
            try {
                wm.removeView(banner);
            } catch (RuntimeException ignored) {
                // Already gone.
            }
            banner = null;
        }
    }
}
