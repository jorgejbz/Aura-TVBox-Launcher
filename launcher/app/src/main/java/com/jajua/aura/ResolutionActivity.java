package com.jajua.aura;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;

import java.util.List;

/**
 * Ajustes › Resolución de pantalla: "Automática" (the best the TV takes at 60 Hz) or any mode the connected TV
 * accepts. After a change the screen asks «¿Se ve bien?» and goes back to the previous mode by itself after
 * 15 seconds, so a TV that shows nothing in the new mode never leaves the person without a picture.
 */
public final class ResolutionActivity extends Activity {
    private static final int CONFIRM_S = 15;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SidePanel panel;
    private List<Hdmi.Mode> modes;
    private Hdmi.Mode now;
    private boolean busy;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Hdmi.choosing = true;
        panel = SidePanel.show(this, getString(R.string.res_title));
        panel.setSubtitle(getString(R.string.res_reading));
        load();
    }

    @Override
    protected void onDestroy() {
        Hdmi.choosing = false;
        super.onDestroy();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    /** Reads the TV's modes off the main thread (HiSilicon reads them through the box's shell). */
    private void load() {
        new Thread(() -> {
            List<Hdmi.Mode> m = Hdmi.modes(getApplicationContext());
            Hdmi.Mode n = Hdmi.current(getApplicationContext(), m);
            main.post(() -> {
                if (isFinishing()) return;
                modes = m;
                now = n;
                build();
            });
        }, "aura-res").start();
    }

    private void build() {
        panel.list.removeAllViews();
        if (modes.isEmpty()) {
            panel.setSubtitle(getString(R.string.res_none));
            return;
        }
        panel.setSubtitle(now == null ? null : getString(R.string.res_now, now.label()));
        String choice = Hdmi.choice(this);
        Hdmi.Mode auto = Hdmi.auto(modes);
        boolean isAuto = Hdmi.AUTO.equals(choice);
        SidePanel.Row first = panel.row(this, null, mark(isAuto) + getString(R.string.res_auto),
                getString(R.string.res_auto_sub, auto.label()), null, v -> pick(auto, true));
        panel.section(this, R.string.res_sec_tv);
        for (Hdmi.Mode m : modes) {
            boolean chosen = !isAuto && m.key != null && m.key.equals(choice);
            panel.row(this, null, mark(chosen) + m.label(), hint(m), null, v -> pick(m, false));
        }
        first.view.requestFocus();
    }

    private static String mark(boolean on) {
        return on ? "✓  " : "";
    }

    private String hint(Hdmi.Mode m) {
        if (m.w >= 3840 && m.hz < 50) return getString(R.string.res_hint_4k30);
        if (m.hz >= 59 && !m.interlaced) return getString(R.string.res_hint_smooth);
        return null;
    }

    /** Sets the mode and asks whether it looks right; no answer in 15 s puts the previous one back. */
    private void pick(Hdmi.Mode m, boolean auto) {
        if (busy) return;
        final Hdmi.Mode before = now;
        final String tv = Hdmi.tv(modes);
        if (m.same(before)) {
            Hdmi.choose(this, auto ? Hdmi.AUTO : m.key, tv, m.key);
            build();
            return;
        }
        busy = true;
        panel.setSubtitle(getString(R.string.res_changing));
        new Thread(() -> {
            boolean ok = Hdmi.set(getApplicationContext(), m);
            main.post(() -> {
                busy = false;
                if (isFinishing()) return;
                if (!ok) {
                    panel.setSubtitle(getString(R.string.res_failed));
                    return;
                }
                now = m;
                panel.setSubtitle(getString(R.string.res_now, m.label()));
                confirm(m, auto, before, tv);
            });
        }, "aura-res-set").start();
    }

    private void confirm(Hdmi.Mode m, boolean auto, Hdmi.Mode before, String tv) {
        final int[] left = {CONFIRM_S};
        final AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(R.string.res_ok_q)
                .setMessage(getString(R.string.res_ok_msg, m.label(), left[0]))
                .setPositiveButton(R.string.res_keep, null)
                .setNegativeButton(R.string.res_back, null)
                .setCancelable(false)
                .show();
        final boolean[] answered = {false};
        Runnable revert = () -> {
            if (answered[0]) return;
            answered[0] = true;
            d.dismiss();
            if (before == null) {
                build();
                return;
            }
            busy = true;
            new Thread(() -> {
                Hdmi.set(getApplicationContext(), before);
                main.post(() -> {
                    busy = false;
                    now = before;
                    if (!isFinishing()) build();
                });
            }, "aura-res-back").start();
        };
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (answered[0]) return;
                left[0]--;
                if (left[0] <= 0) {
                    revert.run();
                    return;
                }
                d.setMessage(getString(R.string.res_ok_msg, m.label(), left[0]));
                main.postDelayed(this, 1000);
            }
        };
        main.postDelayed(tick, 1000);
        Button keep = d.getButton(AlertDialog.BUTTON_POSITIVE);
        keep.setOnClickListener(v -> {
            answered[0] = true;
            d.dismiss();
            Hdmi.choose(this, auto ? Hdmi.AUTO : m.key, tv, m.key);
            build();
        });
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> revert.run());
        keep.requestFocus();
    }
}
