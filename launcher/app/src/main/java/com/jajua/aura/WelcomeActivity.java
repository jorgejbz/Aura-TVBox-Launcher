package com.jajua.aura;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The first time a box is switched on: four short steps so the new owner has nothing to guess.
 *
 * 1. The remote: batteries in, then the clear button at its top right (it pairs the remote with the box). The step
 *    moves on by itself with the first button that arrives, so it works even when the remote did not work before.
 * 2. Internet: cable or Wi-Fi; moves on by itself once there is internet.
 * 3. Date and time (ClockFix): set from the internet, shown, then on.
 * 4. A short tour: where the guide, the tutorials, "¿No funciona?" and support are. «Empezar» opens the guide.
 *
 * Shown once (until a factory reset). Boxes that were already in use when Aura got this screen never see it.
 */
public final class WelcomeActivity extends Activity {
    private static final String PREFS = "welcome";
    private static final String DONE = "done";
    /** Set by Ajustes > "Dejar lista para el cliente": the welcome shows again whatever the boot count. */
    private static final String FOR_CLIENT = "for_client";
    /** A box just reset in the shop has a low boot count; one in use for weeks does not. */
    private static final int NEW_BOX_BOOTS = 10;

    private static final int STEP_REMOTE = 0, STEP_NET = 1, STEP_CLOCK = 2, STEP_TOUR = 3, STEPS = 4;
    private static final int GREEN = 0xFF7BD88F, AMBER = 0xFFFFB74D, RED = 0xFFFF8A65;

    private final Handler main = new Handler(Looper.getMainLooper());
    private int step = -1;
    private FrameLayout stage;
    private LinearLayout dots;
    private TextView status;
    private boolean remoteOk;
    private long netSince;
    private boolean clockStarted;

