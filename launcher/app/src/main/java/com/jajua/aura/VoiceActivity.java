package com.jajua.aura;

import android.Manifest;
import android.app.Activity;
import android.app.SearchManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The microphone button of the voice remote. Google's recogniser writes down what is said (no account needed);
 * Aura opens its apps and screens by itself ({@link VoiceCommands}), because Google only searches for their names, and
 * hands everything else (weather, videos, questions) to Google's own assistant.
 */
public class VoiceActivity extends Activity {
    private static final String TAG = "AuraVoz";
    private static final String GOOGLE = "com.google.android.katniss";
    private static final String GOOGLE_SEARCH = "com.google.android.apps.tvsearch.app.launch.trampoline.SearchActivityTrampoline";
    private static final String NOT_HEARD = "No te escuché bien. Presiona el micrófono e inténtalo otra vez.";

    private static final String HINT = "Di: «abre Xuper TV», «pon televisión» o pregunta algo";
    private static final String SEARCH_HINT = "Di el nombre de la película o serie";
    private static final int ASK_MIC = 2;
    /** Set by the button's service on each press: the app whose search is open ({@link AppSearch}), or null. */
    static volatile String searchIn;
    /** Google normally answers within a second of the last word; then what was heard so far is used. */
    private static final long ANSWER_MS = 4_000, LISTEN_MS = 20_000;

