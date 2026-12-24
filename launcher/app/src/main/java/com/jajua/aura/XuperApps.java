package com.jajua.aura;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.StatFs;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * "Reinstalar Xuper's": the recommended Xuper TV, Xuper X1X and Xuper GM (Xuper TV since 1.5.7, Xuper X1X since 1.5.8,
 * Xuper GM again since 1.6 in its developer's build that no longer overheats the box) and the earlier Xuper (Magis
 * TV) and Xuper Crystal Clear, kept as fixed files in one GitHub
 * release of Aura's repository (tag "xupers", a pre-release so Aura's own update check never sees it):
 *
 *   https://github.com/jorgejbz/Aura-TVBox-Launcher/releases/download/xupers/XuperTV.apk
 *   https://github.com/jorgejbz/Aura-TVBox-Launcher/releases/download/xupers/XuperX1X.apk
 *   https://github.com/jorgejbz/Aura-TVBox-Launcher/releases/download/xupers/XuperGM2.apk   (1.6.3: com.gm.xuper; XuperGM.apk
 *       stays for the Auras before, whose Xuper GM is com.gm.xupertv)
 *   https://github.com/jorgejbz/Aura-TVBox-Launcher/releases/download/xupers/TelelatinoGM.apk   (1.6.4)
 *   https://github.com/jorgejbz/Aura-TVBox-Launcher/releases/download/xupers/Xuper.apk
 *   https://github.com/jorgejbz/Aura-TVBox-Launcher/releases/download/xupers/XuperCrystalClear.apk
 *   https://github.com/jorgejbz/Aura-TVBox-Launcher/releases/download/xupers/SHA256SUMS.txt
 *
 * These links never change; GitHub redirects them to a short-lived download address on each request.
 * SHA256SUMS.txt ("hash  name" per line, as sha256sum writes it) is required: a file whose hash is not
 * listed there is never installed. /system/etc/aura/defaults.properties can point elsewhere with
 * xupers.release=owner/repo/tag. Sends nothing about the box.
 */
final class XuperApps {
    static final String DEFAULT_SOURCE = "jorgejbz/Aura-TVBox-Launcher/xupers";
    static final String SUMS = "SHA256SUMS.txt";
    /** For tests on the bench only: `setprop debug.aura.xupers.base http://pc:port/` (needs root/shell). */
    private static final String TEST_BASE_PROP = "debug.aura.xupers.base";
    private static final long MAX_APK_BYTES = 200L * 1024 * 1024;
    private static final int TIMEOUT_MS = 20000;

    /** One app this screen can bring back. The package name is fixed so the two files can never swap. */
    static final class Target {
        final String file;
        final String pkg;
        final int label;
        /**
         * The version the app itself shows when it differs from what Android reads in its manifest, or null.
         * Xuper Crystal Clear says 4.34.4 to Android but 4.99.2 inside the app: the real one is found by
         * looking for that exact string in the APK's code.
         */
        final String realVersion;
        /**
         * The version of the file in the release, as the app shows it: what "Reinstalar Xuper's" says it will
         * install and what the usage guide recommends. Keep it equal to the APK uploaded to the release.
         */
        final String recommended;

        Target(String file, String pkg, int label, String realVersion, String recommended) {
            this.file = file;
            this.pkg = pkg;
            this.label = label;
            this.realVersion = realVersion;
            this.recommended = recommended;
        }
    }

    static final String CRYSTAL_REAL_VERSION = "4.99.2";
    static final String XUPER_VERSION = "4.34.5";

