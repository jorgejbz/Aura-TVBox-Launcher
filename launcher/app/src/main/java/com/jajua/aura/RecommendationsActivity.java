package com.jajua.aura;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * "Recomendaciones": how to use the box's streaming apps, readable from the sofa. Shown by itself once
 * per boot until the user ticks "No volver a mostrar" and presses "Continuar"; always reachable from
 * the "Recomendaciones" button next to the network status on the home screen.
 *
 * Up and Down scroll the text; Left and Right move between the tick box and "Continuar".
 */
public final class RecommendationsActivity extends Activity {
    /** Shown when the user presses "Continuar" with the box ticked; survives reboots (app data). */
    private static final String PREFS = "recommendations";
    private static final String HIDE = "hide_on_start";
    private static final String SHOWN_BOOT = "shown_boot";
    /** The guide was opened for the latest swap, Telelatino GM's (once). */
    private static final String SWAP_GUIDE = "swap_guide_164";
    /** Android before 7.0 has no boot counter: once per Aura process there. */
    private static boolean shownThisProcess;

    static final String XUPER_VERSION = XuperApps.XUPER_VERSION;
    /** The version Crystal Clear shows inside the app (Android reads 4.34.4 from its manifest). */
    static final String CRYSTAL_VERSION = XuperApps.CRYSTAL_REAL_VERSION;
    /** Opened with the home screen button: only "Continuar" (the tick box is for the start-up notice). */
    static final String EXTRA_MANUAL = "manual";
    /** The "Recomendaciones" page: how to look after the box (always opened by hand). */
    static final String EXTRA_CARE = "care";
    /** The "Horarios" page: when each app works (always opened by hand). */
    static final String EXTRA_SCHEDULE = "schedule";

    private static final int AMBER = 0xFFFFB74D;
    private static final int GREEN = 0xFF7BD88F;

    private ScrollView scroll;
    private View tick;
    private TextView tickBox;
    private boolean dontShow;
    /** The bottom bar's hint: while a Xuper swap runs, it says so. */
    private TextView hint;
    private String hintText;
    /** The "Instalada" chips, by package, repainted when a swap finishes. */
    private final java.util.Map<String, TextView> installedChips = new java.util.HashMap<>();
    private boolean swapSeen;
    /** {@link #appsNow} when the page was built. */
    private String shownApps = "";
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable swapTick = new Runnable() {
        @Override
        public void run() {
            paintSwap();
            refreshApps();
            ticker.postDelayed(this, 1500);
        }
    };
    private boolean manual;
    private boolean care;
    private boolean schedule;
    /** "¿No funciona?" texts from GitHub (NoticeBoard); empty means the built-in ones. */
    private org.json.JSONObject board = new org.json.JSONObject();
    private View speedCard;
    private TextView speedResult;
    private TextView speedButton;
    private Thread speedThread;

    // ------------------------------------------------------------ when to show

    /**
     * True once per boot (the first time Aura's home opens) unless the user turned it off. Aura's process
     * can be killed and restarted many times a day on a 1 GB box; that must not bring the screen back.
     */
    /** "Dejar lista para el cliente": shown again at the next start, even if the seller hid it. */
    static void showAgain(Context c) {
        prefs(c).edit().remove(HIDE).remove(SHOWN_BOOT).commit();
    }

    static boolean dueAtStart(Context c) {
        SharedPreferences p = prefs(c);
        // Right after an update that changes the Xupers (1.6.4: Telelatino GM for XuperAmigOnlyTV): once, even if
        // hidden, so the person reads the new guide while the swap runs behind it (see onStart).
        if (!XuperSwap.allDone(c) && !p.getBoolean(SWAP_GUIDE, false)) {
            p.edit().putBoolean(SWAP_GUIDE, true).apply();
            return true;
        }
        if (p.getBoolean(HIDE, false)) return false;
        int boot = bootCount(c);
        if (boot < 0) {
            if (shownThisProcess) return false;
            shownThisProcess = true;
            return true;
        }
        if (p.getInt(SHOWN_BOOT, -1) == boot) return false;
        p.edit().putInt(SHOWN_BOOT, boot).apply();
        return true;
    }

