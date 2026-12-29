package com.jajua.aura;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Tutoriales": short videos kept on the internet, played in a floating window over the home screen.
 *
 * The list is tutoriales/tutoriales.json on main of the GitHub repository (edit it there and every box shows the
 * change, like the notices); the videos and their pictures are files of the release "tutoriales" (any https link
 * works, e.g. another host). Nothing is downloaded to the box but the list and the small pictures; the video
 * streams while it plays.
 *
 * <pre>
 * {"tutoriales": [
 *   {"id": "control", "titulo": "Tu control remoto", "descripcion": "…", "duracion": "1:10",
 *    "video": "https://github.com/…/releases/download/tutoriales/control.mp4",
 *    "miniatura": "https://github.com/…/releases/download/tutoriales/control.jpg"},
 *   {"id": "…", …, "solo_con": ["com.xuper.crystalclear", "com.android.mgstv"]}   // only with one of these installed
 * ]}
 *
 * "voz": {"video": …} inside a tutorial (since 1.6.5): that tutorial on the boxes with the voice remote.
 *
 * Since 1.5.7 (Xuper TV and Xuper GM) the list is tutoriales-v2.json, so the Auras before it keep theirs.
 * </pre>
 */
public final class TutorialsActivity extends Activity {
    private static final String TAG = "AuraTutoriales";
    static final String URL_DEFAULT =
            "https://raw.githubusercontent.com/jorgejbz/Aura-TVBox-Launcher/main/tutoriales/tutoriales-v2.json";
    private static final String PREFS = "tutorials";
    private static final String JSON = "json";

    static final class Tutorial {
        final String id, title, text, duration, video, picture;
        /** "solo_con": shown only while one of these apps is installed (e.g. the tutorial for Crystal Clear / Magis). */
        final List<String> onlyWith = new ArrayList<>();

        Tutorial(JSONObject all) {
            // "voz": this tutorial for the boxes whose remote has a microphone (RemoteModel); what it leaves out is shared.
            JSONObject o = RemoteModel.isVoice() ? merged(all, all.optJSONObject("voz")) : all;
            JSONArray w = o.optJSONArray("solo_con");
            for (int i = 0; w != null && i < w.length(); i++) onlyWith.add(w.optString(i));
            id = o.optString("id");
            title = o.optString("titulo");
            text = o.optString("descripcion");
            duration = o.optString("duracion");
            video = o.optString("video");
            picture = o.optString("miniatura");
        }
    }

