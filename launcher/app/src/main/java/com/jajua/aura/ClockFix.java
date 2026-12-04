package com.jajua.aura;

import android.app.AlarmManager;
import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Date, time and time zone that are right from the first minute.
 *
 * These boxes have no clock battery: they start in 1969 and wait for Android's own time server request, which
 * fails at boot and only retries a minute later. Worse, Android believes a single answer for a whole day: on
 * 2026-12-03 box .44 got an answer 11 hours off and kept it (TLS, notices with hours and the night update all go
 * wrong with it). Here Aura asks Google's time servers itself as soon as there is a network, checks the answer
 * against a web server's Date header when it can, and sets the clock when it is more than a minute off. It also
 * points Android at time.google.com for the future, and keeps a Mexican time zone (one box had become Bogotá,
 * one hour off).
 */
final class ClockFix {
    private static final String TAG = "AuraHora";
    static final String ZONE = "America/Mexico_City";
    /** Any of these is a correct Mexican zone (Tijuana, Cancún…): left as it is. */
    private static final Set<String> MEXICO = new HashSet<>(Arrays.asList(
            "America/Mexico_City", "America/Monterrey", "America/Merida", "America/Matamoros",
            "America/Chihuahua", "America/Ciudad_Juarez", "America/Ojinaga", "America/Mazatlan",
            "America/Bahia_Banderas", "America/Hermosillo", "America/Tijuana", "America/Cancun"));
    private static final String[] NTP = {"time.google.com", "time.cloudflare.com", "pool.ntp.org"};
    private static final String HTTP_DATE = "http://connectivitycheck.gstatic.com/generate_204";
    /** More than this off and the clock is set. */
    private static final long TOLERANCE_MS = 60_000;

    static final int PENDING = 0, OK = 1, FAILED = 2;
    private static volatile int state = PENDING;
    private static volatile long checkedAt = -1;

    private ClockFix() {}

    /** PENDING until the first check of this process ends; OK when the clock was right or was set. */
    static int state() {
        return state;
    }

    /** The clock can be trusted for TLS and for hours: checked, or at least no longer in 1969-2024. */
    static boolean ready() {
        return state == OK || (state == FAILED && plausible());
    }