    /**
     * Ajustes > "Dejar lista para el cliente": next start is a first start for its owner. The welcome shows
     * (remote, Wi-Fi, clock; at its end ADB closes), and the recommendations show again. commit(): the seller
     * unplugs the box right after.
     */
    static void markForClient(Context c) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(FOR_CLIENT, true).putBoolean(DONE, false).commit();
        RecommendationsActivity.showAgain(c);
    }

    static boolean due(Context c) {
        // Tests only: `setprop persist.aura.bienvenida 1` shows it on every start of Aura ("tour": straight at the
        // last step). Clear it afterwards.
        String test = SystemInfo.prop("persist.aura.bienvenida");
        if ("1".equals(test) || "tour".equals(test)) return true;
        SharedPreferences p = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        if (p.getBoolean(FOR_CLIENT, false)) return true;
        if (p.getBoolean(DONE, false)) return false;
        int boot = BoxCare.bootCount(c);
        if (boot >= 0 && boot > NEW_BOX_BOOTS) {
            // A box already in use: never later either.
            p.edit().putBoolean(DONE, true).apply();
            return false;
        }
        return true;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        setContentView(build());
        show("tour".equals(SystemInfo.prop("persist.aura.bienvenida")) ? STEP_TOUR : STEP_REMOTE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The button service sees the remote first (even buttons assigned to apps): give them to this screen.
        if (step == STEP_REMOTE && !remoteOk) KeyMapService.capture = code -> onRemoteKey();
        if (step == STEP_NET) main.post(netCheck);
        // A dead button service would swallow every key and this screen would wait forever.
        KeyMap.reviveService(this);
    }

    @Override
    protected void onPause() {
        KeyMapService.capture = null;
        main.removeCallbacks(netCheck);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (step == STEP_REMOTE && !remoteOk) {
            // Any button proves the remote works (the service may be off and pass the keys here instead).
            if (e.getAction() == KeyEvent.ACTION_UP) onRemoteKey();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // A short welcome: Back goes one step back, never out of it before the end.
        if (step == STEP_TOUR) show(STEP_CLOCK);
        else if (step == STEP_CLOCK) show(STEP_NET);
    }

    // ---------------------------------------------------------------- layout

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.addView(new AuraView(this), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Ui.u(Ui.SAFE_X + 20), Ui.u(Ui.SAFE_Y + 10), Ui.u(Ui.SAFE_X + 20), Ui.u(Ui.SAFE_Y));
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView kicker = Ui.text(this, 13, Ui.medium, 0.55f);
        kicker.setText("BIENVENIDO A TU AURA TV BOX");
        kicker.setLetterSpacing(0.12f);
        top.addView(kicker, new LinearLayout.LayoutParams(0, -2, 1f));
        dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(dots);
        column.addView(top);

        stage = new FrameLayout(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        slp.topMargin = Ui.u(18);
        column.addView(stage, slp);
        return root;
    }

    private void paintDots() {
        dots.removeAllViews();
        for (int i = 0; i < STEPS; i++) {
            View d = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.uf(4));
            g.setColor(i == step ? 0xFFF5F5F7 : i < step ? 0x99F5F5F7 : 0x33F5F5F7);
            d.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.u(i == step ? 26 : 8), Ui.u(8));
            lp.leftMargin = Ui.u(8);
            dots.addView(d, lp);
        }
        TextView n = Ui.text(this, 13, Ui.medium, 0.55f);
        n.setText("Paso " + (step + 1) + " de " + STEPS);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = Ui.u(14);
        dots.addView(n, lp);
    }

    private void show(int s) {
        step = s;
        KeyMapService.capture = null;
        main.removeCallbacks(netCheck);
        paintDots();
        stage.removeAllViews();
        View v;
        switch (s) {
            case STEP_REMOTE: v = remoteStep(); break;
            case STEP_NET: v = netStep(); break;
            case STEP_CLOCK: v = clockStep(); break;
            default: v = tourStep(); break;
        }
        v.setAlpha(0f);
        stage.addView(v, new FrameLayout.LayoutParams(-1, -1));
        v.animate().alpha(1f).setDuration(350).start();
    }

    /** Picture on the left, title, text and status on the right. */
    private LinearLayout twoColumns(View picture, String title, String text, LinearLayout right) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout pic = new FrameLayout(this);
        pic.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        row.addView(pic, new LinearLayout.LayoutParams(Ui.u(300), -1));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 1f);
        rlp.leftMargin = Ui.u(40);
        row.addView(right, rlp);
        TextView t = Ui.text(this, 34, Ui.medium, 1f);
        t.setSingleLine(false);
        t.setText(title);
        right.addView(t);
        TextView b = body(text);
        right.addView(b, margins(0, 14, 0, 0));
        status = Ui.text(this, 17, Ui.medium, 1f);
        status.setSingleLine(false);
        status.setEllipsize(null);
        right.addView(status, margins(0, 22, 0, 0));
        return row;
    }

    // ---------------------------------------------------------------- 1. remote

    private View remoteStep() {
        LinearLayout right = vertical();
        View row = twoColumns(new RemoteView(this, RemoteModel.isVoice() ? RemoteModel.VOICE_OK : RemoteView.CLEAR_BUTTON), "Tu control remoto",
                null, right);
        // Numbered, so nobody presses the button before putting the batteries in.
        LinearLayout list = vertical();
        stepLine(list, 1, "Ponle las pilas a tu control.");
        if (RemoteModel.isVoice()) {
            // Infrared: it works as soon as it has batteries, with nothing to pair.
            stepLine(list, 2, "Apunta el control hacia la TV Box y presiona el botón OK (el que brilla en la foto).");
        } else {
            stepLine(list, 2, "Presiona el botón NF, arriba a la derecha (el que brilla en la foto). Así tu control queda enlazado y empieza a funcionar.");
            stepLine(list, 3, "Apunta el control hacia la TV Box y presiona cualquier botón, por ejemplo OK.");
        }
        right.addView(list, 1);
        ((View) right.getChildAt(2)).setVisibility(View.GONE); // No separate paragraph here.
        status.setText("Esperando tu control…");
        status.setTextColor(0xB3F5F5F7);
        pulse(status);
        if (hasWindowFocus() || !isFinishing()) KeyMapService.capture = code -> onRemoteKey();
        return row;
    }

    private void onRemoteKey() {
        if (remoteOk || step != STEP_REMOTE) return;
        remoteOk = true;
        KeyMapService.capture = null;
        status.animate().cancel();
        status.setAlpha(1f);
        status.setText("✓  ¡Listo! Tu control ya funciona.");
        status.setTextColor(GREEN);
        main.postDelayed(() -> show(STEP_NET), 2500);
    }

    // ---------------------------------------------------------------- 2. internet

    private TextView netButton;

    private View netStep() {
        LinearLayout right = vertical();
        View row = twoColumns(new GlyphView(this, GlyphView.NET), "Conéctala a internet",
                "Lo mejor es el cable de internet (Ethernet) directo a tu módem. Si usas Wi-Fi, elige tu red y escribe la contraseña.",
                right);
        LinearLayout buttons = new LinearLayout(this);
        netButton = button("Elegir mi Wi-Fi", () -> {
            try {
                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            } catch (RuntimeException e) {
                startActivity(new Intent(this, SettingsPanel.class));
            }
        });
        buttons.addView(netButton);
        TextView skip = button("Continuar sin internet", () -> show(STEP_CLOCK));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = Ui.u(14);
        buttons.addView(skip, lp);
        right.addView(buttons, margins(0, 24, 0, 0));
        status.setText("Buscando conexión…");
        status.setTextColor(0xB3F5F5F7);
        netSince = SystemClock.elapsedRealtime();
        netButton.post(netButton::requestFocus);
        main.post(netCheck);
        return row;
    }

    private final Runnable netCheck = new Runnable() {
        @Override
        public void run() {
            if (step != STEP_NET || isFinishing()) return;
            final NetworkInfo ni = network();
            if (ni == null || !ni.isConnected()) {
                status.setText("Todavía no está conectada. Conecta el cable a tu módem o selecciona «Elegir mi Wi-Fi».");
                status.setTextColor(AMBER);
                netSince = SystemClock.elapsedRealtime();
                main.postDelayed(this, 2000);
                return;
            }
            final boolean wifi = ni.getType() == ConnectivityManager.TYPE_WIFI;
            new Thread(() -> {
                // Plain HTTP: works even while the clock is still in 1969 (HTTPS would not).
                boolean internet = ClockFix.httpDate(4000) != Long.MIN_VALUE || validated();
                runOnUiThread(() -> {
                    if (step != STEP_NET || isFinishing()) return;
                    if (internet) {
                        status.setText(wifi ? "✓  Conectada por Wi-Fi" + wifiName() : "✓  Conectada por cable");
                        status.setTextColor(GREEN);
                        main.postDelayed(() -> {
                            if (step == STEP_NET) show(STEP_CLOCK);
                        }, 2500);
                    } else {
                        boolean long_ = SystemClock.elapsedRealtime() - netSince > 20_000;
                        status.setText(long_ ? "Está conectada a tu módem, pero no hay internet. Revisa que tu módem tenga servicio (o reinícialo)."
                                : "Conectada a tu módem; revisando el internet…");
                        status.setTextColor(long_ ? RED : 0xB3F5F5F7);
                        main.postDelayed(netCheck, 3000);
                    }
                });
            }, "aura-bienvenida-red").start();
        }
    };

    /** Android's own check already reached the internet on this network (Android 6+). */
    private boolean validated() {
        if (Build.VERSION.SDK_INT < 23) return false;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private NetworkInfo network() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        return cm == null ? null : cm.getActiveNetworkInfo();
    }

    @SuppressWarnings("deprecation")
    private String wifiName() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            String ssid = wm == null ? null : wm.getConnectionInfo().getSSID();
            if (ssid == null || ssid.contains("unknown")) return "";
            return " (" + ssid.replace("\"", "") + ")";
        } catch (RuntimeException e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- 3. clock

    private View clockStep() {
        LinearLayout right = vertical();
        View row = twoColumns(new GlyphView(this, GlyphView.CLOCK), "Fecha y hora",
                "Tu TV Box toma la fecha y la hora de internet. Sin ellas, muchas apps no cargan.", right);
        status.setText("Poniendo la fecha y hora…");
        status.setTextColor(0xB3F5F5F7);
        pulse(status);
        if (!clockStarted || ClockFix.state() != ClockFix.OK) {
            clockStarted = true;
            final Context app = getApplicationContext();
            new Thread(() -> {
                if (ClockFix.state() != ClockFix.OK) ClockFix.run(app);
                runOnUiThread(this::clockDone);
            }, "aura-bienvenida-hora").start();
        } else {
            main.postDelayed(this::clockDone, 600);
        }
        return row;
    }

    private void clockDone() {
        if (step != STEP_CLOCK || isFinishing()) return;
        status.animate().cancel();
        status.setAlpha(1f);
        if (ClockFix.ready()) {
            Locale loc = Locale.getDefault();
            String d = new SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, "EEEEdMMMM"), loc).format(new Date());
            String h = android.text.format.DateFormat.getTimeFormat(this).format(new Date());
            status.setText("✓  " + d.substring(0, 1).toUpperCase(loc) + d.substring(1) + "  ·  " + h);
            status.setTextColor(GREEN);
            main.postDelayed(() -> {
                if (step == STEP_CLOCK) show(STEP_TOUR);
            }, 2800);
        } else {
            status.setText("No se pudo poner todavía. Se pondrá sola en cuanto haya internet.");
            status.setTextColor(AMBER);
            TextView next = button("Continuar", () -> show(STEP_TOUR));
            ((LinearLayout) status.getParent()).addView(next, wrap(0, 20));
            next.post(next::requestFocus);
        }
    }

    // ---------------------------------------------------------------- 4. tour

    private View tourStep() {
        LinearLayout col = vertical();
        TextView t = Ui.text(this, 34, Ui.medium, 1f);
        t.setText("¡Tu TV Box está lista!");
        col.addView(t);
        TextView sub = body("Arriba, en la pantalla principal, siempre tienes estos botones:");
        col.addView(sub, margins(0, 10, 0, 0));

        LinearLayout cols = new LinearLayout(this);
        LinearLayout left = vertical(), right = vertical();
        cols.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -2, 1f);
        rp.leftMargin = Ui.u(28);
        cols.addView(right, rp);
        col.addView(cols, margins(0, 18, 0, 0));
        tourItem(left, getString(R.string.recs_button), "Cómo usar cada app paso a paso. Se abre ahora al terminar.");
        tourItem(left, getString(R.string.tut_button), "Videos cortos: el control, las apps y qué hacer si algo falla.");
        tourItem(left, getString(R.string.sched_button), "Si una app no carga: el horario de cada una y qué usar mientras.");
        tourItem(left, getString(R.string.care_button), "Cuidados para que tu TV Box dure más (calor, corriente, internet).");

        // Support: the QR with the box's code, so the owner knows which box writes.
        LinearLayout sup = vertical();
        sup.setPadding(Ui.u(18), Ui.u(16), Ui.u(18), Ui.u(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x14FFFFFF);
        bg.setStroke(Math.max(1, Ui.u(1)), 0x1FFFFFFF);
        bg.setCornerRadius(Ui.uf(16));
        sup.setBackground(bg);
        TextView st = Ui.text(this, 19, Ui.medium, 1f);
        st.setText("¿Dudas? Escríbeme");
        sup.addView(st);
        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setGravity(Gravity.CENTER_VERTICAL);
        QrCode qr = QrCode.encode(BoxCare.telegramLink(BoxCare.supportMessage(this)));
        if (qr != null) {
            android.widget.ImageView img = new android.widget.ImageView(this);
            android.graphics.drawable.BitmapDrawable bd =
                    new android.graphics.drawable.BitmapDrawable(getResources(), qr.toBitmap(4, 3));
            bd.setFilterBitmap(false);
            img.setImageDrawable(bd);
            qrRow.addView(img, new LinearLayout.LayoutParams(Ui.u(120), Ui.u(120)));
        }
        String code = BoxCare.boxCode(this);
        TextView qt = body("Escanéalo con tu celular: se abre Telegram con un mensaje listo para mí (@jorge_jbz)."
                + (code == null ? "" : "\n\nCódigo de tu caja: " + code));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(0, -2, 1f);
        qlp.leftMargin = Ui.u(14);
        qrRow.addView(qt, qlp);
        sup.addView(qrRow, margins(0, 12, 0, 0));
        right.addView(sup);

        // Under the support card, so it never falls below a 720p screen.
        // The focused button grows 6%: no parent may clip it, and it keeps a little room from the edge.
        TextView go = button("Empezar", this::finishWelcome);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.END);
        bar.setPadding(0, Ui.u(4), Ui.u(6), Ui.u(4));
        bar.addView(go);
        right.addView(bar, margins(0, 18, 0, 0));
        for (android.view.ViewGroup g : new android.view.ViewGroup[] {bar, right, cols, col, stage,
                (android.view.ViewGroup) stage.getParent()}) {
            g.setClipChildren(false);
            g.setClipToPadding(false);
        }
        go.post(go::requestFocus);
        return col;
    }

    private void tourItem(LinearLayout list, String pill, String text) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView p = Ui.text(this, 13, Ui.medium, 1f);
        p.setText(pill);
        p.setGravity(Gravity.CENTER);
        p.setPadding(Ui.u(12), Ui.u(5), Ui.u(12), Ui.u(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.uf(14));
        bg.setColor(0x14FFFFFF);
        bg.setStroke(Math.max(1, Ui.u(1)), 0x66FFFFFF);
        p.setBackground(bg);
        row.addView(p, new LinearLayout.LayoutParams(Ui.u(150), -2));
        TextView t = body(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = Ui.u(14);
        row.addView(t, lp);
        list.addView(row, margins(0, list.getChildCount() == 0 ? 0 : 14, 0, 0));
    }

    private void finishWelcome() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(DONE, true).remove(FOR_CLIENT).apply();
        // The owner's first use is done: network ADB closes, as Aura > Sistema > Cerrar ADB (after a format these
        // firmwares open it again, and "ADB abierto" would show on the home screen). Before this, the box can still
        // be prepared over ADB. Not with the test welcome (persist.aura.bienvenida): it would cut the PC off.
        if (SystemInfo.prop("persist.aura.bienvenida").trim().isEmpty() && SystemInfo.adbNetworkPort() > 0) {
            final android.content.Context app = getApplicationContext();
            new Thread(() -> SystemInfo.setAdbNetwork(app, false), "aura-cerrar-adb").start();
        }
        startActivity(new Intent(this, RecommendationsActivity.class));
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    // ---------------------------------------------------------------- pieces

    private void stepLine(LinearLayout list, int n, String text) {
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        TextView num = Ui.text(this, 14, Ui.medium, 1f);
        num.setText(String.valueOf(n));
        num.setGravity(Gravity.CENTER);
        num.setTextColor(0xFF07080B);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(Ui.ACCENT);
        num.setBackground(d);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(Ui.u(26), Ui.u(26));
        row.addView(num, nlp);
        TextView t = body(text);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = Ui.u(12);
        row.addView(t, tlp);
        list.addView(row, margins(0, 14, 0, 0));
    }

    private TextView body(String text) {
        TextView p = Ui.text(this, 17, Ui.regular, 0.88f);
        p.setSingleLine(false);
        p.setEllipsize(null);
        p.setIncludeFontPadding(true);
        p.setLineSpacing(Ui.uf(4), 1f);
        if (text != null) p.setText(text);
        return p;
    }

    private TextView button(String label, Runnable action) {
        final TextView b = Ui.text(this, 16, Ui.medium, 1f);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.u(26), Ui.u(11), Ui.u(26), Ui.u(11));
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.uf(22));
        bg.setColor(0x26FFFFFF);
        b.setBackground(bg);
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setClickable(true);
        if (Build.VERSION.SDK_INT >= 26) b.setDefaultFocusHighlightEnabled(false);
        b.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xFFF5F5F7 : 0x26FFFFFF);
            b.setTextColor(has ? 0xFF07080B : Ui.TEXT);
            v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(150).start();
        });
        b.setOnClickListener(v -> action.run());
        // The focused button grows 6 %: its containers must not clip it (the left edge of "Elegir mi Wi-Fi" was
        // cut off, a test box, 2026-12-04).
        b.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                for (android.view.ViewParent p = v.getParent(); p instanceof android.view.ViewGroup; p = p.getParent()) {
                    ((android.view.ViewGroup) p).setClipChildren(false);
                    ((android.view.ViewGroup) p).setClipToPadding(false);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {}
        });
        return b;
    }

    private static void pulse(View v) {
        v.animate().cancel();
        v.setAlpha(1f);
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(v, View.ALPHA, 1f, 0.45f);
        a.setDuration(900);
        a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        // A few blinks, then steady: an endless animation redraws the whole 1080p screen 60 times a second for as
        // long as the box waits here (hours, for a box waiting for its owner), and that alone took an RK3228A from
        // 100 to 114 °C in a minute and reset it (a test box, 2026-12-04).
        a.setRepeatCount(PULSES);
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator anim) {
                v.setAlpha(1f);
            }
        });
        a.start();
        v.setTag(a);
    }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams margins(float l, float t, float r, float b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(Ui.u(l), Ui.u(t), Ui.u(r), Ui.u(b));
        return lp;
    }

    private static LinearLayout.LayoutParams wrap(float l, float t) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(Ui.u(l), Ui.u(t), 0, 0);
        return lp;
    }

    // ---------------------------------------------------------------- drawings

    /**
     * The box's own remote (res/drawable-nodpi/remote_clean.webp: remote_photo.jpg cut out of its table, for the dark
     * background) with the clear pairing button at the top right pulsing; or remote_voz.webp, with its OK button.
     */
    static final class RemoteView extends View {
        // The clear button on remote_clean.webp, as fractions of the picture (measured on it).
        private static final float[] CLEAR_BUTTON = {0.811f, 0.069f, 0.19f, 0.036f};
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bmp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Bitmap photo;
        private final long glowFrom = SystemClock.uptimeMillis();
        private final RectF r = new RectF();

        /** The buttons that glow. */
        private final float[][] buttons;

        RemoteView(Context c, float[]... buttons) {
            super(c);
            this.buttons = buttons;
            photo = android.graphics.BitmapFactory.decodeResource(c.getResources(), 
                    RemoteModel.isVoice() ? R.drawable.remote_voz : R.drawable.remote_clean);
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight() * 0.96f, w = h * photo.getWidth() / (float) photo.getHeight();
            float x = (getWidth() - w) / 2f, y = (getHeight() - h) / 2f;
            r.set(x, y, x + w, y + h);
            c.drawBitmap(photo, null, r, bmp);
            long since = SystemClock.uptimeMillis() - glowFrom;
            for (float[] b : buttons) glow(c, x, y, w, h, b, since);
            // Moving for GLOW_MS, then still (see pulse(): endless redraws overheat the box).
            if (since < GLOW_MS) postInvalidateDelayed(66);
        }

        /** One button of the photo: a glow that grows and fades, and a steady white outline. */
        private void glow(Canvas c, float x, float y, float w, float h, float[] btn, long since) {
            float cx = x + w * btn[0], cy = y + h * btn[1], bw = w * btn[2] / 2f, bh = h * btn[3] / 2f;
            float t = since < GLOW_MS ? (since % 1600) / 1600f : 0.3f; // Still: a steady, visible glow.
            float g = 1f + 0.9f * t;
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.withAlpha(Ui.ACCENT, 0.6f * (1f - t)));
            r.set(cx - bw * g - bh * (g - 1f), cy - bh * g * 1.6f, cx + bw * g + bh * (g - 1f), cy + bh * g * 1.6f);
            c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(2, w * 0.012f));
            p.setColor(0xFFFFFFFF);
            r.set(cx - bw, cy - bh, cx + bw, cy + bh);
            c.drawRoundRect(r, bh, bh, p);
        }
    }

    /** How long the pairing button's glow moves before it stays still. */
    private static final long GLOW_MS = 30_000;
    /** Blinks of a pulsing status line before it stays steady (each 0.9 s). */
    private static final int PULSES = 11;

    /** Big simple glyphs for the internet and clock steps. */
    static final class GlyphView extends View {
        static final int NET = 0, CLOCK = 1;
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        GlyphView(Context c, int kind) {
            super(c);
            this.kind = kind;
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, s = Math.min(getWidth(), getHeight()) * 0.38f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x148E9BFF);
            c.drawCircle(cx, cy, s * 1.2f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(s * 0.09f);
            p.setColor(Ui.ACCENT);
            if (kind == NET) {
                for (int i = 1; i <= 3; i++) {
                    float rr = s * 0.32f * i;
                    c.drawArc(new RectF(cx - rr, cy + s * 0.35f - rr, cx + rr, cy + s * 0.35f + rr), 225, 90, false, p);
                }
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy + s * 0.35f, s * 0.1f, p);
            } else {
                c.drawCircle(cx, cy, s * 0.8f, p);
                java.util.Calendar cal = java.util.Calendar.getInstance();
                double mAng = Math.toRadians(cal.get(java.util.Calendar.MINUTE) * 6 - 90);
                double hAng = Math.toRadians((cal.get(java.util.Calendar.HOUR) + cal.get(java.util.Calendar.MINUTE) / 60.0) * 30 - 90);
                c.drawLine(cx, cy, cx + (float) Math.cos(hAng) * s * 0.4f, cy + (float) Math.sin(hAng) * s * 0.4f, p);
                c.drawLine(cx, cy, cx + (float) Math.cos(mAng) * s * 0.6f, cy + (float) Math.sin(mAng) * s * 0.6f, p);
                postInvalidateDelayed(30_000); // The hands move once a minute: no need to redraw more.
            }
        }
    }
}