    /** The Xupers of the usage guide and Favorites: Xuper TV since 1.5.7, Xuper X1X since 1.5.8, Xuper GM again since 1.6; none asks for an account. */
    static final String TV_PKG = "com.fczx.xuper";
    static final String X1X_PKG = "com.xutv.x1x";
    static final String TV_VERSION = "5.2.0";
    static final String X1X_VERSION = "4.99.3";
    /**
     * Xuper GM: in Favorites in 1.5.7, removed by 1.5.8 (the box overheated with it), back in 1.6 with its developer's
     * new build, which plays as cool as Xuper X1X (an hour of live TV on an RK3228A without a fan: 86 °C on average).
     * That build still says 5.2.0 (code 50200) like the old one, so the release's file (its hash) tells them apart.
     * 1.6.3: its developer moved it to a new package, com.gm.xuper (another signer, also 5.2.0): the one before,
     * {@link #OLD_GM_PKG}, now only shows «Versión no compatible detectada» and is swapped for it ({@link XuperSwap}).
     */
    static final String GM_PKG = "com.gm.xuper";
    /** Xuper GM up to 1.6.2 (builds v2.2 and v2.3): its server turned it off on 2026-12-15. */
    static final String OLD_GM_PKG = "com.gm.xupertv";
    static final String GM_VERSION = "5.2.0";
    /**
     * Telelatino GM ("Tele Latino" to Android), since 1.6.4 in XuperAmigOnlyTV's place, which stopped working. No
     * account; opens on «Destacados», with the same Telegram notice as Xuper GM.
     */
    static final String TELELATINO_PKG = "com.gm.telelatino";
    static final String TELELATINO_VERSION = "5.46.8";
    /** The ones they replaced (still offered by "Reinstalar Xuper's"). */
    static final String MAGIS_PKG = "com.android.mgstv";
    static final String CRYSTAL_PKG = "com.xuper.crystalclear";

    /** The new ones first: the list of "Reinstalar Xuper's" shows them in this order. */
    static final Target[] TARGETS = {
            new Target("XuperTV.apk", TV_PKG, R.string.xuper_tv, null, TV_VERSION),
            new Target("XuperX1X.apk", X1X_PKG, R.string.xuper_x1x, null, X1X_VERSION),
            new Target("XuperGM2.apk", GM_PKG, R.string.xuper_gm, null, GM_VERSION),
            new Target("TelelatinoGM.apk", TELELATINO_PKG, R.string.telelatino_gm, null, TELELATINO_VERSION),
            new Target("XuperCrystalClear.apk", CRYSTAL_PKG, R.string.xuper_crystal,
                    CRYSTAL_REAL_VERSION, CRYSTAL_REAL_VERSION),
            new Target("Xuper.apk", MAGIS_PKG, R.string.xuper_magis, null, XUPER_VERSION),
    };

    /**
     * The new Xupers are called just "Xuper" by Android: Aura shows these names instead, so the cards of
     * Favorites can be told apart. Null for any other app (its own name is used).
     */
    static String displayName(Context c, String pkg) {
        if (TV_PKG.equals(pkg)) return c.getString(R.string.xuper_tv);
        if (X1X_PKG.equals(pkg)) return c.getString(R.string.xuper_x1x);
        if (GM_PKG.equals(pkg) || OLD_GM_PKG.equals(pkg)) return c.getString(R.string.xuper_gm);
        if (TELELATINO_PKG.equals(pkg)) return c.getString(R.string.telelatino_gm);
        return null;
    }

    /**
     * Xuper Crystal Clear or Xuper (Magis TV) is installed: never swapped yet, or put back with "Reinstalar Xuper’s".
     * Only then do their guide cards, their part of «¿No funciona?», the night notice about their outage, the
     * evening «¿Xuper no carga?» hint and the tutorials made for them show.
     */
    static boolean oldInstalled(Context c) {
        return isInstalled(c, CRYSTAL_PKG) || isInstalled(c, MAGIS_PKG);
    }

    static final String STREMIO_PKG = "com.stremio.one";
    /** The three Xupers of today, in the guide's order. */
    static final String[] XUPERS = {TV_PKG, X1X_PKG, GM_PKG};

