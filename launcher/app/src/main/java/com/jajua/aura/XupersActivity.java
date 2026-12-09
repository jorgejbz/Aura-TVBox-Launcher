package com.jajua.aura;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * «Revisión de Xupers» (the home screen's tile, 1.6.2): each recommended Xuper on one line with its state against the
 * "xupers" release (up to date, a better build, missing, another version), OK puts the right one on through
 * {@link ReinstallActivity}; below, the new apps and updates of the "apps" release ({@link AppsCatalog}), OK opens
 * {@link AppsActivity} to install them; then «Más versiones de Xuper» (Crystal Clear, Magis TV), each with its
 * recommended version. Aura's own update lives in «Sistema».
 */
public final class XupersActivity extends Activity {
    /** The Xupers checked here, in the order of Favorites. */
    private static final String[] PKGS = XuperSwap.BUILDS;
    /** The earlier Xupers, offered below the new apps. */
    private static final String[] OLD = {XuperApps.CRYSTAL_PKG, XuperApps.MAGIS_PKG};
    /** The amber of the home tile's update number: a line with something to update wears it. */
    private static final int AMBER = 0xFFFFB74D;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SidePanel panel;
    private int run;

    /** One Xuper's state. */
    private static final class State {
        XuperApps.Target t;
        String have;        // installed version, null when missing
        boolean matches;    // the installed file is the release's
        boolean known;      // the release could be read
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        panel = SidePanel.show(this, getString(R.string.xv_title));
        panel.backHint(this, R.string.xv_back_a, R.string.xv_back_key, R.string.xv_back_b);
        load();
    }

    private boolean started;

    /** Back from an install (its window sits over this one, so this only pauses): look again. */
    @Override
    protected void onResume() {
        super.onResume();
        if (started) load();
        started = true;
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    private void load() {
        final int mine = ++run;
        panel.setSubtitle(getString(R.string.xv_checking));
        panel.list.removeAllViews();
        final Context app = getApplicationContext();
        new Thread(() -> {
            String sums = XuperApps.publishedSums();
            List<State> states = states(app, PKGS, sums), old = states(app, OLD, sums);
            if (sums != null) XuperSwap.setPending(app, pending(states));
            main.post(() -> {
                if (mine != run || isFinishing()) return;
                panel.list.removeAllViews();
                panel.section(this, R.string.xv_sec_xupers);
                SidePanel.Row first = rows(states);
                if (first != null) first.view.requestFocus();
                int n = pending(states);
                boolean offline = sums == null;
                panel.setSubtitle(offline ? getString(R.string.xv_no_internet)
                        : n == 0 ? getString(R.string.xv_all_ok) : getString(R.string.xv_some, n));
                loadApps(mine, old);
            });
        }, "aura-xupers-review").start();
    }

    private static List<State> states(Context app, String[] pkgs, String sums) {
        List<State> out = new ArrayList<>();
        for (String pkg : pkgs) {
            State s = new State();
            s.t = XuperApps.target(pkg);
            if (s.t == null) continue;
            s.have = XuperApps.installedVersion(app, s.t);
            s.known = sums != null;
            if (s.have != null && sums != null) {
                String want = XuperApps.expectedHash(sums, s.t.file);
                s.matches = want != null && want.equalsIgnoreCase(XuperApps.installedHash(app, pkg));
            }
            out.add(s);
        }
        return out;
    }

    /** Installed Xupers that are not the release's file (the tile's number counts them). */
    private static int pending(List<State> states) {
        int n = 0;
        for (State s : states) if (s.have != null && s.known && !s.matches) n++;
        return n;
    }

    /** One line per Xuper, with the recommended version; OK puts the release's file on. Returns the first. */
    private SidePanel.Row rows(List<State> states) {
        SidePanel.Row first = null;
        for (State s : states) {
            String rec = s.t.recommended, sub;
            boolean force = false;
            int tag = 0;
            if (s.have == null) {
                sub = getString(R.string.xv_missing, rec);
            } else if (!s.known) {
                sub = getString(R.string.xv_offline, s.have, rec);
            } else if (s.matches) {
                sub = getString(R.string.xv_ok, s.have);
            } else if (rec.equals(s.have)) {
                sub = getString(R.string.xv_better, rec);
                force = true;
                tag = R.string.xv_tag_update;
            } else {
                sub = getString(R.string.xv_other, s.have, rec);
                tag = R.string.xv_tag_check;
            }
            final boolean now = s.have == null || force;
            final boolean forceIt = force;
            final String pkg = s.t.pkg;
            SidePanel.Row r = panel.row(this, null, getString(s.t.label), sub, null, v -> startActivity(
                    new Intent(this, ReinstallActivity.class).putExtra(ReinstallActivity.EXTRA_PKG, pkg)
                            .putExtra(ReinstallActivity.EXTRA_NOW, now)
                            .putExtra(ReinstallActivity.EXTRA_FORCE, forceIt)));
            wrap(r);
            if (tag != 0) highlight(r, tag);
            if (first == null) first = r;
        }
        return first;
    }

    /** A line with an update: amber state, a soft amber background and a tag at the right («ACTUALIZACIÓN»). */
    private void highlight(SidePanel.Row r, int tag) {
        r.sub.setTextColor(AMBER);
        r.sub.setAlpha(1f);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, new ColorDrawable(SidePanel.FOCUS));
        bg.addState(new int[0], new ColorDrawable(0x1FFFB74D));
        r.view.setBackground(bg);
        TextView t = Ui.text(this, 7.5f, Ui.medium, 1f);
        t.setText(tag);
        t.setTextColor(0xFF1E1E1E);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(AMBER);
        pill.setCornerRadius(Ui.uf(10));
        t.setBackground(pill);
        t.setPadding(Ui.u(9), Ui.u(4), Ui.u(9), Ui.u(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.u(10);
        ((LinearLayout) r.view).addView(t, lp);
    }

    /** Up to two lines under a name, so a long state ("Hay una versión mejorada…") is never cut. */
    private static void wrap(SidePanel.Row r) {
        r.sub.setSingleLine(false);
        r.sub.setMaxLines(2);
    }

    /** The "apps" release: new apps and updates for this box (the first look at a new file downloads it once). */
    private void loadApps(final int mine, final List<State> old) {
        panel.section(this, R.string.xv_sec_apps);
        final SidePanel.Row wait = panel.row(this, null, getString(R.string.xv_apps_checking), null, null, v -> { });
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<AppsCatalog.Offer> offers;
            try {
                offers = AppsCatalog.check(app, (what, pct) -> main.post(() -> {
                    if (mine == run) wait.setSub(getString(R.string.apps_checking_file, what)
                            + (pct >= 0 ? "  " + pct + " %" : ""));
                }));
            } catch (Exception e) {
                offers = null;
            }
            final List<AppsCatalog.Offer> got = offers;
            main.post(() -> {
                if (mine != run || isFinishing()) return;
                panel.list.removeView(wait.view);
                if (got == null) {
                    panel.row(this, null, getString(R.string.xv_apps_error), null, null, v -> load());
                } else if (got.isEmpty()) {
                    panel.row(this, null, getString(R.string.xv_apps_none), null, null, v -> load());
                } else {
                    for (AppsCatalog.Offer o : got) {
                        SidePanel.Row r = panel.row(this, null, o.label, getString(o.update
                                ? R.string.xv_app_update : R.string.xv_app_new, o.versionName), null, v -> {
                            AppsCatalog.last = got;
                            startActivity(new Intent(this, AppsActivity.class));
                        });
                        wrap(r);
                        if (o.update) highlight(r, R.string.xv_tag_update);
                    }
                }
                panel.section(this, R.string.xv_sec_more);
                rows(old);
            });
        }, "aura-xupers-apps").start();
    }
}
