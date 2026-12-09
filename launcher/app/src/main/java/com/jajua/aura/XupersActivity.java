package com.jajua.aura;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * «Revisión de Xupers» (the home screen's tile, 1.6.2): each recommended Xuper on one line with its state against the
 * "xupers" release (up to date, a better build, missing, another version), OK puts the right one on through
 * {@link ReinstallActivity}; below, the new apps and updates of the "apps" release ({@link AppsCatalog}), OK opens
 * {@link AppsActivity} to install them. Aura's own update lives in «Sistema».
 */
public final class XupersActivity extends Activity {
    /** The Xupers checked here, in the order of Favorites. */
    private static final String[] PKGS = {XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG};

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
        load();
    }

    /** Back from an install: look again. */
    @Override
    protected void onRestart() {
        super.onRestart();
        load();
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
            List<State> states = new ArrayList<>();
            for (String pkg : PKGS) {
                State s = new State();
                s.t = XuperApps.target(pkg);
                if (s.t == null) continue;
                s.have = XuperApps.installedVersion(app, s.t);
                s.known = sums != null;
                if (s.have != null && sums != null) {
                    String want = XuperApps.expectedHash(sums, s.t.file);
                    s.matches = want != null && want.equalsIgnoreCase(XuperApps.installedHash(app, pkg));
                }
                states.add(s);
            }
            main.post(() -> {
                if (mine != run || isFinishing()) return;
                showXupers(states);
                loadApps(mine);
            });
        }, "aura-xupers-review").start();
    }

    private void showXupers(List<State> states) {
        panel.list.removeAllViews();
        panel.section(this, R.string.xv_sec_xupers);
        int pending = 0;
        SidePanel.Row first = null;
        for (State s : states) {
            String sub;
            boolean force = false;
            if (s.have == null) {
                sub = getString(R.string.xv_missing);
                pending++;
            } else if (!s.known) {
                sub = getString(R.string.xv_offline, s.have);
            } else if (s.matches) {
                sub = getString(R.string.xv_ok, s.have);
            } else if (s.t.recommended.equals(s.have)) {
                sub = getString(R.string.xv_better);
                force = true;
                pending++;
            } else {
                sub = getString(R.string.xv_other, s.have, s.t.recommended);
                pending++;
            }
            final boolean now = s.have == null || force;
            final boolean forceIt = force;
            final String pkg = s.t.pkg;
            SidePanel.Row r = panel.row(this, null, getString(s.t.label), sub, null, v -> startActivity(
                    new Intent(this, ReinstallActivity.class).putExtra(ReinstallActivity.EXTRA_PKG, pkg)
                            .putExtra(ReinstallActivity.EXTRA_NOW, now)
                            .putExtra(ReinstallActivity.EXTRA_FORCE, forceIt)));
            if (first == null) first = r;
        }
        boolean offline = !states.isEmpty() && !states.get(0).known;
        panel.setSubtitle(offline ? getString(R.string.xv_no_internet)
                : pending == 0 ? getString(R.string.xv_all_ok) : getString(R.string.xv_some, pending));
        if (first != null) first.view.requestFocus();
    }

    /** The "apps" release: new apps and updates for this box (the first look at a new file downloads it once). */
    private void loadApps(final int mine) {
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
                int at = panel.list.getChildCount();
                if (got == null) {
                    panel.row(this, null, getString(R.string.xv_apps_error), null, null, v -> load());
                } else if (got.isEmpty()) {
                    panel.row(this, null, getString(R.string.xv_apps_none), null, null, v -> load());
                } else {
                    for (AppsCatalog.Offer o : got) {
                        panel.row(this, null, o.label, getString(o.update ? R.string.xv_app_update
                                : R.string.xv_app_new, o.versionName), null, v -> {
                            AppsCatalog.last = got;
                            startActivity(new Intent(this, AppsActivity.class));
                        });
                    }
                }
                more();
            });
        }, "aura-xupers-apps").start();
    }

    private void more() {
        panel.section(this, R.string.xv_sec_more);
        panel.row(this, null, getString(R.string.xr_button), getString(R.string.xv_reinstall_sub), null,
                v -> startActivity(new Intent(this, ReinstallActivity.class)));
    }
}