    private static int bootCount(Context c) {
        if (Build.VERSION.SDK_INT < 24) return -1;
        try {
            return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT);
        } catch (Settings.SettingNotFoundException e) {
            return -1;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ screen

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        care = getIntent().getBooleanExtra(EXTRA_CARE, false);
        schedule = getIntent().getBooleanExtra(EXTRA_SCHEDULE, false);
        manual = care || schedule || getIntent().getBooleanExtra(EXTRA_MANUAL, false);
        setContentView(build());
        if (schedule) {
            NoticeBoard.markSeen(this);
            // Shown at once from the kept copy; if the owner changed the texts, the page is rebuilt with them.
            final Context app = getApplicationContext();
            new Thread(() -> {
                if (NoticeBoard.refresh(app, 6000)) runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setContentView(build());
                    NoticeBoard.markSeen(this);
                });
            }, "aura-avisos").start();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            int step = Math.round(scroll.getHeight() * 0.4f), page = Math.round(scroll.getHeight() * 0.85f);
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP: scroll.smoothScrollBy(0, -step); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: scroll.smoothScrollBy(0, step); return true;
                case KeyEvent.KEYCODE_PAGE_UP:
                case KeyEvent.KEYCODE_CHANNEL_UP: scroll.smoothScrollBy(0, -page); return true;
                case KeyEvent.KEYCODE_PAGE_DOWN:
                case KeyEvent.KEYCODE_CHANNEL_DOWN: scroll.smoothScrollBy(0, page); return true;
                default: break;
            }
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_PAGE_UP:
                case KeyEvent.KEYCODE_PAGE_DOWN:
                case KeyEvent.KEYCODE_CHANNEL_UP:
                case KeyEvent.KEYCODE_CHANNEL_DOWN: return true;
                default: break;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    /**
     * Shown: a pending Xuper swap (right after the update) runs now, behind the guide. Old app out, new app in; when
     * the person presses «Continuar» it is ready, or it ends on the home screen.
     */
    @Override
    protected void onStart() {
        super.onStart();
        XuperSwap.guideShown = true;
        final Context app = getApplicationContext();
        if (XuperSwap.due(app, true)) new Thread(() -> XuperSwap.run(app), "aura-xuper-swap").start();
        ticker.postDelayed(swapTick, 500);
    }

    @Override
    protected void onStop() {
        XuperSwap.guideShown = false;
        ticker.removeCallbacks(swapTick);
        super.onStop();
    }

    /** The hint of the bottom bar follows the swap: under way, then done (and the chips show the new app). */
    private void paintSwap() {
        if (hint == null) return;
        String app = XuperSwap.working();
        if (app != null) {
            swapSeen = true;
            hint.setText("Actualizando tus apps: " + app + " se está instalando… Puedes seguir leyendo.");
            hint.setTextColor(AMBER);
        } else if (swapSeen) {
            swapSeen = false;
            boolean ok = XuperSwap.allDone(this);
            hint.setText(ok ? "Listo: tus apps están al día  ✓" : hintText);
            hint.setTextColor(ok ? GREEN : Ui.TEXT);
            for (java.util.Map.Entry<String, TextView> e : installedChips.entrySet()) refreshChip(e.getKey(), e.getValue());
        }
    }

    /** The apps of the guide that are on the box: the page is about these only (1.6.4). */
    private String appsNow() {
        return XuperApps.names(this, XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG, XuperApps.TELELATINO_PKG,
                XuperApps.STREMIO_PKG, XuperApps.CRYSTAL_PKG, XuperApps.MAGIS_PKG).toString();
    }

    /** An app came or went while the page is open (the swap after an update): its cards too, at the same height. */
    private void refreshApps() {
        if (care || appsNow().equals(shownApps)) return;
        if (speedResult != null && speedResult.getVisibility() == View.VISIBLE) return; // Keeps the internet test.
        final int y = scroll.getScrollY();
        final boolean onTick = tick != null && tick.hasFocus();
        setContentView(build());
        if (onTick) tick.post(() -> tick.requestFocus());
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    /** Back closes without saving the tick, like leaving the box unticked. */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        finish();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void onContinue() {
        if (dontShow) prefs(this).edit().putBoolean(HIDE, true).apply();
        finish();
    }

    private View build() {
        installedChips.clear();
        shownApps = appsNow();
        FrameLayout root = new FrameLayout(this);
        AuraView aura = new AuraView(this);
        root.addView(aura, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Ui.u(Ui.SAFE_X), Ui.u(Ui.SAFE_Y), Ui.u(Ui.SAFE_X), Ui.u(Ui.SAFE_Y));
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));

        TextView kicker = Ui.text(this, 12, Ui.medium, 0.5f);
        kicker.setText(R.string.recs_kicker);
        kicker.setLetterSpacing(0.12f);
        column.addView(kicker);
        TextView title = Ui.text(this, 32, Ui.medium, 1f);
        title.setText(schedule ? R.string.sched_title : care ? R.string.care_title : R.string.recs_title);
        column.addView(title, margins(0, 6, 0, 0));
        TextView sub = Ui.text(this, 14, Ui.regular, 0.6f);
        sub.setText(schedule ? R.string.sched_subtitle : care ? R.string.care_subtitle : R.string.recs_subtitle);
        column.addView(sub, margins(0, 6, 0, 0));

        scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(Ui.u(36));
        scroll.setClipToPadding(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        slp.topMargin = Ui.u(16);
        column.addView(scroll, slp);

        LinearLayout content = vertical();
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
        if (schedule) {
            // The owner's latest news (avisos/no-funciona.json on GitHub), across the whole page.
            board = NoticeBoard.get(this);
            org.json.JSONObject news = NoticeBoard.news(this);
            if (news != null) {
                LinearLayout n = section("!", 0xFFFFB74D, NoticeBoard.text(news, "titulo", getString(R.string.sched_news)),
                        null, null, null);
                paragraph(n, news.optString("texto").trim());
                content.addView(n, margins(0, 4, 0, 12));
            }
        }
        LinearLayout cols = new LinearLayout(this);
        cols.setPadding(0, Ui.u(4), 0, Ui.u(12));
        content.addView(cols, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout left = vertical(), right = vertical();
        cols.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -2, 1f);
        rp.leftMargin = Ui.u(18);
        cols.addView(right, rp);

        if (schedule) {
            boolean xupers = !XuperApps.names(this, XuperApps.XUPERS).isEmpty(), old = XuperApps.oldInstalled(this);
            if (xupers) left.addView(scheduleXuper());
            if (old) left.addView(scheduleXuperOld(), margins(0, xupers ? 16 : 0, 0, 0));
            speedCard = speedCard();
            left.addView(speedCard, margins(0, xupers || old ? 16 : 0, 0, 0));
            boolean tele = has(XuperApps.TELELATINO_PKG);
            if (tele) right.addView(scheduleTelelatino(xupers ? "2" : "1"));
            right.addView(scheduleWhy(), margins(0, tele ? 16 : 0, 0, 0));
            right.addView(supportCard("✉"), margins(0, 16, 0, 0));
        } else if (care) {
            left.addView(careInternet());
            left.addView(careHeat(), margins(0, 16, 0, 0));
            left.addView(careRemote(), margins(0, 16, 0, 0));
            right.addView(carePower());
            right.addView(careCleaning(), margins(0, 16, 0, 0));
            right.addView(careApps(), margins(0, 16, 0, 0));
        } else {
            // A grid read like a page: A B, then C D, and so on. Each row starts level and its two cards are equally
            // tall, so the letters always go in order whatever the length of each card.
            cols.setVisibility(View.GONE);
            LinearLayout grid = vertical();
            grid.setPadding(0, Ui.u(4), 0, Ui.u(12));
            content.addView(grid, new LinearLayout.LayoutParams(-1, -2));
            // Only the apps on the box, lettered in order; the earlier Xupers only while one was put back.
            View choose = chooseXuper();
            if (choose != null) grid.addView(choose);
            // The remote with a microphone: what to say, above the apps.
            boolean voice = RemoteModel.isVoice();
            if (voice) {
                pair(grid, voiceOpen(), voiceSearch(), choose == null ? 0 : 16);
            }
            java.util.List<View> cards = new java.util.ArrayList<>();
            if (has(XuperApps.TV_PKG)) cards.add(xuperTv(letter(cards)));
            if (has(XuperApps.X1X_PKG)) cards.add(xuperX1x(letter(cards)));
            if (has(XuperApps.GM_PKG)) cards.add(xuperGm(letter(cards)));
            if (has(XuperApps.TELELATINO_PKG)) cards.add(telelatino(letter(cards)));
            if (has(XuperApps.STREMIO_PKG)) cards.add(stremio(letter(cards)));
            if (has(XuperApps.MAGIS_PKG)) cards.add(magisOld(letter(cards)));
            if (has(XuperApps.CRYSTAL_PKG)) cards.add(crystalOld(letter(cards)));
            cards.add(moreApps(letter(cards)));
            cards.add(supportCard(letter(cards)));
            for (int i = 0; i < cards.size(); i += 2) {
                pair(grid, cards.get(i), i + 1 < cards.size() ? cards.get(i + 1) : null, i == 0 && choose == null && !voice ? 0 : 16);
            }
            grid.addView(moreHelp(), margins(0, 16, 0, 0));
        }

        column.addView(bottomBar(), margins(0, 14, 0, 0));
        return root;
    }

    // ------------------------------------------------------------ content

    private boolean has(String pkg) {
        return XuperApps.isInstalled(this, pkg);
    }

    /** The letter of the next card: A, B, C… */
    private static String letter(java.util.List<View> cards) {
        return String.valueOf((char) ('A' + cards.size()));
    }

    /** XuperFCZ ("XUPER TV" logo): opens on live TV, with the focuzapps Telegram notice on top. */
    private View xuperTv(String letter) {
        LinearLayout s = section(letter, 0xFFFF7A45, "Xuper TV", XuperApps.TV_PKG, XuperApps.TV_VERSION,
                "Sin cuenta ni contraseña  ·  En Favoritas");
        paragraph(s, "No necesitas registrarte ni iniciar sesión: ábrela y empieza a ver. Abre directo en TV en vivo.");
        subheading(s, "El aviso al abrirla");
        steps(s,
                "Al abrirla aparece un aviso «XuperTV · @focuzapps» con un código QR para unirte a su canal de Telegram. No necesitas unirte.",
                "Para cerrarlo, baja con ▼ hasta «Continuar» y presiona OK (o selecciona la ✕, arriba a la derecha del aviso).",
                "Si vuelve a aparecer otro día, ciérralo igual.",
                "Listo: elige un canal de la lista de la derecha, o una sección del menú de la izquierda (Películas, Series, Kids…).");
        note(s, "¿Prefieres verlo? En «Tutoriales» (arriba en la pantalla principal) está el video «Cómo usar Xuper TV».");
        xuperWarning(s, "Xuper TV");
        return s;
    }

    /**
     * Xuper X1X (com.xutv.x1x, also "Xuper" to Android): since 1.5.8 (in Magis TV's place). Opens on live TV, with no
     * Telegram notice; only its first start shows a message and a few tips, each closed with OK.
     */
    private View xuperX1x(String letter) {
        LinearLayout s = section(letter, 0xFF4FD1C5, "Xuper X1X", XuperApps.X1X_PKG, XuperApps.X1X_VERSION,
                "Sin cuenta ni contraseña  ·  En Favoritas");
        paragraph(s, "No necesitas registrarte ni iniciar sesión: ábrela y empieza a ver. Abre directo en TV en vivo, con el menú a la izquierda (TV, Destacados, Películas, Series, Kids…).");
        subheading(s, "La primera vez que la abres");
        steps(s,
                "Puede aparecer el mensaje «Hemos optimizado la función de búsqueda y filtro para contenido VOD»: presiona OK.",
                "La primera vez que entras a la lista de canales salen unos consejos con el botón «Siguiente»: presiona OK hasta que se cierren. Ya no vuelven a salir.",
                "Listo: elige un canal de la lista de la derecha, o una sección del menú de la izquierda.");
        note(s, "¿Prefieres verlo? En «Tutoriales» (arriba en la pantalla principal) está el video «Cómo usar Xuper X1X».");
        xuperWarning(s, "Xuper X1X");
        return s;
    }

    /**
     * 1.6, first of the guide and big: the three Xupers and Telelatino GM do the same thing, so the person uses the
     * one they like. Names the ones on the box; null with fewer than two (nothing to choose).
     */
    private View chooseXuper() {
        java.util.List<String> names = XuperApps.names(this, XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG,
                XuperApps.TELELATINO_PKG);
        if (names.size() < 2) return null;
        LinearLayout s = vertical();
        int pad = Ui.u(22);
        s.setPadding(pad, Ui.u(20), pad, Ui.u(22));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x26FFD54F);
        bg.setStroke(Math.max(1, Ui.u(2)), 0xB3FFD54F);
        bg.setCornerRadius(Ui.uf(16));
        s.setBackground(bg);
        TextView t = Ui.text(this, 30, Ui.medium, 1f);
        t.setText("Elige la app que más te guste");
        t.setSingleLine(false);
        t.setEllipsize(null);
        s.addView(t);
        TextView p = Ui.text(this, 19, Ui.regular, 0.9f);
        p.setText(XuperApps.join(names, "y") + " sirven para lo mismo: canales en vivo, películas y series. Solo cambia cómo se ven. Usa la que te sea más cómoda; si una no carga, prueba con otra.");
        p.setSingleLine(false);
        p.setEllipsize(null);
        p.setLineSpacing(0, 1.15f);
        s.addView(p, margins(0, 10, 0, 0));
        return s;
    }

    /**
     * Xuper GM (com.gm.xuper since 1.6.3, also "Xuper" to Android): back in 1.6 in its developer's new build. Opens on
     * «Destacados», with a Telegram notice that «No mostrar más» closes for good; live TV is «TV», last in the menu.
     */
    private View xuperGm(String letter) {
        LinearLayout s = section(letter, 0xFFFF5C8A, "Xuper GM", XuperApps.GM_PKG, XuperApps.GM_VERSION,
                "Sin cuenta ni contraseña  ·  En Favoritas");
        paragraph(s, "No necesitas registrarte ni iniciar sesión: ábrela y empieza a ver. Abre en «Destacados», con películas y series; la TV en vivo está en «TV», al final del menú de la izquierda.");
        subheading(s, "El aviso al abrirla");
        steps(s,
                "Al abrirla aparece el aviso «Únete al canal de Telegram» con un código QR. No necesitas unirte.",
                "Para que no vuelva a salir, presiona ▶ para ir a «No mostrar más» y presiona OK.",
                "Si solo quieres cerrarlo esta vez, presiona OK en «Cerrar».",
                "Listo: elige una película o serie, o una sección del menú de la izquierda.");
        note(s, "¿Prefieres verlo? En «Tutoriales» (arriba en la pantalla principal) está el video «Cómo usar Xuper GM».");
        xuperWarning(s, "Xuper GM");
        return s;
    }

    /** 1.6.6, only with the voice remote: the sentences {@link VoiceCommands} understands. */
    private View voiceOpen() {
        java.util.List<String> apps = XuperApps.names(this, XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG,
                XuperApps.TELELATINO_PKG);
        String first = apps.isEmpty() ? "YouTube" : apps.get(0);
        LinearLayout s = section("🎤", 0xFF8A96FF, "Abre tus apps con la voz", null, null, "Con el micrófono de tu control");
        steps(s,
                "Presiona una vez el botón del micrófono. Si es la primera vez, sigue los pasos que salen en la pantalla para activarlo.",
                "Cuando diga «Te escucho…», di lo que quieres: por ejemplo, «abre " + first + "».",
                "Aura lo abre por ti. Si no te entendió, presiona el micrófono y repítelo.");
        subheading(s, "Lo que puedes decir");
        java.util.List<String> say = new java.util.ArrayList<>();
        say.add("«Abre» y el nombre de cualquier app: «abre " + (apps.size() > 1 ? apps.get(apps.size() - 1) : "Play Store") + "».");
        if (!apps.isEmpty()) say.add("«Pon televisión»: la TV en vivo.");
        say.add("«Abre la primera favorita» (o la segunda, la tercera…): la app que está en ese lugar de Favoritas.");
        say.add("«Abre ajustes», «abre internet», «abre archivos», «abre botones» o «abre tutoriales».");
        say.add("«No funciona»: qué hacer si una app no carga.");
        say.add("«Inicio»: volver a la pantalla principal.");
        bullets(s, say.toArray(new String[0]));
        note(s, "¿Prefieres verlo? En «Tutoriales» (arriba en la pantalla principal) está el video «Abre tus apps con la voz».");
        return s;
    }

    /** 1.6.6, only with the voice remote: {@link AppSearch}, naming the apps on the box; null without any. */
    private View voiceSearch() {
        java.util.List<String> apps = XuperApps.names(this, XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG,
                XuperApps.TELELATINO_PKG);
        if (apps.isEmpty()) return null;
        LinearLayout s = section("🔍", 0xFF8A96FF, "Busca películas con tu voz", null, null,
                "En " + XuperApps.join(apps, "y"));
        paragraph(s, "Ya no tienes que escribir letra por letra: di el nombre y la app lo busca.");
        steps(s,
                "Abre la app y entra a su buscador: el ícono de la lupa.",
                "Con el buscador abierto, presiona el botón del micrófono de tu control.",
                "Cuando diga «Te escucho…», di solo el nombre de la película o serie: por ejemplo, «El señor de los anillos».",
                "Se escribe y se busca solo. Muévete con las flechas y presiona OK en la que quieras ver.");
        warning(s, "Primero entra al buscador",
                "En cualquier otra pantalla de la app, el micrófono te lleva al inicio de Aura, para que digas qué app abrir.");
        note(s, "¿Prefieres verlo? En «Tutoriales» (arriba en la pantalla principal) está el video «Busca películas con tu voz».");
        return s;
    }

    /** One row of the apps grid: two cards side by side, equally tall (a null one leaves its half empty). */
    private void pair(LinearLayout grid, View a, View b, int top) {
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        row.addView(a != null ? a : new View(this), new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -1, 1f);
        rp.leftMargin = Ui.u(18);
        row.addView(b != null ? b : new View(this), rp);
        grid.addView(row, margins(0, top, 0, 0));
    }

    /** Last of the usage guide, across the page: the tutorials, for whoever still has questions. */
    private View moreHelp() {
        LinearLayout s = section("?", 0xFFFFB74D, "¿Aún tienes dudas?", null, null, null);
        paragraph(s, "Consulta la sección «Tutoriales», arriba en la pantalla principal: ahí hay videos cortos que te muestran paso a paso cómo usar cada app, el control y qué hacer si algo no carga.");
        return s;
    }

    /** Only while Magis TV / Xuper is installed (put back with «Reinstalar Xuper’s»): its card from before 1.5.7. */
    private View magisOld(String letter) {
        LinearLayout s = section(letter, 0xFF5B8CFF, "Magis TV / Xuper", "com.android.mgstv", XUPER_VERSION,
                "Xuper anterior");
        steps(s,
                "Al usarla por primera vez tienes 7 días gratis.",
                "Al terminar ese periodo puedes:\n•  Borrar los datos de la app para volver a tener el periodo gratis (si el servicio lo permite).\n•  Iniciar sesión con tu cuenta de Xuper.",
                "¿Aún no tienes cuenta? Regístrate desde la misma opción de vinculación: escribe tu correo, espera el código de verificación que te llegará, escríbelo y listo.");
        xuperWarning(s, "Xuper (Magis TV)");
        return s;
    }

    /** Only while Xuper Crystal Clear is installed: its card from before 1.5.7. */
    private View crystalOld(String letter) {
        LinearLayout s = section(letter, 0xFF9F7AEA, "Xuper Crystal Clear", "com.xuper.crystalclear",
                CRYSTAL_VERSION, null);
        paragraph(s, "No necesita iniciar sesión. Comprueba que tengas la versión " + CRYSTAL_VERSION
                + " (es la que muestra la app al abrirla; en los Ajustes de Android aparece como 4.34.4) y disfrútala.");
        warning(s, "¿Te pide iniciar sesión?",
                "Entonces no tienes la versión " + CRYSTAL_VERSION + " que necesitas. Reinstala Xuper Crystal Clear desde su opción en Aura:");
        steps(s,
                "Regresa a la pantalla principal de Aura.",
                "Entra en «Revisión de apps».",
                "En «Más versiones de Xuper», elige «Xuper Crystal Clear».");
        paragraph(s, "Aura descarga e instala la versión oficial por ti.");
        return s;
    }

    /** The rule for updates, the same everywhere: only Aura's; the app's own request is a fault of the app. */
    private static final String ONLY_AURA_TITLE = "Actualiza solo si Aura te lo pide";
    private static final String APP_ASKS = "Si la propia app te pide actualizarse, haz caso omiso y elige «Cancelar»: es un error de la app y significa que en ese momento no está funcionando. No la desinstales.";

    private void xuperWarning(LinearLayout s, String name) {
        warning(s, ONLY_AURA_TITLE, "Si Aura te pide actualizarla, acepta: es la versión correcta.\n\n" + APP_ASKS
                + "\n\nSi ya la actualizaste desde la app y dejó de funcionar, entra en «Revisión de apps» (pantalla principal) y elige «"
                        + name + "»: Aura instala por ti la versión recomendada.");
    }

    /**
     * Telelatino GM (com.gm.telelatino, "Tele Latino" to Android): since 1.6.4, in XuperAmigOnlyTV's place. Its menu is
     * across the top; the Telegram notice comes up with «No mostrar más» already selected.
     */
    private View telelatino(String letter) {
        LinearLayout s = section(letter, 0xFF2AABEE, "Telelatino GM", XuperApps.TELELATINO_PKG,
                XuperApps.TELELATINO_VERSION, "Sin cuenta ni contraseña  ·  En Favoritas");
        paragraph(s, (XuperSwap.hadAmigOnly(this) ? "Es nueva y ocupa el lugar de XuperAmigOnlyTV, que dejó de funcionar. " : "")
                + "No necesitas registrarte, ni celular, ni Telegram: ábrela y empieza a ver.");
        subheading(s, "La primera vez que la abres");
        steps(s,
                "Aparece un aviso para unirte a un canal de Telegram, con un código QR. No necesitas unirte.",
                "Presiona OK en «No mostrar más» (ya está seleccionado) y no vuelve a salir.",
                "Listo: el menú está arriba. Muévete con ◀ ▶ entre Destacados, Película, Series, Kids, Anime, Explorar, TV y Partidos, y baja con ▼ para elegir.",
                "La TV en vivo está en «TV»: elige un canal de la lista de la izquierda y presiona OK.");
        note(s, "¿Prefieres verlo? En «Tutoriales» (arriba en la pantalla principal) está el video «Cómo usar Telelatino GM».");
        xuperWarning(s, "Telelatino GM");
        return s;
    }

    private View stremio(String letter) {
        LinearLayout s = section(letter, 0xFF7B5BF5, "Stremio", "com.stremio.one", null,
                "Inicia sesión con un código QR");
        steps(s,
                "Abre Stremio: aparecerá la pantalla «Login» con un código QR.",
                "Escanéalo con la cámara de tu celular (o entra desde el celular al enlace link.stremio.com que aparece junto al código).",
                "En el celular, si ya tienes cuenta, inicia sesión con tu correo y contraseña.",
                "Si no tienes cuenta, elige registrarte: escribe tu correo, crea una contraseña y acepta.",
                "Listo: la TV Box entra sola a tu cuenta en unos segundos.");
        paragraph(s, "El código dura 5 minutos. Si se vence, selecciona «Request a new link» en la TV para obtener uno nuevo.");
        note(s, "¿Prefieres verlo? En «Tutoriales» (arriba en la pantalla principal) está el video «Cómo entrar a Stremio».");
        note(s, "¿Necesitas los addons (estos sirven para las películas y series gratuitas)? Comunícate por Telegram con @jorge_jbz.");
        qrRow(s, BoxCare.MSG_ADDONS, "Escanéalo con tu celular: se abrirá Telegram con el mensaje para pedir los addons.");
        return s;
    }

    private View moreApps(String letter) {
        LinearLayout s = section(letter, 0xFFB388FF, "Instalar otras apps", null, null, null);
        subheading(s, "Opción 1 · Google Play Store");
        paragraph(s, "Abre Play Store, inicia sesión con tu cuenta de Google y busca e instala las apps que quieras.");
        subheading(s, "Opción 2 · Memoria USB");
        steps(s,
                "Descarga los archivos APK que necesites y cópialos a una memoria USB.",
                "Conecta la memoria a la TV Box.",
                "Abre «Archivos», busca el APK y selecciónalo para instalarlo.");
        return s;
    }

    // ------------------------------------------------------------ when each app works ("Horarios")

    /** For whoever uses Xuper TV, Xuper X1X or Xuper GM: what to do on a day they do not load (no known schedule yet). */
    private View scheduleXuper() {
        java.util.List<String> names = XuperApps.names(this, XuperApps.XUPERS);
        boolean one = names.size() == 1;
        StringBuilder versions = new StringBuilder();
        for (String pkg : XuperApps.XUPERS) {
            if (!has(pkg)) continue;
            versions.append(versions.length() > 0 ? "  ·  " : "").append(XuperApps.displayName(this, pkg)).append(' ')
                    .append(XuperApps.target(pkg).recommended);
        }
        LinearLayout s = section("1", 0xFF5B8CFF, "Si usas " + XuperApps.join(names, "o"), null, null, versions.toString());
        java.util.List<String> steps = new java.util.ArrayList<>();
        if (!one) steps.add("Si una de ellas no carga, prueba con otra: son servicios distintos.");
        steps.add("Revisa tu internet con «Probar mi internet» (abajo).");
        steps.add(one ? "Si tu internet está bien, normalmente es una falla temporal de su servicio y vuelve sola más tarde."
                : "Si ninguna carga, normalmente es una falla temporal de su servicio y vuelve sola más tarde.");
        addMeanwhile(steps);
        steps(s, NoticeBoard.list(board, "xuper2_pasos", steps.toArray(new String[0])));
        warning(s, ONLY_AURA_TITLE, NoticeBoard.text(board, "xuper2_importante",
                ignoreUpdates(names) + "Si ya la actualizaste desde la app y dejó de funcionar, entra en «Revisión de apps» (pantalla principal) y elige la app para volver a la versión recomendada."));
        return s;
    }

    private void addMeanwhile(java.util.List<String> steps) {
        String alt = XuperApps.alternatives(this);
        if (!alt.isEmpty()) steps.add("Mientras tanto, usa " + alt + " para seguir disfrutando de tus programas y series favoritas.");
    }

    private static String ignoreUpdates(java.util.List<String> names) {
        boolean one = names.size() == 1;
        return "Si Aura te pide actualizar una app, acepta: es la versión correcta.\n\nSi " + XuperApps.join(names, "o")
                + (one ? " te pide" : " te piden") + " actualizarse, haz caso omiso: es un error de la app y significa que en ese momento no está funcionando. No "
                + (one ? "la" : "las") + " desinstales.\n\n";
    }

    /** Only with Crystal Clear or Magis TV installed (XuperApps.oldInstalled). For whoever chose them: when they work and what to use after 10 p.m. */
    private View scheduleXuperOld() {
        java.util.List<String> names = XuperApps.names(this, XuperApps.CRYSTAL_PKG, XuperApps.MAGIS_PKG);
        String versions = (has(XuperApps.CRYSTAL_PKG) ? "Xuper Crystal Clear " + CRYSTAL_VERSION : "")
                + (names.size() == 2 ? "  ·  " : "") + (has(XuperApps.MAGIS_PKG) ? "Magis TV / Xuper " + XUPER_VERSION : "");
        LinearLayout s = section("X", 0xFF9F7AEA, "Si decidiste usar " + XuperApps.join(names, "o"), null, null, versions);
        java.util.List<String> steps = new java.util.ArrayList<>(java.util.Arrays.asList(
                "De día funciona con normalidad, más o menos de 11:30 a.m. a 10:00 p.m.",
                "Por la noche, cerca de las 10:00 p.m., su servicio suele caerse.",
                "Vuelve a funcionar por la mañana, aproximadamente a las 11:30 a.m. Es una hora aproximada: depende de su servicio, así que algunos días puede ser un poco antes o un poco después."));
        addMeanwhile(steps);
        steps(s, NoticeBoard.list(board, "xuper_pasos", steps.toArray(new String[0])));
        String alt = XuperApps.alternatives(this);
        warning(s, ONLY_AURA_TITLE, NoticeBoard.text(board, "xuper_importante",
                ignoreUpdates(names) + "Se trata de una falla temporal del servicio, frecuente en estos días, y normalmente se resuelve sola por la mañana."
                        + (alt.isEmpty() ? "" : " Mientras tanto, puedes usar " + alt + ".")));
        return s;
    }

    /** Telelatino GM: another app to turn to when a Xuper does not load (no known schedule yet). */
    private View scheduleTelelatino(String number) {
        LinearLayout s = section(number, 0xFF2AABEE, "Si usas Telelatino GM", null, null,
                "Telelatino GM " + XuperApps.TELELATINO_VERSION);
        boolean xupers = !XuperApps.names(this, XuperApps.XUPERS).isEmpty(), stremio = has(XuperApps.STREMIO_PKG);
        String other = xupers ? stremio ? "un Xuper o con Stremio" : "un Xuper" : stremio ? "Stremio" : null;
        paragraph(s, NoticeBoard.text(board, "telelatino_texto", xupers
                ? "Es otra app, aparte de los Xuper: si uno de ellos no carga, prueba con Telelatino GM; y si la que no carga es Telelatino GM, prueba con " + other + "."
                : "Si no carga, normalmente es una falla temporal de su servicio y vuelve sola más tarde." + (other == null ? "" : " Mientras tanto, prueba con " + other + ".")));
        warning(s, ONLY_AURA_TITLE, NoticeBoard.text(board, "telelatino_importante",
                APP_ASKS + "\n\nSi ya la actualizaste desde la app y dejó de funcionar, entra en «Revisión de apps» (pantalla principal) y elige Telelatino GM para volver a la versión recomendada."));
        return s;
    }

    private View scheduleWhy() {
        LinearLayout s = section("?", 0xFF4FD1C5, "¿Por qué pasa?", null, null, null);
        for (String p : NoticeBoard.list(board, "porque",
                "Últimamente estos servicios están presentando fallas, por eso se caen en ese horario. No es una falla de tu TV Box ni de tu internet: no necesitas reiniciarla ni reinstalar las apps.",
                "Seguiremos al pendiente: si hay novedades (por ejemplo, si cambia el horario o se soluciona la falla), las verás aquí mismo, hasta arriba de esta pantalla.")) {
            paragraph(s, p);
        }
        return s;
    }

    // ------------------------------------------------------------ support and internet test

    /** "Soporte": a QR that opens Telegram with the support message already written. */
    private View supportCard(String letter) {
        LinearLayout s = section(letter, 0xFF2AABEE, "Soporte", null, null, null);
        paragraph(s, "¿Tienes dudas o algún problema con tu TV Box? Escríbeme por Telegram a @jorge_jbz.");
        String code = BoxCare.boxCode(this);
        if (code != null) codeLine(s, code);
        qrRow(s, BoxCare.supportMessage(this), "Escanéalo con la cámara de tu celular: se abrirá Telegram con un mensaje listo para enviar (ya incluye el código de tu caja).");
        return s;
    }

    /** QR (white square, readable from a phone) with a short explanation beside it. */
    private void qrRow(LinearLayout s, String message, String text) {
        QrCode qr = QrCode.encode(BoxCare.telegramLink(message));
        if (qr == null) return;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView img = new android.widget.ImageView(this);
        img.setImageBitmap(qr.toBitmap(4, 3));
        img.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        // Sharp modules when scaled up on a TV.
        img.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        if (img.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) {
            ((android.graphics.drawable.BitmapDrawable) img.getDrawable()).setFilterBitmap(false);
        }
        int side = Ui.u(130);
        row.addView(img, new LinearLayout.LayoutParams(side, side));
        TextView t = body(text, 0.86f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = Ui.u(16);
        row.addView(t, tlp);
        s.addView(row, margins(0, 14, 0, 0));
    }

    /** "¿Es tu internet?": the result of "Probar mi internet" appears here. */
    private View speedCard() {
        LinearLayout s = section("⚡", 0xFF7BD88F, "¿Es tu internet?", null, null, null);
        paragraph(s, "Selecciona «Probar mi internet» abajo para medir tu velocidad (tarda unos 10 segundos).");
        speedResult = body("", 1f);
        speedResult.setVisibility(View.GONE);
        s.addView(speedResult, margins(0, 12, 0, 0));
        return s;
    }

    private void runSpeedTest() {
        if (speedThread != null && speedThread.isAlive()) return;
        speedResult.setVisibility(View.VISIBLE);
        speedResult.setTextColor(Ui.TEXT);
        speedResult.setText("Midiendo tu internet…");
        speedButton.setEnabled(false);
        speedButton.setAlpha(0.5f);
        scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, speedCard.getTop() - Ui.u(10))));
        speedThread = new Thread(() -> {
            double mbps = BoxCare.measureSpeed(pct -> runOnUiThread(() -> {
                if (!isDestroyed()) speedResult.setText("Midiendo tu internet…  " + pct + "%");
            }));
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                speedButton.setEnabled(true);
                speedButton.setAlpha(1f);
                showSpeed(mbps);
            });
        }, "aura-velocidad");
        speedThread.start();
    }

    private void showSpeed(double mbps) {
        String text;
        int color;
        if (mbps < 0) {
            text = "No hay conexión a internet. Revisa el cable Ethernet o el Wi-Fi, y reinicia tu módem.";
            color = 0xFFFF8A65;
        } else {
            String v = String.format(Locale.getDefault(), "%.1f Mbps", mbps);
            if (mbps >= 15) {
                text = "Tu internet: " + v + ". Excelente, alcanza para Full HD. Si una app no carga, es el servicio de esa app, no tu internet.";
                color = 0xFF7BD88F;
            } else if (mbps >= 5) {
                text = "Tu internet: " + v + ". Suficiente para HD. Si una app no carga, es el servicio de esa app, no tu internet.";
                color = 0xFF7BD88F;
            } else if (mbps >= 2) {
                text = "Tu internet: " + v + ". Algo lento: los videos pueden detenerse. Usa cable Ethernet o acerca la TV Box al módem.";
                color = 0xFFFFB74D;
            } else {
                text = "Tu internet: " + v + ". Muy lento para ver videos. Reinicia tu módem, usa cable Ethernet o consulta con tu compañía de internet.";
                color = 0xFFFF8A65;
            }
        }
        speedResult.setText(text);
        speedResult.setTextColor(color);
    }

    @Override
    protected void onDestroy() {
        if (speedThread != null) speedThread.interrupt();
        super.onDestroy();
    }

    // ------------------------------------------------------------ care of the box ("Recomendaciones")

    private View careInternet() {
        LinearLayout s = section("1", 0xFF5B8CFF, "Internet", null, null, null);
        paragraph(s, "Para una mejor señal de internet te recomendamos usarla por cable Ethernet.");
        bullets(s,
                "Si usas Wi-Fi, colócala lo más cerca posible del módem, sin paredes ni muebles de por medio.",
                "Si los videos se detienen seguido, reinicia el módem y la TV Box.");
        return s;
    }

    private View careHeat() {
        LinearLayout s = section("2", 0xFFFF8A65, "Temperatura", null, null, null);
        paragraph(s, "Mantenla en un lugar que no esté cerrado para evitar el sobrecalentamiento: nada de cajones ni muebles cerrados.");
        warning(s, "Si se calienta",
                "Si se calienta demasiado, la TV Box se reinicia sola para protegerse, y si pasa seguido puede dañarse la información guardada. Aura te avisará antes con un mensaje arriba a la derecha: en cuanto lo veas, pausa lo que estés viendo unos minutos o desconéctala hasta que se enfríe.");
        bullets(s,
                "Las películas largas son lo que más la calienta: si la ves por horas, procura que esté bien ventilada.",
                "Apágala o desconéctala cuando no la uses; apagada se enfría por completo en unos 20 minutos.",
                "Ayuda mucho ponerla de lado o sobre algo que deje pasar el aire por debajo.",
                "Deja espacio libre a su alrededor y no la tapes.",
                "No la pongas encima de aparatos que calientan (módem, decodificador, consola) ni pegada a las rejillas de la TV.",
                "Evita el sol directo.");
        return s;
    }

    private View careRemote() {
        LinearLayout s = section("3", 0xFF4FD1C5, "Control remoto", null, null, null);
        bullets(s,
                "Apunta el control hacia el frente de la TV Box, sin objetos en medio.",
                "Si deja de responder o tarda, cambia las pilas.",
                "Quita las pilas si no lo usarás en mucho tiempo.");
        return s;
    }

    private View carePower() {
        LinearLayout s = section("4", 0xFFFFB74D, "Corriente eléctrica", null, null, null);
        bullets(s,
                "Usa siempre su cargador original.",
                "Conéctala a un regulador o supresor de picos: los apagones y las variaciones de voltaje pueden dañarla.",
                "Desconéctala durante tormentas eléctricas.",
                "No la desconectes mientras se instala o actualiza una app.",
                "Si se traba, desconéctala, espera 15 segundos y vuelve a conectarla.");
        return s;
    }

    private View careCleaning() {
        LinearLayout s = section("5", 0xFFB388FF, "Limpieza y cuidado", null, null, null);
        bullets(s,
                "Límpiala con un paño seco; nunca uses líquidos.",
                "Protégela del polvo y la humedad: lejos de ventanas, plantas y la cocina.",
                "No la golpees ni la dejes caer, y no jales los cables.");
        return s;
    }

    private View careApps() {
        LinearLayout s = section("6", 0xFF7BD88F, "Apps y espacio", null, null, null);
        java.util.List<String> tips = new java.util.ArrayList<>(java.util.Arrays.asList(
                "Deja al menos 1 GB libre (lo ves arriba en la pantalla principal); con poco espacio todo se vuelve lento.",
                "Desinstala las apps que no uses.",
                "Instala apps solo de Play Store o de fuentes de confianza."));
        java.util.List<String> names = XuperApps.names(this, XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG,
                XuperApps.TELELATINO_PKG);
        if (!names.isEmpty()) tips.add("Actualiza " + XuperApps.join(names, "y") + " solo si Aura te lo pide. Si te lo pide la propia app, haz caso omiso: es un error de la app y significa que no está funcionando.");
        bullets(s, tips.toArray(new String[0]));
        return s;
    }

    // ------------------------------------------------------------ building blocks

    /** Short tips, one per line, with a small dot. */
    private void bullets(LinearLayout s, String... items) {
        for (int i = 0; i < items.length; i++) {
            LinearLayout row = new LinearLayout(this);
            View dot = new View(this);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(0x99F5F5F7);
            dot.setBackground(d);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.u(6), Ui.u(6));
            dlp.topMargin = Ui.u(9);
            dlp.leftMargin = Ui.u(4);
            row.addView(dot, dlp);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1f);
            blp.leftMargin = Ui.u(12);
            row.addView(body(items[i], 0.86f), blp);
            s.addView(row, margins(0, i == 0 ? 12 : 8, 0, 0));
        }
    }

    /** A rounded panel with a letter, the app name and, for apps, the recommended and installed versions. */
    private LinearLayout section(String letter, int color, String name, String pkg, String recommended,
            String extra) {
        LinearLayout s = vertical();
        int pad = Ui.u(18);
        s.setPadding(pad, Ui.u(16), pad, Ui.u(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x14FFFFFF);
        bg.setStroke(Math.max(1, Ui.u(1)), 0x1FFFFFFF);
        bg.setCornerRadius(Ui.uf(16));
        s.setBackground(bg);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot = Ui.text(this, 14, Ui.medium, 1f);
        dot.setText(letter);
        dot.setGravity(Gravity.CENTER);
        dot.setTextColor(0xFF07080B);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(color);
        dot.setBackground(circle);
        head.addView(dot, new LinearLayout.LayoutParams(Ui.u(28), Ui.u(28)));
        TextView t = Ui.text(this, 20, Ui.medium, 1f);
        t.setText(name);
        t.setSingleLine(false); // Long titles ("Si decidiste usar …") wrap instead of being cut.
        t.setEllipsize(null);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = Ui.u(12);
        head.addView(t, tlp);
        s.addView(head);

        LinearLayout chips = new LinearLayout(this);
        boolean any = false;
        if (recommended != null) {
            chips.addView(chip(getString(R.string.recs_recommended, recommended), 0x26FFFFFF, Ui.TEXT));
            any = true;
        }
        if (pkg != null) {
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            if (any) clp.leftMargin = Ui.u(8);
            final TextView have = chip(getString(R.string.recs_installed, "…"), 0x14FFFFFF, 0xB3F5F5F7);
            have.setTag(recommended);
            chips.addView(have, clp);
            any = true;
            installedChips.put(pkg, have);
            refreshChip(pkg, have);
        }
        if (any) s.addView(chips, margins(0, 12, 0, 0));
        if (extra != null) {
            TextView x = Ui.text(this, 13, Ui.regular, 0.6f);
            x.setText(extra);
            s.addView(x, margins(0, any ? 8 : 10, 0, 0));
        }
        return s;
    }

    /** The real version may mean reading the app's APK (Crystal Clear): the chip is filled when known. */
    private void refreshChip(String pkg, TextView have) {
        final String recommended = (String) have.getTag();
        final XuperApps.Target target = XuperApps.target(pkg);
        final Context app = getApplicationContext();
        new Thread(() -> {
            String v = target != null ? XuperApps.installedVersion(app, target) : installed(pkg);
            runOnUiThread(() -> {
                if (!isDestroyed()) paintInstalled(have, v, recommended);
            });
        }, "aura-version").start();
    }

    private void paintInstalled(TextView chip, String have, String recommended) {
        String text = have == null ? getString(R.string.recs_not_installed) : getString(R.string.recs_installed, have);
        int fg = have == null ? 0xB3F5F5F7 : recommended == null || have.equals(recommended) ? GREEN : AMBER;
        if (have != null && recommended != null && have.equals(recommended)) text += "  ✓";
        chip.setText(text);
        chip.setTextColor(fg);
        ((GradientDrawable) chip.getBackground()).setColor(Ui.withAlpha(fg, 0.16f));
    }

    private TextView chip(String text, int bg, int fg) {
        TextView c = Ui.text(this, 12.5f, Ui.medium, 1f);
        c.setText(text);
        c.setTextColor(fg);
        c.setPadding(Ui.u(10), Ui.u(5), Ui.u(10), Ui.u(5));
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(Ui.uf(12));
        c.setBackground(d);
        return c;
    }

    private void paragraph(LinearLayout s, String text) {
        TextView p = body(text, 0.86f);
        s.addView(p, margins(0, 10, 0, 0));
    }

    private void subheading(LinearLayout s, String text) {
        TextView h = Ui.text(this, 12.5f, Ui.medium, 0.6f);
        h.setText(text.toUpperCase(Locale.getDefault()));
        h.setLetterSpacing(0.06f);
        s.addView(h, margins(0, 16, 0, 0));
    }

    /** Numbered steps with the number in a small circle, aligned with the first line of text. */
    private void steps(LinearLayout s, String... items) {
        for (int i = 0; i < items.length; i++) {
            LinearLayout row = new LinearLayout(this);
            // Aligned by baseline the circle drops a few pixels and a one-line step cuts off its bottom.
            row.setBaselineAligned(false);
            TextView n = Ui.text(this, 12, Ui.medium, 1f);
            n.setText(String.valueOf(i + 1));
            n.setGravity(Gravity.CENTER);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(0x2EFFFFFF);
            n.setBackground(d);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(Ui.u(22), Ui.u(22));
            nlp.topMargin = Ui.u(1);
            row.addView(n, nlp);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1f);
            blp.leftMargin = Ui.u(10);
            row.addView(body(items[i], 0.86f), blp);
            s.addView(row, margins(0, i == 0 ? 12 : 9, 0, 0));
        }
    }

    /** Amber box with a title: the one thing not to do. */
    private void warning(LinearLayout s, String title, String text) {
        LinearLayout box = vertical();
        box.setPadding(Ui.u(14), Ui.u(12), Ui.u(14), Ui.u(13));
        GradientDrawable d = new GradientDrawable();
        d.setColor(Ui.withAlpha(AMBER, 0.13f));
        d.setStroke(Math.max(1, Ui.u(1)), Ui.withAlpha(AMBER, 0.45f));
        d.setCornerRadius(Ui.uf(12));
        box.setBackground(d);
        TextView t = Ui.text(this, 13, Ui.medium, 1f);
        t.setText("⚠  " + title.toUpperCase(Locale.getDefault()));
        t.setTextColor(AMBER);
        t.setLetterSpacing(0.05f);
        box.addView(t);
        box.addView(body(text, 0.92f), margins(0, 7, 0, 0));
        s.addView(box, margins(0, 16, 0, 0));
    }

    /** "Código de tu caja: RK3228A-603d8dda", large enough to read out over the phone. */
    private void codeLine(LinearLayout s, String code) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = Ui.text(this, 14, Ui.regular, 0.7f);
        label.setText("Código de tu caja:");
        row.addView(label);
        TextView value = Ui.text(this, 17, Ui.medium, 1f);
        value.setText(code);
        value.setLetterSpacing(0.04f);
        value.setPadding(Ui.u(10), Ui.u(4), Ui.u(10), Ui.u(4));
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x262AABEE);
        d.setCornerRadius(Ui.uf(10));
        value.setBackground(d);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
        vlp.leftMargin = Ui.u(10);
        row.addView(value, vlp);
        s.addView(row, margins(0, 12, 0, 0));
    }

    /** A highlighted fact (blue), e.g. the Telegram device limit. */
    private void note(LinearLayout s, String text) {
        TextView n = body(text, 1f);
        n.setPadding(Ui.u(14), Ui.u(11), Ui.u(14), Ui.u(12));
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x262AABEE);
        d.setStroke(Math.max(1, Ui.u(1)), 0x732AABEE);
        d.setCornerRadius(Ui.uf(12));
        n.setBackground(d);
        SpannableStringBuilder b = new SpannableStringBuilder("ⓘ  " + text);
        b.setSpan(new ForegroundColorSpan(0xFF8FD3FF), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new TypefaceSpan("sans-serif-medium"), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        n.setText(b);
        s.addView(n, margins(0, 16, 0, 0));
    }

    private TextView body(String text, float alpha) {
        TextView p = Ui.text(this, 15, Ui.regular, alpha);
        p.setSingleLine(false);
        p.setEllipsize(null);
        p.setIncludeFontPadding(true);
        p.setLineSpacing(Ui.uf(3), 1f);
        p.setText(text);
        return p;
    }

    /** "No volver a mostrar" and "Continuar", with clear focus states for the remote. */
    private View bottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        // Room inside the bar for the focused button to grow without being cut (the column must keep
        // clipping, or the scrolled text would draw over this bar).
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        bar.setPadding(0, Ui.u(4), Ui.u(8), Ui.u(4));

        hint = Ui.text(this, 13, Ui.regular, 0.5f);
        hint.setSingleLine(false);
        hintText = manual ? "" : "Puedes volver a verlas con el botón «" + getString(R.string.recs_button)
                + "» de la pantalla principal.";
        hint.setText(hintText);
        bar.addView(hint, new LinearLayout.LayoutParams(0, -2, 1f));

        // The tick box: a square that fills when ticked, inside a pill that lights up with focus.
        LinearLayout t = new LinearLayout(this);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(Ui.u(12), Ui.u(9), Ui.u(16), Ui.u(9));
        tickBox = Ui.text(this, 13, Ui.medium, 1f);
        tickBox.setGravity(Gravity.CENTER);
        t.addView(tickBox, new LinearLayout.LayoutParams(Ui.u(20), Ui.u(20)));
        TextView tl = Ui.text(this, 15, Ui.medium, 1f);
        tl.setText(R.string.recs_dont_show);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.leftMargin = Ui.u(10);
        t.addView(tl, tlp);
        GradientDrawable tbg = new GradientDrawable();
        tbg.setCornerRadius(Ui.uf(22));
        t.setBackground(tbg);
        focusable(t);
        t.setOnFocusChangeListener((v, has) -> paintTick(has));
        t.setOnClickListener(v -> {
            dontShow = !dontShow;
            paintTick(v.hasFocus());
        });
        tick = t;
        paintTick(false);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = Ui.u(18);
        if (!manual) bar.addView(t, tp);

        TextView go = Ui.text(this, 16, Ui.medium, 1f);
        go.setText(R.string.recs_continue);
        go.setGravity(Gravity.CENTER);
        go.setPadding(Ui.u(28), Ui.u(11), Ui.u(28), Ui.u(11));
        GradientDrawable gbg = new GradientDrawable();
        gbg.setCornerRadius(Ui.uf(22));
        go.setBackground(gbg);
        focusable(go);
        go.setOnFocusChangeListener((v, has) -> {
            gbg.setColor(has ? 0xFFF5F5F7 : 0x26FFFFFF);
            go.setTextColor(has ? 0xFF07080B : Ui.TEXT);
            v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(150).start();
        });
        go.setOnClickListener(v -> onContinue());
        gbg.setColor(0x26FFFFFF);
        if (schedule) {
            speedButton = Ui.text(this, 16, Ui.medium, 1f);
            speedButton.setText("Probar mi internet");
            speedButton.setGravity(Gravity.CENTER);
            speedButton.setPadding(Ui.u(24), Ui.u(11), Ui.u(24), Ui.u(11));
            final GradientDrawable sbg = new GradientDrawable();
            sbg.setCornerRadius(Ui.uf(22));
            sbg.setColor(0x267BD88F);
            speedButton.setBackground(sbg);
            focusable(speedButton);
            speedButton.setOnFocusChangeListener((v, has) -> {
                sbg.setColor(has ? 0xFFF5F5F7 : 0x267BD88F);
                speedButton.setTextColor(has ? 0xFF07080B : Ui.TEXT);
                v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(150).start();
            });
            speedButton.setOnClickListener(v -> runSpeedTest());
            speedButton.setId(View.generateViewId());
            speedButton.setNextFocusLeftId(speedButton.getId());
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
            sp.leftMargin = Ui.u(14);
            bar.addView(speedButton, sp);
        }
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-2, -2);
        gp.leftMargin = Ui.u(14);
        bar.addView(go, gp);

        // Left/right stay inside the bar, and "Continuar" has the focus first.
        t.setId(View.generateViewId());
        go.setId(View.generateViewId());
        t.setNextFocusLeftId(t.getId());
        if (manual) go.setNextFocusLeftId(speedButton != null ? speedButton.getId() : go.getId());
        go.setNextFocusRightId(go.getId());
        go.post(go::requestFocus);
        return bar;
    }

    private void paintTick(boolean focused) {
        ((GradientDrawable) tick.getBackground()).setColor(focused ? 0x33FFFFFF : 0x00000000);
        tick.animate().scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f).setDuration(150).start();
        GradientDrawable box = new GradientDrawable();
        box.setCornerRadius(Ui.uf(5));
        if (dontShow) {
            box.setColor(0xFFF5F5F7);
            tickBox.setText("✓");
            tickBox.setTextColor(0xFF07080B);
        } else {
            box.setColor(0x00000000);
            box.setStroke(Math.max(2, Ui.u(1.6f)), 0xCCF5F5F7);
            tickBox.setText("");
        }
        tickBox.setBackground(box);
    }

    private static void focusable(View v) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        v.setClickable(true);
        if (Build.VERSION.SDK_INT >= 26) v.setDefaultFocusHighlightEnabled(false);
    }

    private String installed(String pkg) {
        try {
            return getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (Exception e) {
            return null;
        }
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
}
