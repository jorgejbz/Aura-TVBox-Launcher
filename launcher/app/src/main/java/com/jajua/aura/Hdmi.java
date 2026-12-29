package com.jajua.aura;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The HDMI output mode (resolution and refresh rate), on both kinds of box Aura runs on:
 *
 *   Rockchip (RK3228A, Android 7): /sys/class/display/HDMI/modes lists what the TV and the chip agree on
 *   ("1920x1080p-60"); /sys/class/display/HDMI/mode is the mode now, written as root.
 *   HiSilicon (Android 9): /proc/msp/hdmi0_sink lists what the TV accepts ("FormatCap"); /proc/msp/disp1 says the
 *   mode now; `hidisp setfmt N` changes it (kept by the firmware across restarts).
 *
 * "Automática" (the default): the highest resolution the TV takes at 60 Hz, so menus and the remote always feel
 * smooth (4K at 60 Hz on a TV that can, 1080p at 60 Hz on one that only does 4K at 30 Hz). The person can choose
 * another mode in Ajustes › Resolución de pantalla ({@link ResolutionActivity}); that choice is kept. A mode someone
 * set outside Aura (the box's own settings, or a higher resolution already on when Aura first meets a TV) is kept
 * too: Aura only moves a mode it set itself. Everything runs on a worker thread (reading HiSilicon's files and
 * changing the mode goes through the box's own shell).
 */
final class Hdmi {
    private static final String TAG = "AuraHdmi";
    private static final String RK = "/sys/class/display/HDMI/";
    private static final String PREFS = "hdmi";
    /** "auto", or the key of the mode the person chose. */
    private static final String CHOICE = "choice";
    /** The TV the last mode Aura set was for, and that mode's key. */
    private static final String TV = "tv";
    private static final String SET = "set";
    static final String AUTO = "auto";

    /** One output mode. {@code key} is what the box takes: "1920x1080p-60" (Rockchip) or hidisp's number (HiSilicon). */
    static final class Mode {
        final int w, h, hz;
        final boolean interlaced;
        final String key;

        Mode(int w, int h, boolean interlaced, int hz, String key) {
            this.w = w;
            this.h = h;
            this.interlaced = interlaced;
            this.hz = hz;
            this.key = key;
        }

        long pixels() {
            return (long) w * h;
        }

        /** "4K · 30 Hz", "1080p · 60 Hz", "1080i · 60 Hz". */
        String label() {
            String size;
            if (w >= 4096) size = "4K cine";
            else if (w >= 3840) size = "4K";
            else size = h + (interlaced ? "i" : "p");
            return size + " · " + hz + " Hz";
        }

        boolean same(Mode o) {
            return o != null && w == o.w && h == o.h && hz == o.hz && interlaced == o.interlaced;
        }
    }

    /** ResolutionActivity is open: a mode being tried is not to be put back by {@link #ensure}. */
    static volatile boolean choosing;

    private Hdmi() {}

    /** The modes the connected TV takes, best first; empty when this box has no known way to read them. */
    static List<Mode> modes(Context c) {
        List<Mode> out = new ArrayList<>();
        String rk = read(RK + "modes");
        if (rk != null) {
            // One mode per word, written back exactly as listed: 4K ones may carry the colour format
            // ("3840x2160p-60(YCbCr420)"), and the driver only takes the whole name.
            for (String tok : rk.split("\\s+")) {
                Mode mode = rkMode(tok);
                if (mode != null) add(out, mode);
            }
        } else if (hisilicon()) {
            String sink = shell(c, "cat /proc/msp/hdmi0_sink");
            int at = sink == null ? -1 : sink.indexOf("FormatCap");
            if (at >= 0) {
                String caps = sink.substring(at);
                int end = caps.indexOf("YCbCr420[");
                if (end > 0) caps = caps.substring(0, end);
                for (String tok : caps.split("\\s+")) {
                    Mode mode = hisiMode(tok);
                    if (mode != null) add(out, mode);
                }
            }
        }
        java.util.Collections.sort(out, (a, b) -> {
            int r = Long.compare(b.pixels(), a.pixels());
            if (r == 0) r = Boolean.compare(a.interlaced, b.interlaced);
            if (r == 0) r = Integer.compare(b.hz, a.hz);
            return r;
        });
        return out;
    }

    /** The mode the box outputs now, or null. */
    static Mode current(Context c, List<Mode> modes) {
        String rk = read(RK + "mode");
        if (rk != null) {
            for (Mode m : modes) if (m.key.equals(rk.trim())) return m;
            Mode now = rkMode(rk.trim());
            if (now == null) return null;
            for (Mode m : modes) if (m.same(now)) return m;
            return now;
        }
        if (!hisilicon()) return null;
        // "Formt/DispMode      :3840x2160_30/2D", "1080P_60/2D" or "1080p60/2D".
        String disp = shell(c, "cat /proc/msp/disp1");
        Matcher x = disp == null ? null : Pattern.compile("Formt/DispMode\\s*:([^/\\s]+)").matcher(disp);
        if (x == null || !x.find()) return null;
        String f = x.group(1);
        Matcher k = Pattern.compile("(\\d+)x(\\d+)_(\\d+)").matcher(f);
        Mode now = k.matches() ? new Mode(Integer.parseInt(k.group(1)), Integer.parseInt(k.group(2)), false,
                Integer.parseInt(k.group(3)), null) : hisiMode(f);
        if (now == null) return null;
        for (Mode m : modes) if (m.same(now)) return m;
        return now;
    }

    /** Automática: the most pixels at 60 Hz (progressive, 16:9); without any, the most pixels then the most Hz. */
    static Mode auto(List<Mode> modes) {
        for (Mode m : modes) if (!m.interlaced && m.hz >= 59 && m.w < 4096) return m;
        for (Mode m : modes) if (!m.interlaced) return m;
        return modes.isEmpty() ? null : modes.get(0);
    }

    /** The person's choice: {@link #AUTO} or a mode's key. */
    static String choice(Context c) {
        return prefs(c).getString(CHOICE, AUTO);
    }

    /**
     * Ajustes › Resolución de pantalla: keeps the choice ({@link #AUTO} or a mode's key) and the mode now on screen
     * (the mode itself is set by the caller), so {@link #ensure} sees it as Aura's own.
     */
    static void choose(Context c, String choice, String tv, String modeKey) {
        prefs(c).edit().putString(CHOICE, choice).putString(TV, tv).putString(SET, modeKey).apply();
    }

    /** Sets the mode; true when the box says it runs it now. */
    static boolean set(Context c, Mode m) {
        if (read(RK + "mode") != null) {
            StaleSessions.runCommand(c, "su 0 sh -c 'echo " + m.key + " > " + RK + "mode'");
            String after = read(RK + "mode");
            return after != null && after.trim().equals(m.key);
        }
        if (m.key == null) return false;
        StaleSessions.runCommand(c, "su 0 hidisp setfmt " + m.key);
        return m.same(current(c, modes(c)));
    }

    /** Which TV this is: its list of modes (a TV with the same list is treated the same). */
    static String tv(List<Mode> modes) {
        StringBuilder sb = new StringBuilder();
        for (Mode m : modes) sb.append(m.w).append('x').append(m.h).append(m.interlaced ? 'i' : 'p').append(m.hz).append(' ');
        return Integer.toHexString(sb.toString().hashCode());
    }

    /**
     * At start-up and when the home screen comes back (another TV may be plugged in): puts the chosen mode, or
     * Automática's, unless someone chose the mode now outside Aura. Returns the mode set, or null if nothing changed.
     */
    static Mode ensure(Context c) {
        if (choosing) return null;
        List<Mode> modes = modes(c);
        if (modes.isEmpty()) return null;
        Mode now = current(c, modes);
        String tv = tv(modes);
        SharedPreferences p = prefs(c);
        String choice = p.getString(CHOICE, AUTO);
        Mode want = null;
        if (!AUTO.equals(choice)) {
            for (Mode m : modes) if (m.key != null && m.key.equals(choice)) want = m;
        }
        if (want == null) {
            want = auto(modes);
            if (want == null || now == null) return null;
            boolean ours = tv.equals(p.getString(TV, null));
            String lastSet = p.getString(SET, null);
            if (ours && lastSet != null && !lastSet.equals(now.key) && !now.same(want)) {
                // Aura set another mode on this TV and someone changed it since: theirs.
                Log.i(TAG, "kept " + now.label() + ", set outside Aura");
                p.edit().putString(CHOICE, now.key != null ? now.key : AUTO).apply();
                return null;
            }
            if (!ours && hisilicon() && now.pixels() > want.pixels()) {
                // HiSilicon, a TV Aura never set: a higher resolution than Automática's was chosen by someone (on a
                // Rockchip it may be the one Aura 1.5.x set itself, most pixels first, so there Automática wins).
                // Kept as that person's choice: saved only as "set", the next check would take it for Aura's own
                // and put Automática back.
                Log.i(TAG, "kept " + now.label() + ", higher than " + want.label());
                p.edit().putString(TV, tv).putString(SET, now.key)
                        .putString(CHOICE, now.key != null ? now.key : AUTO).apply();
                return null;
            }
        }
        if (want.same(now)) {
            p.edit().putString(TV, tv).putString(SET, want.key).apply();
            return null;
        }
        if (choosing) return null; // Opened while the modes were being read.
        Log.i(TAG, "HDMI " + (now == null ? "?" : now.label()) + " -> " + want.label());
        boolean ok = set(c, want);
        p.edit().putString(TV, tv).putString(SET, want.key).apply();
        return ok ? want : null;
    }

    /** A Rockchip mode name: "1920x1080p-60", "3840x2160p-60(YCbCr420)"; null for "auto" and anything else. */
    private static Mode rkMode(String tok) {
        Matcher x = Pattern.compile("(\\d+)x(\\d+)([pi])-(\\d+).*").matcher(tok);
        if (!x.matches()) return null;
        return new Mode(Integer.parseInt(x.group(1)), Integer.parseInt(x.group(2)), "i".equals(x.group(3)),
                Integer.parseInt(x.group(4)), tok);
    }

    // ---------------------------------------------------------------- HiSilicon

    /** HiSilicon boxes have /proc/msp (their media driver). */
    static boolean hisilicon() {
        return new java.io.File("/proc/msp").isDirectory();
    }

    /** hidisp's numbers for the TV formats of "FormatCap" (see `hidisp -h`). */
    private static Mode hisiMode(String tok) {
        // "1080P_60" (list of the TV's modes), "1080p60", "2160p60", "2160p24_smpte" (4096 wide) and "480p" (the mode now).
        Matcher m = Pattern.compile("(?i)(\\d{3,4})(p|i)_?(\\d*)(_smpte)?").matcher(tok);
        if (m.matches()) {
            int h = Integer.parseInt(m.group(1));
            int hz = !m.group(3).isEmpty() ? Integer.parseInt(m.group(3)) : h == 576 ? 50 : 60;
            if (h == 2160) return hisiMode((m.group(4) != null ? "4096" : "3840") + "X2160P" + hz);
            boolean i = m.group(2).equalsIgnoreCase("i");
            String code = null;
            if (h == 1080 && !i) code = hz == 60 ? "0" : hz == 50 ? "1" : hz == 30 ? "2" : hz == 25 ? "3" : hz == 24 ? "4" : null;
            else if (h == 1080) code = hz == 60 ? "5" : hz == 50 ? "6" : null;
            else if (h == 720 && !i) code = hz == 60 ? "7" : hz == 50 ? "8" : null;
            else if (h == 576 && !i) code = hz == 50 ? "9" : null;
            else if (h == 480 && !i) code = hz == 60 ? "10" : null;
            if (code == null) return null;
            int w = h == 1080 ? 1920 : h == 720 ? 1280 : 720;
            return new Mode(w, h, i, hz, code);
        }
        m = Pattern.compile("(?i)(3840|4096)X2160P(\\d+)").matcher(tok);
        if (m.matches()) {
            int w = Integer.parseInt(m.group(1)), hz = Integer.parseInt(m.group(2));
            int base = w == 3840 ? 64 : 69;
            int idx = hz == 24 ? 0 : hz == 25 ? 1 : hz == 30 ? 2 : hz == 50 ? 3 : hz == 60 ? 4 : -1;
            return idx < 0 ? null : new Mode(w, 2160, false, hz, String.valueOf(base + idx));
        }
        return null;
    }

    // ---------------------------------------------------------------- helpers

    private static void add(List<Mode> list, Mode m) {
        for (Mode o : list) if (o.same(m)) return;
        list.add(m);
    }

    private static String shell(Context c, String cmd) {
        return StaleSessions.runCommand(c, cmd);
    }

    private static String read(String path) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(path)) {
            byte[] b = new byte[4096];
            int n = in.read(b);
            return n <= 0 ? null : new String(b, 0, n, "UTF-8").trim();
        } catch (Exception e) {
            return null;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String describe(Mode m) {
        return m == null ? "" : m.label() + String.format(Locale.ROOT, "  (%dx%d)", m.w, m.h);
    }
}