    /** 1.6.4: every text names only the apps on the box. The names of the installed ones among these, in order. */
    static java.util.List<String> names(Context c, String... pkgs) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String pkg : pkgs) {
            if (!isInstalled(c, pkg)) continue;
            String own = displayName(c, pkg);
            out.add(own != null ? own : CRYSTAL_PKG.equals(pkg) ? "Xuper Crystal Clear"
                    : MAGIS_PKG.equals(pkg) ? "Magis TV / Xuper" : STREMIO_PKG.equals(pkg) ? "Stremio" : pkg);
        }
        return out;
    }

    /** "A, B y C" (with {@code last} = "y", "o", "ni"). */
    static String join(java.util.List<String> names, String last) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) b.append(i == names.size() - 1 ? " " + last + " " : ", ");
            b.append(names.get(i));
        }
        return b.toString();
    }

    /** What to use while a Xuper is down: Telelatino GM and Stremio, the ones installed; "" if neither is. */
    static String alternatives(Context c) {
        return join(names(c, TELELATINO_PKG, STREMIO_PKG), "o");
    }

    /** The night notice built into Aura, about the installed apps only. */
    static String nightText(Context c) {
        boolean old = oldInstalled(c);
        java.util.List<String> n = old ? names(c, CRYSTAL_PKG, MAGIS_PKG) : names(c, XUPERS);
        boolean one = n.size() == 1;
        String alt = alternatives(c);
        return (old ? "Desde las 10:00 p.m. " : "Por la noche, ") + (n.isEmpty() ? "tus apps" : join(n, "y"))
                + (one ? " puede" : " pueden") + " dejar de funcionar por fallas de su servicio; si pasa, normalmente "
                + (one ? "vuelve sola" : "vuelven solas") + (old
                ? " por la mañana, aproximadamente a las 11:30 a.m. (la hora exacta depende de su servicio)." : " más tarde.")
                + (alt.isEmpty() ? "" : "\n\nSi prefieres no esperar, puedes usar " + alt
                + " para seguir disfrutando de tus programas y series favoritas sin interrupciones.")
                + (one ? "\n\nImportante: si deja de cargar, no la desinstales, y actualízala solo si Aura te lo pide. Si te lo pide la propia app, haz caso omiso: es un error de la app y significa que no está funcionando."
                : "\n\nImportante: si dejan de cargar, no las desinstales, y actualízalas solo si Aura te lo pide. Si te lo pide la propia app, haz caso omiso: es un error de la app y significa que no está funcionando.");
    }

    static boolean isInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** The only permission these apps ask for on their first start ("acceder a las fotos, el contenido multimedia..."). */
    private static final String[] STORAGE = {
            android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE};

    /**
     * Grants the storage permission to the installed Xupers that ask for it and do not have it yet, so a new owner
     * never meets Android's permission question when opening them. Through the box's own shell (pm grant), which
     * may do it; does nothing when they already have it. Worker thread.
     */
    static void grantStorage(Context c) {
        PackageManager pm = c.getPackageManager();
        StringBuilder cmd = new StringBuilder();
        for (Target t : TARGETS) {
            String[] asked;
            try {
                asked = pm.getPackageInfo(t.pkg, PackageManager.GET_PERMISSIONS).requestedPermissions;
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            if (asked == null) continue;
            for (String perm : STORAGE) {
                if (!java.util.Arrays.asList(asked).contains(perm)) continue;
                if (pm.checkPermission(perm, t.pkg) == PackageManager.PERMISSION_GRANTED) continue;
                if (cmd.length() > 0) cmd.append("; ");
                cmd.append("pm grant ").append(t.pkg).append(' ').append(perm);
            }
        }
        if (cmd.length() == 0) return;
        android.util.Log.i("AuraXuper", "granting: " + cmd);
        StaleSessions.runCommand(c, cmd.toString());
    }

    static Target target(String pkg) {
        for (Target t : TARGETS) if (t.pkg.equals(pkg)) return t;
        return null;
    }

    /** Why a downloaded file cannot be used; the message is a string resource for the user. */
    static final class Problem extends Exception {
        final int message;

        Problem(int message, String detail) {
            super(detail);
            this.message = message;
        }
    }

    /** What the downloaded APK is, compared with what the box has. */
    static final class Check {
        final File apk;
        final String versionName;
        final long versionCode;
        /** Null when the app is not installed. */
        final String installedName;
        final long installedCode;
        final boolean sameSigner;

        Check(File apk, String versionName, long versionCode, String installedName, long installedCode,
                boolean sameSigner) {
            this.apk = apk;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.installedName = installedName;
            this.installedCode = installedCode;
            this.sameSigner = sameSigner;
        }

        boolean installed() {
            return installedName != null;
        }

        boolean downgrade() {
            return installed() && installedCode > versionCode;
        }
    }

    interface Progress {
        void at(int percent);
    }

    private XuperApps() {}

    /** Where the files are: "https://github.com/owner/repo/releases/download/tag/". */
    static String base() {
        String test = SystemInfo.prop(TEST_BASE_PROP);
        if (test != null && !test.isEmpty()) return test.endsWith("/") ? test : test + "/";
        String src = Defaults.xupersSource();
        if (src == null || src.isEmpty()) src = DEFAULT_SOURCE;
        String[] p = src.split("/");
        if (p.length != 3) p = DEFAULT_SOURCE.split("/");
        return "https://github.com/" + p[0] + "/" + p[1] + "/releases/download/" + p[2] + "/";
    }

    /**
     * The installed version as the app shows it, or null when not installed. May read the APK (about a
     * second for Crystal Clear), so call it off the main thread; the answer is remembered until the app changes.
     */
    static String installedVersion(Context c, Target t) {
        // Tests only: `setprop persist.aura.prueba.xuper <package>` makes that app look changed (clear it afterwards).
        if (t.pkg.equals(SystemInfo.prop("persist.aura.prueba.xuper").trim())) return "4.40.0";
        PackageInfo pi;
        try {
            pi = c.getPackageManager().getPackageInfo(t.pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
        String name = pi.versionName == null ? "" : pi.versionName;
        if (t.realVersion == null || pi.applicationInfo == null) return name;
        android.content.SharedPreferences p = c.getSharedPreferences("xuper_versions", Context.MODE_PRIVATE);
        String stamp = pi.lastUpdateTime + "|" + versionCode(pi) + "|";
        String cached = p.getString(t.pkg, "");
        if (cached.startsWith(stamp)) return cached.substring(stamp.length());
        String shown = shownVersion(t, new File(pi.applicationInfo.sourceDir), name);
        p.edit().putString(t.pkg, stamp + shown).apply();
        return shown;
    }

    /** {@code name} (Android's), or the target's real version when the APK's code contains it. */
    static String shownVersion(Target t, File apk, String name) {
        if (t.realVersion == null) return name;
        return dexHasString(apk, t.realVersion) ? t.realVersion : name;
    }

    /**
     * True when one of the APK's classes*.dex has exactly {@code value} as a string constant. In a dex file
     * every string is stored as its length, the characters and a 0 byte, so that whole sequence is searched.
     */
    static boolean dexHasString(File apk, String value) {
        byte[] text;
        try {
            text = value.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return false;
        }
        if (text.length > 127) return false;
        byte[] pattern = new byte[text.length + 2];
        pattern[0] = (byte) text.length;
        System.arraycopy(text, 0, pattern, 1, text.length);
        pattern[pattern.length - 1] = 0;
        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (!e.getName().matches("classes[0-9]*[.]dex")) continue;
                try (InputStream in = new BufferedInputStream(zip.getInputStream(e), 65536)) {
                    if (contains(in, pattern)) return true;
                }
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    /** Streaming search (the pattern has no repeated prefix worth a smarter algorithm). */
    private static boolean contains(InputStream in, byte[] pattern) throws IOException {
        byte[] buf = new byte[65536 + pattern.length];
        int keep = 0, n;
        while ((n = in.read(buf, keep, buf.length - keep)) > 0) {
            int end = keep + n;
            outer:
            for (int i = 0; i + pattern.length <= end; i++) {
                for (int j = 0; j < pattern.length; j++) if (buf[i + j] != pattern[j]) continue outer;
                return true;
            }
            keep = Math.min(pattern.length - 1, end);
            System.arraycopy(buf, end - keep, buf, 0, keep);
        }
        return false;
    }

    static File dir(Context c) {
        return new File(c.getCacheDir(), "xupers");
    }

    /** Removes every downloaded or half-downloaded file. */
    static void cleanup(Context c) {
        File[] files = dir(c).listFiles();
        if (files != null) for (File f : files) f.delete();
    }

    /**
     * Downloads the target's APK and checks it completely before anything is installed or removed.
     * Worker thread; an interrupt cancels it. Throws {@link Problem} with a message for the user.
     */
    static Check download(Context c, Target t, Progress progress) throws Problem {
        cleanup(c);
        File dir = dir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Problem(R.string.xr_err_storage, "no dir");
        String base = base();

        // 1. The published hash first: without it the file is not trusted.
        String expected;
        try {
            expected = expectedHash(new String(fetch(base + SUMS, null, null), "UTF-8"), t.file);
        } catch (FileNotFoundException e) {
            throw new Problem(R.string.xr_err_missing, base + SUMS);
        } catch (IOException e) {
            throw network(e);
        }
        if (expected == null) throw new Problem(R.string.xr_err_missing, t.file + " not in " + SUMS);

        // 2. The APK, hashed while it arrives; a partial file never keeps the final name.
        File apk = new File(dir, t.file);
        File part = new File(dir, t.file + ".part");
        String actual;
        try (OutputStream out = new FileOutputStream(part)) {
            actual = hex(fetch(base + t.file, out, progress));
        } catch (FileNotFoundException e) {
            part.delete();
            throw new Problem(R.string.xr_err_missing, base + t.file);
        } catch (IOException e) {
            part.delete();
            throw network(e);
        }
        if (part.length() == 0) {
            part.delete();
            throw new Problem(R.string.xr_err_corrupt, "empty");
        }
        if (!expected.equalsIgnoreCase(actual)) {
            part.delete();
            throw new Problem(R.string.xr_err_corrupt, "sha256 " + actual + " != " + expected);
        }
        if (!part.renameTo(apk)) {
            part.delete();
            throw new Problem(R.string.xr_err_storage, "rename");
        }

        // 3. It is the right app, it runs on this box, and how it relates to the installed one.
        try {
            if (Thread.currentThread().isInterrupted()) throw new Problem(R.string.xr_cancelled, "cancelled");
            return inspect(c, t, apk);
        } catch (Problem p) {
            apk.delete();
            throw p;
        }
    }

    /** The hash SHA256SUMS.txt lists for the target's file, or null (no internet, not listed). Worker thread. */
    static String publishedHash(Target t) {
        String sums = publishedSums();
        return sums == null ? null : expectedHash(sums, t.file);
    }

    /** The release's SHA256SUMS.txt, or null (no internet). Worker thread. */
    static String publishedSums() {
        try {
            return new String(fetch(base() + SUMS, null, null), "UTF-8");
        } catch (IOException e) {
            return null;
        }
    }

    /** SHA-256 of the installed app's APK (Android keeps the installed file byte for byte), or null. */
    static String installedHash(Context c, String pkg) {
        try {
            File apk = new File(c.getPackageManager().getApplicationInfo(pkg, 0).sourceDir);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new BufferedInputStream(new java.io.FileInputStream(apk), 65536)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return hex(md.digest());
        } catch (PackageManager.NameNotFoundException | IOException | NoSuchAlgorithmException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static Check inspect(Context c, Target t, File apk) throws Problem {
        PackageManager pm = c.getPackageManager();
        PackageInfo info = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
        // The hash already proved the file is the published one: if Android cannot read it, it was made for a
        // newer Android than this box has (older package managers reject the newer format outright).
        if (info == null || info.applicationInfo == null) throw new Problem(R.string.xr_err_device, "unreadable apk");
        if (!t.pkg.equals(info.packageName)) {
            throw new Problem(R.string.xr_err_wrong_app, info.packageName + " != " + t.pkg);
        }
        if (Build.VERSION.SDK_INT >= 24 && info.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT) {
            throw new Problem(R.string.xr_err_device, "minSdk " + info.applicationInfo.minSdkVersion);
        }
        if (!abiFits(apk)) throw new Problem(R.string.xr_err_device, "abi");

        String installedName = null;
        long installedCode = 0;
        boolean sameSigner = true;
        try {
            PackageInfo have = pm.getPackageInfo(t.pkg, PackageManager.GET_SIGNATURES);
            installedName = have.versionName == null ? "" : have.versionName;
            installedCode = versionCode(have);
            sameSigner = signer(have.signatures).equals(signer(info.signatures));
        } catch (PackageManager.NameNotFoundException e) {
            // Not installed: a plain install.
        }
        if (installedName != null) installedName = installedVersion(c, t);
        return new Check(apk, shownVersion(t, apk, info.versionName == null ? "" : info.versionName),
                versionCode(info), installedName, installedCode, sameSigner);
    }

    /** True when the APK has no native code, or has it for one of this box's processors. */
    private static boolean abiFits(File apk) {
        Set<String> abis = new HashSet<>();
        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("lib/") && n.endsWith(".so")) {
                    String[] p = n.split("/");
                    if (p.length >= 3) abis.add(p[1]);
                }
            }
        } catch (IOException e) {
            return false;
        }
        if (abis.isEmpty()) return true;
        String[] supported = Build.VERSION.SDK_INT >= 21 ? Build.SUPPORTED_ABIS
                : new String[] {Build.CPU_ABI, Build.CPU_ABI2};
        for (String a : supported) if (a != null && abis.contains(a)) return true;
        return false;
    }

    /** Free space for the download plus Android's own copy while installing. */
    static boolean enoughSpace(Context c) {
        try {
            long free = new StatFs(c.getCacheDir().getPath()).getAvailableBytes();
            return free > 3L * 60 * 1024 * 1024;
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** The hash listed for {@code name}, from "hash  name" or "hash *name" lines. */
    static String expectedHash(String sums, String name) {
        for (String line : sums.split("\r?\n")) {
            String[] p = line.trim().split("\\s+", 2);
            if (p.length != 2) continue;
            String file = p[1].startsWith("*") ? p[1].substring(1) : p[1];
            if (file.equals(name) && p[0].matches("(?i)[0-9a-f]{64}")) return p[0].toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private static Problem network(IOException e) {
        if ("cancelled".equals(e.getMessage())) return new Problem(R.string.xr_cancelled, "cancelled");
        return new Problem(R.string.xr_err_network, String.valueOf(e));
    }

    /**
     * GETs {@code url} (following GitHub's redirect). With a sink, streams into it and returns the SHA-256;
     * without one, returns the (small) body. Fails if the transfer stops before Content-Length.
     */
    private static byte[] fetch(String url, OutputStream sink, Progress progress) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            // GitHub rejects requests without a User-Agent; this one says nothing about the device.
            c.setRequestProperty("User-Agent", "Aura-Launcher");
            int code = c.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) throw new FileNotFoundException(url);
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
            long limit = sink == null ? 64 * 1024 : MAX_APK_BYTES;
            long length = c.getContentLength();
            if (length > limit) throw new IOException("too large");
            OutputStream out = sink != null ? sink : new ByteArrayOutputStream();
            long total = 0;
            int shown = -2;
            try (InputStream in = new BufferedInputStream(c.getInputStream())) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("cancelled");
                    total += n;
                    if (total > limit) throw new IOException("too large");
                    out.write(buffer, 0, n);
                    md.update(buffer, 0, n);
                    int percent = length > 0 ? (int) Math.min(100, total * 100 / length) : -1;
                    if (progress != null && percent != shown) {
                        shown = percent;
                        progress.at(percent);
                    }
                }
            }
            if (Thread.currentThread().isInterrupted()) throw new IOException("cancelled");
            if (length > 0 && total != length) throw new IOException("incomplete " + total + "/" + length);
            return sink == null ? ((ByteArrayOutputStream) out).toByteArray() : md.digest();
        } finally {
            c.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    static long versionCode(PackageInfo pi) {
        return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
    }

    private static String signer(Signature[] signatures) {
        if (signatures == null || signatures.length == 0) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (Signature s : signatures) md.update(s.toByteArray());
            return hex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }
}