    /**
     * 1.6.6: the same, in a window of its own over the app whose search is open, so it goes back to that app when it
     * closes (the usual one belongs with Aura's home screen, and brings it to the front).
     */
    public static final class InSearch extends VoiceActivity {}

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable late = this::useWhatWasHeard;
    private SpeechRecognizer ear;
    private AudioManager audio;
    private TextView title, text;
    private View dot;
    private String partial = "";
    private boolean done;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        build();
        begin();
    }

    /** The button again: listen again from the start. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        begin();
    }

    static boolean testing() {
        return !SystemInfo.prop("persist.aura.prueba.voz").trim().isEmpty();
    }

    private static String hint() {
        return searchIn != null ? SEARCH_HINT : HINT;
    }

    private void begin() {
        // Tests only: `setprop persist.aura.prueba.voz "abre super tv"` pretends that was said (empty = the microphone).
        String fake = SystemInfo.prop("persist.aura.prueba.voz").trim();
        if (!fake.isEmpty()) {
            close();
            done = false;
            partial = fake;
            say("Te escucho…", hint(), true);
            main.postDelayed(() -> text.setText("«" + fake + "»"), 1_800);
            main.postDelayed(late, 2_600);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            return;
        }
        listen();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != ASK_MIC) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) listen();
        else end("Para usar la voz, permite que Aura use el micrófono.");
    }

    /**
     * Google's recogniser directly, not its dictation window: with the real remote that window heard the words but
     * never handed them over (2026-12-28).
     */
    private void listen() {
        close();
        ResolveInfo service = getPackageManager().resolveService(
                new Intent(RecognitionService.SERVICE_INTERFACE).setPackage(GOOGLE), 0);
        if (service == null) {
            end("El micrófono no está disponible en esta caja.");
            return;
        }
        done = false;
        partial = "";
        say("Preparando el micrófono…", "", false);
        // What is playing goes quiet, or the microphone would hear the TV.
        audio.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE);
        ear = SpeechRecognizer.createSpeechRecognizer(this,
                new ComponentName(service.serviceInfo.packageName, service.serviceInfo.name));
        ear.setRecognitionListener(new Ear(ear));
        ear.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-MX")
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5));
        main.removeCallbacks(late);
        main.postDelayed(late, LISTEN_MS);
    }

    private final class Ear implements RecognitionListener {
        private final SpeechRecognizer mine;

        Ear(SpeechRecognizer mine) {
            this.mine = mine;
        }

        private boolean stale() {
            return done || ear != mine;
        }

        @Override
        public void onReadyForSpeech(Bundle b) {
            if (!stale()) say("Te escucho…", hint(), true);
        }

        @Override
        public void onBeginningOfSpeech() {}

        @Override
        public void onRmsChanged(float db) {
            if (stale()) return;
            float s = 1f + Math.max(0f, Math.min(10f, db)) / 20f;
            dot.setScaleX(s);
            dot.setScaleY(s);
        }

        @Override
        public void onBufferReceived(byte[] b) {}

        @Override
        public void onEndOfSpeech() {
            if (stale()) return;
            say("Entendiendo…", partial, false);
            main.removeCallbacks(late);
            main.postDelayed(late, ANSWER_MS);
        }

        @Override
        public void onPartialResults(Bundle b) {
            List<String> heard = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (stale() || heard == null || heard.isEmpty() || heard.get(0).trim().isEmpty()) return;
            partial = heard.get(0).trim();
            text.setText("«" + partial + "»");
        }

        @Override
        public void onResults(Bundle b) {
            if (stale()) return;
            List<String> heard = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (heard == null || heard.isEmpty() || heard.get(0).trim().isEmpty()) useWhatWasHeard();
            else heard(heard);
        }

        @Override
        public void onError(int error) {
            if (stale()) return;
            Log.w(TAG, "recogniser error " + error);
            if (!partial.isEmpty()) useWhatWasHeard();
            else if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                end("Para usar la voz necesitas internet.");
            else end(NOT_HEARD);
        }

        @Override
        public void onEvent(int type, Bundle b) {}
    }

    private void useWhatWasHeard() {
        if (done) return;
        if (partial.isEmpty()) end(NOT_HEARD);
        else heard(Collections.singletonList(partial));
    }

    private void heard(List<String> heard) {
        done = true;
        main.removeCallbacks(late);
        say("Entendí:", "«" + heard.get(0) + "»", false);
        close();
        main.postDelayed(() -> {
            if (!isFinishing() && done) obey(heard);
        }, 500); // Long enough to read what was understood.
    }

    private void close() {
        main.removeCallbacksAndMessages(null);
        if (ear == null) return;
        SpeechRecognizer old = ear;
        ear = null;
        try {
            old.cancel();
            old.destroy();
        } catch (RuntimeException e) {
            Log.w(TAG, "recogniser not closed: " + e);
        }
        audio.abandonAudioFocus(null);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Another screen on top (HOME, an app): stop listening. The permission question only pauses this one.
        done = true;
        close();
        if (!isFinishing()) finish();
    }

    private void build() {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.u(28), Ui.u(22), Ui.u(28), Ui.u(22));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF510111A);
        bg.setCornerRadius(Ui.u(22));
        card.setBackground(bg);
        card.setClipChildren(false); // The dot grows with the voice.
        card.setClipToPadding(false);
        dot = new View(this);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(getColor(R.color.accent));
        dot.setBackground(round);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.u(34), Ui.u(34));
        dlp.rightMargin = Ui.u(26);
        card.addView(dot, dlp);
        LinearLayout lines = new LinearLayout(this);
        lines.setOrientation(LinearLayout.VERTICAL);
        title = Ui.text(this, 24, Ui.medium, 1f);
        text = Ui.text(this, 18, Ui.regular, .75f);
        text.setMaxLines(2);
        lines.addView(title);
        lines.addView(text);
        card.addView(lines, new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.u(640), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.u(48);
        root.addView(card, lp);
        setContentView(root);
    }

    private void say(String t, String sub, boolean listening) {
        title.setText(t);
        text.setText(sub);
        dot.setAlpha(listening ? 1f : .35f);
        dot.setScaleX(1f);
        dot.setScaleY(1f);
    }

    private void obey(List<String> heard) {
        PackageManager pm = getPackageManager();
        Set<String> installed = new LinkedHashSet<>();
        for (String cat : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                if (!ri.activityInfo.packageName.equals(getPackageName())
                        && !AppLoader.HIDDEN.contains(ri.activityInfo.packageName)) installed.add(ri.activityInfo.packageName);
            }
        }
        List<String> favorites = Favorites.get(this, installed);
        Set<String> order = new LinkedHashSet<>(favorites); // Favourites first: they win when two names sound alike.
        order.addAll(installed);
        List<String> packages = new ArrayList<>(order), names = new ArrayList<>();
        for (String pkg : packages) names.add(name(pkg));

        VoiceCommands c = VoiceCommands.understand(heard, names);
        String app = searchIn;
        // In a search everything said is a title, but for "abre" + an app: "Televisión" or "Inicio" may be one too.
        if (app != null
                && !(c.what == VoiceCommands.APP && VoiceCommands.plain(heard.get(0)).startsWith("abre "))) {
            finish();
            AppSearch.write(VoiceCommands.title(heard.get(0)));
            return;
        }
        Log.i(TAG, "command " + c.what + " " + c.index);
        switch (c.what) {
            case VoiceCommands.APP:
                open(packages.get(c.index), names.get(c.index));
                break;
            case VoiceCommands.FAVORITE:
                if (c.index < favorites.size()) open(favorites.get(c.index), name(favorites.get(c.index)));
                else end("No tienes tantas apps en Favoritas.");
                break;
            case VoiceCommands.LIVE_TV:
                // Both start on live television by themselves.
                String tv = installed.contains("com.fczx.xuper") ? "com.fczx.xuper" : "com.xutv.x1x";
                if (installed.contains(tv)) open(tv, name(tv));
                else end("No tienes instalada una app de TV en vivo.");
                break;
            case VoiceCommands.HOME:
                go(new Intent(this, HomeActivity.class));
                break;
            case VoiceCommands.SETTINGS:
                go(new Intent(this, SettingsPanel.class));
                break;
            case VoiceCommands.NETWORK:
                go(new Intent(Settings.ACTION_WIFI_SETTINGS));
                break;
            case VoiceCommands.HELP:
                go(new Intent(this, RecommendationsActivity.class).putExtra(RecommendationsActivity.EXTRA_SCHEDULE, true));
                break;
            case VoiceCommands.FILES:
                for (String fm : HomeActivity.FILE_MANAGERS) {
                    if (!installed.contains(fm)) continue;
                    open(fm, "Archivos");
                    return;
                }
                end("No tienes instalada una app de archivos.");
                break;
            case VoiceCommands.KEYS:
                go(new Intent(this, HomeActivity.class).putExtra(HomeActivity.EXTRA_TILE, "tile:keys"));
                break;
            case VoiceCommands.SYSTEM:
                go(new Intent(this, HomeActivity.class).putExtra(HomeActivity.EXTRA_TILE, "tile:info"));
                break;
            case VoiceCommands.REVIEW:
                go(new Intent(this, XupersActivity.class));
                break;
            case VoiceCommands.TUTORIALS:
                go(new Intent(this, TutorialsActivity.class));
                break;
            default:
                // By name: its filter for ACTION_SEARCH lacks the category Android asks for.
                go(new Intent(Intent.ACTION_SEARCH).setClassName(GOOGLE, GOOGLE_SEARCH)
                        .putExtra(SearchManager.QUERY, heard.get(0)));
        }
    }

    private String name(String pkg) {
        String own = XuperApps.displayName(this, pkg);
        if (own != null) return own;
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private void open(String pkg, String name) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) {
            end("No se pudo abrir " + name + ".");
            return;
        }
        Toast.makeText(this, "Abriendo " + name + "…", Toast.LENGTH_SHORT).show();
        go(i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    private void go(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "not opened: " + e);
            Toast.makeText(this, "No se pudo abrir.", Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private void end(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }
}
