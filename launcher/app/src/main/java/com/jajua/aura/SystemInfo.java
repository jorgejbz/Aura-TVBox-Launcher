package com.jajua.aura;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.system.ErrnoException;
import android.system.Os;
import android.system.StructStatVfs;
import android.view.Display;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Locale;

/**
 * Real hardware facts, read from the kernel where possible. Some TV box firmwares patch the
 * Android framework to report fake storage, RAM or version numbers; these readings bypass it.
 */
final class SystemInfo {
    private SystemInfo() {}

    /** Derived from the API level, which apps depend on and cannot be faked without breaking them. */
    static String androidVersion() {
        String name;
        switch (Build.VERSION.SDK_INT) {
            case 21: name = "5.0"; break;
            case 22: name = "5.1"; break;
            case 23: name = "6"; break;
            case 24: name = "7.0"; break;
            case 25: name = "7.1"; break;
            case 26: name = "8.0"; break;
            case 27: name = "8.1"; break;
            case 28: name = "9"; break;
            case 29: name = "10"; break;
            case 30: name = "11"; break;
            case 31: name = "12"; break;
            case 32: name = "12L"; break;
            case 33: name = "13"; break;
            case 34: name = "14"; break;
            case 35: name = "15"; break;
            default: name = Build.VERSION.RELEASE; break;
        }
        return "Android " + name + " (API " + Build.VERSION.SDK_INT + ")";
    }

    /** What the firmware claims, shown next to the real value when they differ. */
    static String claimedRelease() {
        return Build.VERSION.RELEASE;
    }

    /**
     * {total, free} bytes of the app partition. Some firmwares patch the framework and the
     * statvfs path Java uses to inflate these numbers, so the system's own df is asked first.
     */
    static long[] storage() {
        String path = Environment.getDataDirectory().getPath();
        long[] df = dfKb(path);
        if (df != null) return df;
        try {
            StructStatVfs st = Os.statvfs(path);
            return new long[] {st.f_blocks * st.f_frsize, st.f_bavail * st.f_frsize};
        } catch (ErrnoException e) {
            StatFs fs = new StatFs(path);
            return new long[] {fs.getTotalBytes(), fs.getAvailableBytes()};
        }
    }

