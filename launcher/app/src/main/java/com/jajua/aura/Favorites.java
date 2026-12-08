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
    /** XuperAmigOnlyTV: a default favourite since 1.4.3, in YouTube's place. */
    static final String AMIGONLY = "com.xuper.amigonly.tv.new";
    private static final String YOUTUBE = "com.google.android.youtube.tv";

    /**
     * Since 1.5.7 each new Xuper takes the place of an old one ({old, new} pairs): the factory row is Stremio,
     * Crystal Clear, Magis TV, so Xuper TV comes second (and gets Crystal Clear's remote button) and Xuper GM third.
     */
    static final String[][] XUPER_SWAPS = {
            {XuperApps.CRYSTAL_PKG, XuperApps.TV_PKG},
            {XuperApps.MAGIS_PKG, XuperApps.GM_PKG},
    };

    private static final List<String> DEFAULTS = Arrays.asList(
            "com.stremio.one",
            XuperApps.TV_PKG,
            XuperApps.GM_PKG,
            AMIGONLY,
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
        List<String> source = saved == null ? (baked != null ? baked : DEFAULTS)
                : saved.isEmpty() ? new ArrayList<String>() : Arrays.asList(saved.split(","));
        List<String> out = new ArrayList<>();
        for (String pkg : source) {
            if (installed.contains(pkg) && !out.contains(pkg)) out.add(pkg);
        }
        return out;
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