    private static JSONObject merged(JSONObject base, JSONObject over) {
        if (over == null) return base;
        try {
            JSONObject o = new JSONObject(base.toString());
            for (java.util.Iterator<String> k = over.keys(); k.hasNext(); ) {
                String key = k.next();
                o.put(key, over.get(key));
            }
            return o;
        } catch (org.json.JSONException e) {
            return base;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout panel;
    private LinearLayout listBox;
    private TextView listStatus;
    private List<Tutorial> items = new ArrayList<>();
    private String shownJson;

    // Player.
    private VideoView video;
    private LocalVideoServer videoServer;
    private ProgressBar spinner;
    private View bar;
    private TextView timeText, stateText;
    private boolean playing;
    private View lastFocused;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (video == null) return;
            paintProgress();
            main.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        setContentView(build());
        String kept = prefs(this).getString(JSON, null);
        if (kept != null) showList(kept);
        else listStatus.setText("Cargando tutoriales…");
        final Context app = getApplicationContext();
        new Thread(() -> {
            String fresh = download(app);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (fresh != null && !fresh.equals(shownJson) && video == null) showList(fresh);
                else if (fresh == null && shownJson == null) {
                    listStatus.setText(serverAnswered
                            ? "Todavía no hay tutoriales disponibles. Pronto aparecerán aquí."
                            : "No se pudieron cargar los tutoriales. Revisa tu internet e inténtalo de nuevo.");
                }
            });
        }, "aura-tutoriales").start();
    }

    @Override
    protected void onPause() {
        if (video != null && video.isPlaying()) {
            video.pause();
            playing = false;
            paintState();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (video != null) video.stopPlayback();
        if (videoServer != null) videoServer.close();
        super.onDestroy();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (video != null) closePlayer();
        else finish();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (video == null) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME) return super.dispatchKeyEvent(e);
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_SPACE:
                togglePlay();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (!video.isPlaying()) togglePlay();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (video.isPlaying()) togglePlay();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                seekBy(-10_000);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                seekBy(10_000);
                return true;
            default:
                return true;
        }
    }

    // ---------------------------------------------------------------- data

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    /** The last download reached the server: a failure then is a missing list, not the box's internet. */
    private static volatile boolean serverAnswered;

    /** The list from GitHub (worker thread); kept for next time. Null when it could not be read. */
    static String download(Context c) {
        HttpURLConnection h = null;
        serverAnswered = false;
        try {
            // Tests only: `setprop persist.aura.tutoriales.url http://<pc>:<port>/tutoriales.json`.
            String test = SystemInfo.prop("persist.aura.tutoriales.url").trim();
            String url = test.startsWith("http") ? test : URL_DEFAULT + "?t=" + (System.currentTimeMillis() / 300000);
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(8000);
            h.setRequestProperty("User-Agent", "Aura-Launcher");
            int code = h.getResponseCode();
            serverAnswered = true;
            if (code != HttpURLConnection.HTTP_OK) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    out.write(b, 0, n);
                    if (out.size() > 256 * 1024) return null;
                }
            }
            String body = out.toString("UTF-8");
            new JSONObject(body).getJSONArray("tutoriales"); // Only a valid file replaces the kept one.
            prefs(c).edit().putString(JSON, body).apply();
            return body;
        } catch (Exception e) {
            Log.i(TAG, "list not read: " + e);
            return null;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    private List<Tutorial> parse(String json) {
        List<Tutorial> out = new ArrayList<>();
        try {
            JSONArray a = new JSONObject(json).getJSONArray("tutoriales");
            for (int i = 0; i < a.length(); i++) {
                Tutorial t = new Tutorial(a.getJSONObject(i));
                if (t.title.isEmpty() || !t.video.startsWith("http")) continue;
                boolean show = t.onlyWith.isEmpty();
                for (String pkg : t.onlyWith) show |= XuperApps.isInstalled(this, pkg);
                if (show) out.add(t);
            }
        } catch (Exception e) {
            Log.w(TAG, "bad list: " + e);
        }
        return out;
    }

    // ---------------------------------------------------------------- list

    private View build() {
        FrameLayout root = new FrameLayout(this);
        View dim = new View(this);
        dim.setBackgroundColor(0xB3000000);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));

        panel = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2121318);
        bg.setStroke(Math.max(1, Ui.u(1)), 0x26FFFFFF);
        bg.setCornerRadius(Ui.uf(22));
        panel.setBackground(bg);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(Ui.u(820), Ui.u(470), Gravity.CENTER);
        root.addView(panel, plp);
        panel.addView(listView(), new FrameLayout.LayoutParams(-1, -1));
        return root;
    }

    private View listView() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.u(28), Ui.u(22), Ui.u(28), Ui.u(18));
        TextView title = Ui.text(this, 26, Ui.medium, 1f);
        title.setText(R.string.tut_button);
        col.addView(title);
        TextView sub = Ui.text(this, 14, Ui.regular, 0.6f);
        sub.setText("Videos cortos para aprender a usar tu TV Box. Elige uno y presiona OK.");
        col.addView(sub, lp(-1, 6));
        listStatus = Ui.text(this, 15, Ui.regular, 0.8f);
        listStatus.setSingleLine(false);
        col.addView(listStatus, lp(-1, 16));

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, Ui.u(8), 0, Ui.u(8));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setClipChildren(false);
        scroll.addView(listBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        col.addView(scroll, slp);

        TextView hint = Ui.text(this, 12.5f, Ui.regular, 0.45f);
        hint.setText("Atrás: cerrar");
        col.addView(hint, lp(-2, 6));
        return col;
    }

    private void showList(String json) {
        shownJson = json;
        items = parse(json);
        listBox.removeAllViews();
        if (items.isEmpty()) {
            listStatus.setVisibility(View.VISIBLE);
            listStatus.setText("Pronto habrá tutoriales aquí.");
            return;
        }
        listStatus.setVisibility(View.GONE);
        final int cols = 3;
        LinearLayout row = null;
        View first = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                listBox.addView(row, lp(-1, i == 0 ? 0 : 16));
            }
            View card = card(items.get(i));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i % cols > 0) clp.leftMargin = Ui.u(16);
            row.addView(card, clp);
            if (first == null) first = card;
        }
        // Keep the last row's cards the same width as the others.
        int rest = items.size() % cols;
        if (rest > 0) {
            for (int i = rest; i < cols; i++) {
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, 1, 1f);
                clp.leftMargin = Ui.u(16);
                row.addView(new View(this), clp);
            }
        }
        if (first != null) first.post(first::requestFocus);
    }

    private View card(Tutorial t) {
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.u(8), Ui.u(8), Ui.u(8), Ui.u(10));
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.uf(14));
        bg.setColor(0x0FFFFFFF);
        c.setBackground(bg);
        FrameLayout pic = new FrameLayout(this);
        final ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ph = new GradientDrawable();
        ph.setCornerRadius(Ui.uf(10));
        ph.setColor(0xFF23252D);
        pic.setBackground(ph);
        pic.setClipToOutline(true);
        pic.addView(img, new FrameLayout.LayoutParams(-1, -1));
        TextView play = Ui.text(this, 22, Ui.medium, 0.9f);
        play.setText("▶");
        play.setGravity(Gravity.CENTER);
        pic.addView(play, new FrameLayout.LayoutParams(-1, -1));
        if (!t.duration.isEmpty()) {
            TextView d = Ui.text(this, 11.5f, Ui.medium, 1f);
            d.setText(t.duration);
            d.setPadding(Ui.u(6), Ui.u(2), Ui.u(6), Ui.u(2));
            GradientDrawable db = new GradientDrawable();
            db.setCornerRadius(Ui.uf(6));
            db.setColor(0xCC000000);
            d.setBackground(db);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            dlp.setMargins(0, 0, Ui.u(6), Ui.u(6));
            pic.addView(d, dlp);
        }
        c.addView(pic, new LinearLayout.LayoutParams(-1, Ui.u(128)));
        TextView title = Ui.text(this, 15, Ui.medium, 1f);
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setText(t.title);
        c.addView(title, lp(-1, 8));
        if (!t.text.isEmpty()) {
            TextView s = Ui.text(this, 12.5f, Ui.regular, 0.6f);
            s.setSingleLine(false);
            s.setMaxLines(2);
            s.setText(t.text);
            c.addView(s, lp(-1, 3));
        }
        c.setFocusable(true);
        c.setFocusableInTouchMode(true);
        c.setClickable(true);
        if (Build.VERSION.SDK_INT >= 26) c.setDefaultFocusHighlightEnabled(false);
        c.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0x33FFFFFF : 0x0FFFFFFF);
            bg.setStroke(has ? Math.max(2, Ui.u(2)) : 0, 0xFFF5F5F7);
        });
        c.setOnClickListener(v -> {
            lastFocused = v;
            openPlayer(t);
        });
        loadPicture(t.picture, img);
        return c;
    }

    /** The small picture, kept in the cache folder (one download per picture). */
    private void loadPicture(final String url, final ImageView into) {
        if (url == null || !url.startsWith("http")) return;
        final File f = new File(getCacheDir(), "tut-" + Integer.toHexString(url.hashCode()) + ".img");
        new Thread(() -> {
            try {
                if (!f.exists() || f.length() == 0) {
                    HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                    h.setConnectTimeout(8000);
                    h.setReadTimeout(10000);
                    h.setRequestProperty("User-Agent", "Aura-Launcher");
                    File tmp = new File(f.getPath() + ".part");
                    try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] b = new byte[16384];
                        int n;
                        long total = 0;
                        while ((n = in.read(b)) > 0) {
                            out.write(b, 0, n);
                            total += n;
                            if (total > 2 * 1024 * 1024) throw new java.io.IOException("too big");
                        }
                    } finally {
                        h.disconnect();
                    }
                    if (!tmp.renameTo(f)) return;
                }
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                final Bitmap bm = BitmapFactory.decodeFile(f.getPath(), o);
                if (bm != null) runOnUiThread(() -> {
                    if (!isDestroyed()) into.setImageBitmap(bm);
                });
            } catch (Exception e) {
                Log.i(TAG, "picture: " + e);
            }
        }, "aura-tut-img").start();
    }

    // ---------------------------------------------------------------- player

    private void openPlayer(Tutorial t) {
        panel.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.u(22), Ui.u(16), Ui.u(22), Ui.u(14));
        TextView title = Ui.text(this, 19, Ui.medium, 1f);
        title.setText(t.title);
        col.addView(title);

        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(0xFF000000);
        video = new VideoView(this);
        video.setFocusable(false);
        screen.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        spinner = new ProgressBar(this);
        spinner.setIndeterminate(true);
        screen.addView(spinner, new FrameLayout.LayoutParams(Ui.u(48), Ui.u(48), Gravity.CENTER));
        stateText = Ui.text(this, 15, Ui.medium, 1f);
        stateText.setSingleLine(false);
        stateText.setGravity(Gravity.CENTER);
        stateText.setVisibility(View.GONE);
        screen.addView(stateText, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        // 16:9 inside the panel.
        int w = Ui.u(820 - 44), h = Math.round(w * 9 / 16f);
        int maxH = Ui.u(470 - 150); // Title, progress line and hint keep their room.
        if (h > maxH) {
            h = maxH;
            w = Math.round(h * 16 / 9f);
        }
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(w, h);
        vlp.gravity = Gravity.CENTER_HORIZONTAL;
        vlp.topMargin = Ui.u(10);
        col.addView(screen, vlp);

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout track = new FrameLayout(this);
        GradientDrawable tb = new GradientDrawable();
        tb.setCornerRadius(Ui.uf(3));
        tb.setColor(0x33FFFFFF);
        track.setBackground(tb);
        bar = new View(this);
        GradientDrawable fb = new GradientDrawable();
        fb.setCornerRadius(Ui.uf(3));
        fb.setColor(Ui.ACCENT);
        bar.setBackground(fb);
        track.addView(bar, new FrameLayout.LayoutParams(0, -1));
        foot.addView(track, new LinearLayout.LayoutParams(0, Ui.u(6), 1f));
        timeText = Ui.text(this, 13, Ui.medium, 0.8f);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.leftMargin = Ui.u(12);
        foot.addView(timeText, tl);
        col.addView(foot, lp(-1, 10));
        TextView hint = Ui.text(this, 12.5f, Ui.regular, 0.5f);
        hint.setText("OK: pausa / continuar   ·   ◀ ▶: 10 segundos   ·   Atrás: volver a la lista");
        col.addView(hint, lp(-2, 6));
        panel.addView(col, new FrameLayout.LayoutParams(-1, -1));

        video.setOnPreparedListener(mp -> {
            spinner.setVisibility(View.GONE);
            mp.setOnInfoListener((p, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) spinner.setVisibility(View.VISIBLE);
                else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) spinner.setVisibility(View.GONE);
                return false;
            });
            video.start();
            playing = true;
            paintState();
        });
        video.setOnCompletionListener(mp -> {
            playing = false;
            stateText.setVisibility(View.VISIBLE);
            stateText.setText("Terminó.  OK: verlo otra vez   ·   Atrás: otros tutoriales");
            paintProgress();
        });
        video.setOnErrorListener((mp, what, extra) -> {
            Log.w(TAG, "video error " + what + "/" + extra + " " + t.video);
            spinner.setVisibility(View.GONE);
            stateText.setVisibility(View.VISIBLE);
            stateText.setText("No se pudo reproducir el video.\nRevisa tu internet e inténtalo de nuevo.");
            playing = false;
            return true;
        });
        fetchVideo(t.video, video);
        main.post(tick);
    }

    /**
     * Plays the video from a copy in the cache folder, downloaded here with Java's own connection. The players of
     * these boxes cannot open GitHub's links themselves (they redirect to another server, over a TLS the old
     * native player does not speak), so streaming the link failed on the box. The copy is kept: the next time it
     * opens at once, and it is downloaded again only when the published file changes size. Without internet a
     * copy already there still plays.
     */
    private void fetchVideo(final String url, final VideoView into) {
        final File f = new File(getCacheDir(), "tut-" + Integer.toHexString(url.hashCode()) + ".mp4");
        new Thread(() -> {
            HttpURLConnection h = null;
            try {
                h = (HttpURLConnection) new URL(url).openConnection();
                h.setConnectTimeout(8000);
                h.setReadTimeout(15000);
                h.setRequestProperty("User-Agent", "Aura-Launcher");
                long size = -1;
                try {
                    size = Long.parseLong(h.getHeaderField("Content-Length"));
                } catch (Exception ignored) {
                }
                if (h.getResponseCode() != 200) throw new java.io.IOException("HTTP " + h.getResponseCode());
                if (!(f.exists() && f.length() > 0 && f.length() == size)) {
                    File tmp = new File(f.getPath() + ".part");
                    try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] b = new byte[32768];
                        int n, shown = -1;
                        long total = 0;
                        while ((n = in.read(b)) > 0) {
                            if (video != into) return; // The owner went back to the list.
                            out.write(b, 0, n);
                            total += n;
                            if (total > 60L * 1024 * 1024) throw new java.io.IOException("too big");
                            final int pct = size > 0 ? (int) (total * 100 / size) : -1;
                            if (pct != shown && pct >= 0) {
                                shown = pct;
                                runOnUiThread(() -> {
                                    if (video != into) return;
                                    stateText.setVisibility(View.VISIBLE);
                                    stateText.setText("Cargando el video… " + pct + "%");
                                });
                            }
                        }
                    }
                    if (size > 0 && tmp.length() != size) throw new java.io.IOException("incomplete");
                    if (f.exists() && !f.delete()) throw new java.io.IOException("old copy stays");
                    if (!tmp.renameTo(f)) throw new java.io.IOException("rename");
                }
            } catch (Exception e) {
                Log.i(TAG, "video download: " + e);
                if (!(f.exists() && f.length() > 0)) {
                    runOnUiThread(() -> {
                        if (video != into) return;
                        spinner.setVisibility(View.GONE);
                        stateText.setVisibility(View.VISIBLE);
                        stateText.setText("No se pudo cargar el video.\nRevisa tu internet e inténtalo de nuevo.");
                    });
                    return;
                }
            } finally {
                if (h != null) h.disconnect();
            }
            runOnUiThread(() -> {
                if (video != into) return;
                stateText.setVisibility(View.GONE);
                // Through the box's own address, not the file path: see LocalVideoServer.
                try {
                    if (videoServer != null) videoServer.close();
                    videoServer = new LocalVideoServer(f);
                    into.setVideoURI(Uri.parse(videoServer.url()));
                } catch (java.io.IOException e) {
                    Log.i(TAG, "local server: " + e);
                    into.setVideoURI(Uri.fromFile(f));
                }
            });
        }, "aura-tut-video").start();
    }

    private void closePlayer() {
        main.removeCallbacks(tick);
        if (video != null) video.stopPlayback();
        video = null;
        if (videoServer != null) videoServer.close();
        videoServer = null;
        panel.removeAllViews();
        panel.addView(listView(), new FrameLayout.LayoutParams(-1, -1));
        final String json = shownJson;
        if (json != null) showList(json);
        else listStatus.setText("Cargando tutoriales…");
    }

    private void togglePlay() {
        if (video == null) return;
        if (stateText.getVisibility() == View.VISIBLE && !playing && video.getDuration() > 0
                && video.getCurrentPosition() >= video.getDuration() - 1000) {
            video.seekTo(0);
        }
        if (video.isPlaying()) {
            video.pause();
            playing = false;
        } else {
            video.start();
            playing = true;
        }
        paintState();
    }

    private void seekBy(int ms) {
        if (video == null || video.getDuration() <= 0) return;
        int to = Math.max(0, Math.min(video.getDuration() - 500, video.getCurrentPosition() + ms));
        video.seekTo(to);
        paintProgress();
    }

    private void paintState() {
        if (stateText == null) return;
        if (playing) {
            stateText.setVisibility(View.GONE);
        } else if (video != null && video.getDuration() > 0) {
            stateText.setVisibility(View.VISIBLE);
            stateText.setText("❚❚  En pausa  ·  OK para continuar");
        }
    }

    private void paintProgress() {
        if (video == null || bar == null) return;
        int dur = video.getDuration(), pos = video.getCurrentPosition();
        if (dur <= 0) {
            timeText.setText("");
            return;
        }
        View track = (View) bar.getParent();
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) bar.getLayoutParams();
        p.width = Math.round(track.getWidth() * Math.min(1f, pos / (float) dur));
        bar.setLayoutParams(p);
        timeText.setText(clock(pos) + " / " + clock(dur));
    }

    private static String clock(int ms) {
        int s = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private static LinearLayout.LayoutParams lp(int width, float top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(width, -2);
        l.topMargin = Ui.u(top);
        return l;
    }
}