    /**
     * Worker thread. Waits (checking against the internet every 30 s, at most maxWaitMs) until the clock is
     * confirmed right. Notices that depend on the hour go after this: a box without a clock battery starts
     * with the last time it saved, a plausible date at the wrong hour (the HiSilicon started on "Nov 5, 11:21 p.m."
     * at 2 p.m. and showed the night notice, 2026-12-04), so "the year looks right" is not enough.
     */
    static boolean waitVerified(Context c, long maxWaitMs) {
        long until = SystemClock.elapsedRealtime() + maxWaitMs;
        while (state != OK) {
            if (SystemClock.elapsedRealtime() >= until) return false;
            runIfStale(c, 30_000);
            if (state == OK) break;
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    static boolean plausible() {
        return System.currentTimeMillis() > 1735689600000L; // 2025-01-01
    }

    /** Worker thread. Safe to call often: it does nothing if it ran less than {@code minAgeMs} ago. */
    static synchronized void runIfStale(Context c, long minAgeMs) {
        long now = SystemClock.elapsedRealtime();
        if (checkedAt >= 0 && now - checkedAt < minAgeMs && state != PENDING) return;
        run(c);
    }

    /** Worker thread: one full check (time servers, then the zone). */
    static synchronized void run(Context c) {
        checkedAt = SystemClock.elapsedRealtime();
        fixZone(c);
        long base = networkBase();
        if (base == Long.MIN_VALUE) {
            Log.w(TAG, "no time source answered");
            state = FAILED;
            return;
        }
        long net = base + SystemClock.elapsedRealtime();
        long diff = net - System.currentTimeMillis();
        if (Math.abs(diff) > TOLERANCE_MS) {
            Log.i(TAG, "clock " + (diff / 1000) + " s off: setting it");
            setTime(c, net);
            long after = base + SystemClock.elapsedRealtime() - System.currentTimeMillis();
            state = Math.abs(after) <= TOLERANCE_MS ? OK : FAILED;
            if (state == FAILED) Log.w(TAG, "clock still " + (after / 1000) + " s off");
        } else {
            state = OK;
        }
        // For later: Android's own daily check asks Google too, never a random pool server.
        try {
            String cur = Settings.Global.getString(c.getContentResolver(), "ntp_server");
            if (!"time.google.com".equals(cur)) Settings.Global.putString(c.getContentResolver(), "ntp_server", "time.google.com");
        } catch (RuntimeException ignored) {
            // Needs WRITE_SECURE_SETTINGS (privileged system app); the check above still keeps the clock right.
        }
    }

    /**
     * Network time as "base + elapsedRealtime()". Two sources must agree within 30 s when both answer; a lone
     * time server answer is trusted only from Google or Cloudflare, a lone web Date only if nothing else answered.
     */
    private static long networkBase() {
        long ntp = Long.MIN_VALUE;
        for (String host : NTP) {
            ntp = sntp(host, 3000);
            if (ntp != Long.MIN_VALUE) break;
        }
        long http = httpDate(4000);
        if (ntp != Long.MIN_VALUE && http != Long.MIN_VALUE && Math.abs(ntp - http) > 30_000) {
            // They disagree: ask a second time server and keep whichever of the two it supports.
            long other = sntp("time.cloudflare.com", 3000);
            if (other == Long.MIN_VALUE) other = sntp("time.google.com", 3000);
            if (other != Long.MIN_VALUE) return Math.abs(other - ntp) < Math.abs(other - http) ? ntp : http;
            return ntp;
        }
        return ntp != Long.MIN_VALUE ? ntp : http;
    }

    /** Simple SNTP (RFC 4330) request; returns base so that time = base + elapsedRealtime(), or MIN_VALUE. */
    static long sntp(String host, int timeoutMs) {
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(timeoutMs);
            InetAddress a = InetAddress.getByName(host);
            byte[] req = new byte[48];
            req[0] = 0x1B; // version 3, client
            long t0 = SystemClock.elapsedRealtime();
            s.send(new DatagramPacket(req, req.length, a, 123));
            DatagramPacket p = new DatagramPacket(new byte[48], 48);
            s.receive(p);
            long t1 = SystemClock.elapsedRealtime();
            byte[] r = p.getData();
            int mode = r[0] & 7, stratum = r[1] & 0xff;
            if ((mode != 4 && mode != 5) || stratum == 0 || stratum > 15) return Long.MIN_VALUE;
            long sec = u32(r, 40), frac = u32(r, 44);
            if (sec == 0) return Long.MIN_VALUE;
            long ms = (sec - 2208988800L) * 1000L + (frac * 1000L >>> 32);
            return ms + (t1 - t0) / 2 - t1;
        } catch (Exception e) {
            return Long.MIN_VALUE;
        }
    }

    /** The Date header of a tiny plain-HTTP page (works even while the clock is in 1969, unlike HTTPS). */
    static long httpDate(int timeoutMs) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(HTTP_DATE).openConnection();
            con.setConnectTimeout(timeoutMs);
            con.setReadTimeout(timeoutMs);
            con.setUseCaches(false);
            long t0 = SystemClock.elapsedRealtime();
            con.getResponseCode();
            long t1 = SystemClock.elapsedRealtime();
            long date = con.getHeaderFieldDate("Date", 0);
            if (date <= 0) return Long.MIN_VALUE;
            // Whole seconds: add half a second, then half the round trip.
            return date + 500 + (t1 - t0) / 2 - t1;
        } catch (Exception e) {
            return Long.MIN_VALUE;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static long u32(byte[] b, int o) {
        return ((long) (b[o] & 0xff) << 24) | ((b[o + 1] & 0xff) << 16) | ((b[o + 2] & 0xff) << 8) | (b[o + 3] & 0xff);
    }

    private static void setTime(Context c, long when) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            am.setTime(when);
            if (Math.abs(System.currentTimeMillis() - when) < 5_000) return;
        } catch (RuntimeException e) {
            Log.i(TAG, "setTime refused (" + e + "), using root");
        }
        // UTC, as MMDDhhmmCCYY.ss (toybox date on Android 7 and 9).
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MMddHHmmyyyy.ss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String out = StaleSessions.runCommand(c, "su 0 date -u " + f.format(new java.util.Date(when + 1000)));
        Log.i(TAG, "date: " + (out == null ? "no adb" : out.trim()));
    }

    /** A zone outside Mexico (the box chose Bogotá on its own once) becomes Mexico City, and stays. */
    private static void fixZone(Context c) {
        String id = TimeZone.getDefault().getID();
        if (MEXICO.contains(id)) return;
        Log.i(TAG, "zone " + id + " -> " + ZONE);
        try {
            // Nothing should pick another zone by itself afterwards.
            Settings.Global.putInt(c.getContentResolver(), Settings.Global.AUTO_TIME_ZONE, 0);
        } catch (RuntimeException ignored) {
            // Not privileged: the zone is still set below.
        }
        try {
            ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).setTimeZone(ZONE);
            TimeZone.setDefault(null);
            if (ZONE.equals(TimeZone.getDefault().getID())) return;
        } catch (RuntimeException e) {
            Log.i(TAG, "setTimeZone refused (" + e + "), using root");
        }
        StaleSessions.runCommand(c, "su 0 setprop persist.sys.timezone " + ZONE);
    }
}
