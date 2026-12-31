package com.jajua.aura;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 1.6.6: right after Aura updates itself, the notice that some apps have a new build ("Actualiza Xuper GM y Telelatino
 * GM"), so they are not left on one that stops working. HomeActivity shows it once per Aura version, only if the
 * release has a build the box does not ({@link XuperSwap#outdated}). It starts by itself after {@link #WAIT_S} seconds
 * (the box may have updated at night, with nobody there). «Después» leaves them to the usual check, hours later.
 */
public final class AppsNoticeActivity extends Activity {
    static final String EXTRA_NAMES = "names";
    private static final int WAIT_S = 30;
    private static final int AMBER = 0xFFFFB74D, GREEN = 0xFF7BD88F;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String names;
    private int left = WAIT_S;
    private TextView title, text, now, later;
    private boolean updating;

    private final Runnable countdown = new Runnable() {
        @Override
        public void run() {
            if (updating) return;
            if (left <= 0) {
                update();
                return;
            }
            now.setText("Actualizar ahora (" + left-- + ")");
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        names = getIntent().getStringExtra(EXTRA_NAMES);
        if (names == null) names = "tus apps";
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(build());
        main.post(countdown);
    }

    /** Aura is in front here too: the apps can be replaced (see XuperSwap.builds). */
    @Override
    protected void onStart() {
        super.onStart();
        XuperSwap.guideShown = true;
    }

    @Override
    protected void onStop() {
        XuperSwap.guideShown = false;
        super.onStop();
        if (!isFinishing()) finish(); // Another app was opened: the home screen's check goes on with it.
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (!updating) XuperSwap.noticeDone(this, true);
        super.onDestroy();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void update() {
        if (updating) return;
        updating = true;
        main.removeCallbacks(countdown);
        later.setVisibility(View.GONE);
        now.setVisibility(View.GONE);
        title.setText("Actualizando tus apps…");
        text.setText("Preparando la descarga…\n\nNo apagues la TV Box.");
        final Context app = getApplicationContext();
        XuperSwap.noticeDone(app, false);
        main.postDelayed(progress, 300);
        new Thread(() -> {
            // The usual check may be under way (it leaves the builds for this notice): wait for it.
            for (int i = 0; i < 120 && XuperSwap.running(); i++) android.os.SystemClock.sleep(1000);
            XuperSwap.run(app);
            java.util.List<String> rest = XuperSwap.outdated(app);
            final boolean ok = rest != null && rest.isEmpty();
            main.post(() -> done(ok));
        }, "aura-apps-aviso").start();
    }

    private final Runnable progress = new Runnable() {
        @Override
        public void run() {
            String app = XuperSwap.working();
            if (app != null) text.setText("Instalando " + app + "…\n\nNo apagues la TV Box.");
            main.postDelayed(this, 300);
        }
    };

    private void done(boolean ok) {
        if (isFinishing() || isDestroyed()) return;
        main.removeCallbacks(progress);
        title.setText(ok ? "✓  ¡Listo!" : "No se pudo terminar");
        title.setTextColor(ok ? GREEN : AMBER);
        text.setText(ok ? "Ya tienes la última versión de " + names + "."
                : "Revisa tu internet. Aura lo intentará de nuevo sola; también puedes hacerlo en «Revisión de apps».");
        now.setText("Continuar");
        now.setVisibility(View.VISIBLE);
        now.setOnClickListener(v -> finish());
        now.requestFocus();
        if (ok) main.postDelayed(this::finish, 15_000);
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        AuraView aura = new AuraView(this);
        root.addView(aura, new FrameLayout.LayoutParams(-1, -1));
        aura.setTint(AMBER);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.u(36), Ui.u(30), Ui.u(36), Ui.u(28));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1AFFFFFF);
        bg.setStroke(Math.max(1, Ui.u(1)), 0x26FFFFFF);
        bg.setCornerRadius(Ui.uf(22));
        card.setBackground(bg);
        root.addView(card, new FrameLayout.LayoutParams(Ui.u(620), -2, Gravity.CENTER));

        TextView kicker = Ui.text(this, 12.5f, Ui.medium, 1f);
        kicker.setText("ACTUALIZACIÓN DE APPS");
        kicker.setTextColor(AMBER);
        kicker.setLetterSpacing(0.12f);
        card.addView(kicker);
        title = Ui.text(this, 28, Ui.medium, 1f);
        title.setSingleLine(false);
        title.setGravity(Gravity.CENTER);
        title.setText("Actualiza " + names);
        card.addView(title, lp(10));
        text = Ui.text(this, 16, Ui.regular, 0.85f);
        text.setSingleLine(false);
        text.setEllipsize(null);
        text.setGravity(Gravity.CENTER);
        text.setText("Hay una versión nueva. Las anteriores pueden dejar de funcionar.\n\n"
                + "Tarda unos minutos y no tienes que hacer nada más.");
        card.addView(text, lp(14));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        buttons.setClipChildren(false);
        buttons.setClipToPadding(false);
        buttons.setPadding(Ui.u(8), Ui.u(4), Ui.u(8), Ui.u(4));
        later = button("Después", false);
        now = button("Actualizar ahora", true);
        buttons.addView(later);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, -2);
        nlp.leftMargin = Ui.u(16);
        buttons.addView(now, nlp);
        card.addView(buttons, lp(24));
        later.setOnClickListener(v -> finish());
        now.setOnClickListener(v -> update());
        later.setNextFocusLeftId(later.getId());
        now.setNextFocusRightId(now.getId());
        now.post(now::requestFocus);
        return root;
    }

    private TextView button(String label, boolean primary) {
        final TextView b = Ui.text(this, 16, Ui.medium, 1f);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.u(26), Ui.u(11), Ui.u(26), Ui.u(11));
        final GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(Ui.uf(22));
        b.setBackground(d);
        b.setId(View.generateViewId());
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setClickable(true);
        if (Build.VERSION.SDK_INT >= 26) b.setDefaultFocusHighlightEnabled(false);
        final int rest = primary ? 0x33FFB74D : 0x1FFFFFFF;
        d.setColor(rest);
        b.setOnFocusChangeListener((v, has) -> {
            d.setColor(has ? 0xFFF5F5F7 : rest);
            b.setTextColor(has ? 0xFF07080B : Ui.TEXT);
        });
        return b;
    }

    private static LinearLayout.LayoutParams lp(float top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = Ui.u(top);
        return p;
    }
}
