package com.jajua.aura;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Ordered list of favourite packages. Until the user edits it, known media apps are suggested. */
final class Favorites {
    private static final String PREFS = "aura";
    private static final String KEY = "favorites";
    /**
     * XuperAmigOnlyTV: a default favourite from 1.4.3 (in YouTube's place) to 1.6.3. It stopped working: since 1.6.4
     * Telelatino GM takes its place and Aura uninstalls it ({@link #XUPER_SWAPS}).
     */
    static final String AMIGONLY = "com.xuper.amigonly.tv.new";
    private static final String YOUTUBE = "com.google.android.youtube.tv";

    /**
     * Each new Xuper takes the place of an old one ({old, new} pairs, see {@link XuperSwap}): the factory row is
     * Stremio, Crystal Clear, Magis TV, so Xuper TV comes second (and gets Crystal Clear's remote button) and
     * Xuper X1X third. Since 1.5.8 Xuper X1X replaces Xuper GM (1.5.7's third Xuper, it overheats the box), and on a
     * box that never had Xuper GM it takes Magis TV's place directly.
     *
     * A third element names the preference that marks the pair done (without it: the new app's package, as 1.5.7
     * saved it); a fourth one, a pair of an earlier Aura that already swapped that old app: once that one is done, an
     * old app found there was put back on purpose ("Reinstalar Xuper’s") and is left alone.
     */
    static final String[][] XUPER_SWAPS = {
            {XuperApps.CRYSTAL_PKG, XuperApps.TV_PKG},
            // Magis TV first: on a box that never had Xuper GM, it is the one removed before Xuper X1X is installed.
            {XuperApps.MAGIS_PKG, XuperApps.X1X_PKG, "x1x_from_magis", XuperApps.OLD_GM_PKG}, // 1.5.7 keyed it by package
            // 1.5.8's {Xuper GM -> Xuper X1X} is gone: since 1.6 Xuper GM stays, next to Xuper X1X (XuperSwap.ADDS).
            {AMIGONLY, XuperApps.TELELATINO_PKG, "telelatino_164"}, // 1.6.4; a box without the old one gets the new one too
    };

    private static final String STREMIO = "com.stremio.one";
    /**
     * 1.6: the three Xupers and Telelatino GM (XuperAmigOnlyTV before 1.6.4) lead the row in this order; Stremio
     * leaves it (Xuper GM takes its place) but stays installed and in «Apps». The person's own row gets the same change once ({@link #order16}).
     */
    static final List<String> XUPERS = Arrays.asList(XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG,
            XuperApps.TELELATINO_PKG);
    private static final String ORDER_16 = "favorites_16";

    private static final List<String> DEFAULTS = Arrays.asList(
            XuperApps.TV_PKG,
            XuperApps.X1X_PKG,
            XuperApps.GM_PKG,
            XuperApps.TELELATINO_PKG,
            "com.netflix.ninja",
            "com.amazon.amazonvideo.livingroom",
            "com.disney.disneyplus",
            "com.wbd.stream",
            "com.spotify.tv.android",
            "com.plexapp.android",
            "org.xbmc.kodi",
            "org.videolan.vlc");

    private Favorites() {}

    /** Only packages that are installed right now, so the row never shows a dead card. */
    static List<String> get(Context c, Set<String> installed) {
        String saved = prefs(c).getString(KEY, null);
        List<String> baked = Defaults.favorites();
        if (baked != null && baked.contains(YOUTUBE) && !baked.contains(AMIGONLY)) {
            // Boxes prepared before 1.4.3 have YouTube in their factory list: XuperAmigOnlyTV takes its
            // place. Only while the person never edited the row (then "saved" is used instead).
            baked = new ArrayList<>(baked);
            baked.set(baked.indexOf(YOUTUBE), AMIGONLY);
        }
        if (baked != null) {
            // Factory lists made before 1.5.7 name Magis TV and Crystal Clear: once the new Xuper is installed it
            // shows in the old one's place (until then the old one stays, so the row is never left without them).
            baked = new ArrayList<>(baked);
            for (String[] s : XUPER_SWAPS) {
                int at = baked.indexOf(s[0]);
                if (at >= 0 && installed.contains(s[1]) && !baked.contains(s[1])) baked.set(at, s[1]);
            }
        }
        if (baked != null) baked = lead(baked, true);
        List<String> source = saved == null ? (baked != null ? baked : DEFAULTS)
                : saved.isEmpty() ? new ArrayList<String>() : Arrays.asList(saved.split(","));
        List<String> out = new ArrayList<>();
        for (String pkg : source) {
            if (installed.contains(pkg) && !out.contains(pkg)) out.add(pkg);
        }
        return out;
    }

    /** {@link #XUPERS} first, in order, then the rest as it was; {@code dropStremio}: Stremio leaves the row. */
    private static List<String> lead(List<String> row, boolean dropStremio) {
        List<String> out = new ArrayList<>(XUPERS);
        for (String pkg : row) {
            if (out.contains(pkg) || (dropStremio && STREMIO.equals(pkg))) continue;
            out.add(pkg);
        }
        return out;
    }

    /**
     * 1.6, once: a row the person edited gets Xuper GM in Stremio's place and the four Xupers first, the rest in the
     * person's own order. Apps that are not installed are left out of the row anyway (see {@link #get}).
     */
    static void order16(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean(ORDER_16, false)) return;
        String saved = p.getString(KEY, null);
        if (saved != null && !saved.isEmpty()) set(c, lead(Arrays.asList(saved.split(",")), true));
        p.edit().putBoolean(ORDER_16, true).apply();
    }

    static void set(Context c, List<String> packages) {
        prefs(c).edit().putString(KEY, TextUtils.join(",", packages)).apply();
    }

    /**
     * The person's own row (only if they edited it): {@code newPkg} goes where {@code oldPkg} was, or is left out if
     * the old one was not in it. The unedited row follows the factory list and needs nothing (see {@link #get}).
     */
    static void replace(Context c, String oldPkg, String newPkg) {
        String saved = prefs(c).getString(KEY, null);
        if (saved == null || saved.isEmpty()) return;
        List<String> list = new ArrayList<>(Arrays.asList(saved.split(",")));
        int at = list.indexOf(oldPkg);
        if (at < 0) return;
        if (list.contains(newPkg)) list.remove(at);
        else list.set(at, newPkg);
        set(c, list);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