    /** Parses "df -k <path>": Filesystem 1K-blocks Used Available Use% Mounted. */
    private static long[] dfKb(String path) {
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/df", "-k", path).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                String line, last = null;
                while ((line = r.readLine()) != null) last = line;
                if (last == null) return null;
                String[] f = last.trim().split("\\s+");
                if (f.length < 4) return null;
                return new long[] {Long.parseLong(f[1]) * 1024, Long.parseLong(f[3]) * 1024};
            }
        } catch (IOException | NumberFormatException e) {
            return null;
        } finally {
            if (p != null) p.destroy();
        }
    }

    /** Binary units (1 GB = 1024³ bytes), as RAM and partitions are actually sized. */
    static String size(long bytes) {
        double gb = bytes / (1024.0 * 1024 * 1024);
        if (gb >= 1) return String.format(Locale.getDefault(), "%.1f GB", gb);
        return String.format(Locale.getDefault(), "%.0f MB", bytes / (1024.0 * 1024));
    }

    /** {total, available} bytes from /proc/meminfo. Kernels older than 3.14 have no MemAvailable. */
    static long[] memory() {
        long total = 0, avail = -1, free = 0, buffers = 0, cached = 0;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("MemTotal:")) total = kb(line);
                else if (line.startsWith("MemAvailable:")) avail = kb(line);
                else if (line.startsWith("MemFree:")) free = kb(line);
                else if (line.startsWith("Buffers:")) buffers = kb(line);
                else if (line.startsWith("Cached:")) cached = kb(line);
            }
        } catch (IOException ignored) {
            // Leave zeros; the caller shows "desconocido".
        }
        return new long[] {total, avail >= 0 ? avail : free + buffers + cached};
    }

    private static long kb(String line) {
        String digits = line.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? 0 : Long.parseLong(digits) * 1024;
    }

    /** The SoC named by the kernel when it gives a model number; build properties can say anything. */
    static String chip() {
        String hardware = cpuinfoHardware();
        if (hardware.matches(".*\\d.*")) return hardware;
        String maker = prop("ro.product.chipset");
        String product = prop("ro.build.product");
        // The Hi3798MV300 names itself in both.
        String s = maker.equals(product) ? maker : (maker + " " + product).trim();
        return s.isEmpty() ? Build.HARDWARE : s;
    }

    private static String cpuinfoHardware() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("Hardware") && line.contains(":")) {
                    return line.substring(line.indexOf(':') + 1).trim();
                }
            }
        } catch (IOException ignored) {
            // Fall through: not every kernel exposes it.
        }
        return "";
    }

    static String cpu() {
        boolean is64 = Build.SUPPORTED_64_BIT_ABIS.length > 0;
        return Runtime.getRuntime().availableProcessors() + " núcleos · " + (is64 ? "64" : "32") + " bits";
    }

    /** The mode the HDMI output really runs at, not the size the firmware advertises. */
    static String display(Activity a) {
        // What the TV receives (the HDMI mode), with the menus' size when they are drawn smaller and scaled up.
        String hdmi = BoxCare.hdmiMode();
        java.util.regex.Matcher x = hdmi == null ? null
                : java.util.regex.Pattern.compile("(\\d+)x(\\d+)[pi]-(\\d+)").matcher(hdmi);
        if (x != null && x.matches()) {
            android.graphics.Point ui = new android.graphics.Point();
            a.getWindowManager().getDefaultDisplay().getRealSize(ui);
            String out = x.group(1) + " × " + x.group(2) + " · " + x.group(3) + " Hz";
            return ui.y > 0 && ui.y < Integer.parseInt(x.group(2)) ? out + " (menús " + ui.y + "p)" : out;
        }
        Display d = a.getWindowManager().getDefaultDisplay();
        if (Build.VERSION.SDK_INT >= 23) {
            Display.Mode m = d.getMode();
            return m.getPhysicalWidth() + " × " + m.getPhysicalHeight()
                    + String.format(Locale.US, " · %.0f Hz", m.getRefreshRate());
        }
        android.graphics.Point p = new android.graphics.Point();
        d.getRealSize(p);
        return p.x + " × " + p.y;
    }

    static String ipAddress(android.content.Context c) {
        if (Build.VERSION.SDK_INT >= 23) {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    c.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            android.net.LinkProperties lp = cm == null ? null : cm.getLinkProperties(cm.getActiveNetwork());
            if (lp != null) {
                for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                    if (la.getAddress() instanceof Inet4Address) {
                        return la.getAddress().getHostAddress() + " (" + lp.getInterfaceName() + ")";
                    }
                }
            }
        }
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address) return addr.getHostAddress() + " (" + ni.getName() + ")";
                }
            }
        } catch (Exception ignored) {
            // Fall through.
        }
        return "—";
    }

    /** The port adbd really listens on, or 0. Reads the kernel's table, then falls back to properties. */
    /** The running Aura's version name. */
    static String auraVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    /** Version of the copy in /system/priv-app (what a factory reset brings back), or null if there is none. */
    static String auraSystemVersion(Context c) {
        java.io.File apk = new java.io.File("/system/priv-app/Aura/Aura.apk");
        if (!apk.isFile()) return null;
        android.content.pm.PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        return pi == null ? null : pi.versionName;
    }

    static int adbNetworkPort() {
        int port = number(prop("service.adb.tcp.port"));
        if (port <= 0) port = number(prop("persist.adb.tcp.port"));
        if (port <= 0) return 0;
        // The kernel's socket table is the truth: after "adb root" some firmwares (Rockchip) report adbd as
        // "stopping" while it listens and serves. Only when the table is hidden (Android 10+) trust init.
        Boolean listening = isListening(port);
        if (listening != null) return listening ? port : 0;
        return "running".equals(prop("init.svc.adbd")) ? port : 0;
    }

    /**
     * What the box is set to, not whether adbd answers this second: while it restarts (after "adb root"
     * from a PC, or "root:" from Aura) the port is silent for a moment although ADB is meant to be open.
     */
    static boolean adbNetworkWanted() {
        String sw = prop("persist.internet.adb.enable").trim();
        if (!sw.isEmpty()) return "1".equals(sw);
        return number(prop("service.adb.tcp.port")) > 0 || number(prop("persist.adb.tcp.port")) > 0;
    }

    /** Null when the kernel's table cannot be read (Android 10+ hides it from apps). */
    private static Boolean isListening(int port) {
        String hex = String.format(Locale.US, ":%04X ", port);
        boolean readable = false;
        for (String path : new String[] {"/proc/net/tcp", "/proc/net/tcp6"}) {
            try (BufferedReader r = new BufferedReader(new FileReader(path))) {
                readable = true;
                String line;
                while ((line = r.readLine()) != null) {
                    // Columns: sl local_address rem_address st; state 0A means LISTEN.
                    String[] f = line.trim().split("\\s+");
                    if (f.length > 3 && "0A".equals(f[3]) && (f[1] + " ").endsWith(hex)) return true;
                }
            } catch (IOException ignored) {
                // Try the next table.
            }
        }
        return readable ? Boolean.FALSE : null;
    }

    /**
     * Opens or closes network ADB. Turning off "USB debugging" does not close the port on every
     * firmware, so the properties init watches are set too. The caller must check the real result:
     * a firmware can refuse these writes.
     */
    static void setAdbNetwork(Context c, boolean on) {
        android.content.SharedPreferences prefs = c.getSharedPreferences("adb", Context.MODE_PRIVATE);
        int current = number(prop("service.adb.tcp.port"));
        if (current > 0) prefs.edit().putInt("port", current).apply();
        boolean hasInternetSwitch = !prop("persist.internet.adb.enable").isEmpty();
        try {
            android.provider.Settings.Global.putInt(c.getContentResolver(),
                    android.provider.Settings.Global.ADB_ENABLED, on ? 1 : 0);
        } catch (SecurityException ignored) {
            // Aura is not a system app here; the properties below may still work.
        }
        if (hasInternetSwitch) {
            setProp("persist.internet.adb.enable", on ? "1" : "0");
            return;
        }
        setProp("service.adb.tcp.port", on ? String.valueOf(prefs.getInt("port", 5555)) : "0");
        setProp("ctl.restart", "adbd");
    }

    private static void setProp(String key, String value) {
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/setprop", key, value).redirectErrorStream(true).start();
            p.waitFor();
        } catch (IOException e) {
            // Reported by the caller, which checks the real port afterwards.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (p != null) p.destroy();
        }
    }

    private static int number(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** android.os.SystemProperties is hidden but readable on all versions this app supports. */
    static String prop(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class).invoke(null, key);
            return v == null ? "" : v.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
