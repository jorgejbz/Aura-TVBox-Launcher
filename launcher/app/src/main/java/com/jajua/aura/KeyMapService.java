package com.jajua.aura;

import android.accessibilityservice.AccessibilityService;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Opens the app the user assigned to a remote button, from anywhere. Uses the standard
 * accessibility key filter. The only screen content it looks at is the search box of the Xupers ({@link AppSearch}).
 */
public final class KeyMapService extends AccessibilityService {
    interface CaptureListener {
        void onKeyCaptured(int keyCode);
    }

    /** Set while Aura's "press a button" dialog is open; the next key goes there instead. */
    static volatile CaptureListener capture;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** The chip's temperature, also while another app (a video) is in front. */
    private HeatGuard.Watcher heat;
    private RemotePairing pairing;

    /**
     * True while this service is connected in Aura's process. When Aura's process is killed (low memory, a tool),
     * Android 7 can keep the service in its enabled list without bringing it back; it then still routes every remote
     * key to this dead filter and the remote does nothing at all. {@link KeyMap#reviveService} checks this flag.
     */
    static volatile boolean alive;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        alive = true;
        if (RemoteModel.isVoice()) {
            // Or the search box could not be written after Aura's own window closes (AppSearch).
            android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                setServiceInfo(info);
            }
        }
        Animations.calm(this);
        if (heat == null) {
            heat = new HeatGuard.Watcher(this, (android.view.WindowManager) getSystemService(WINDOW_SERVICE));
            heat.start();
        }
    }

    @Override
    public void onDestroy() {
        alive = false;
        if (heat != null) heat.stop();
        heat = null;
        if (pairing != null) pairing.close();
        pairing = null;
        super.onDestroy();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == MouseMode.KEYCODE_SWITCH && !RemoteModel.isVoice()) { // On the HiSilicon, 288 is FAVORITES.
            // The firmware switches the mode itself; keep the key from the app in front (its notices are in
            // English) and give Aura's notice and an immediate pointer change once the switch has happened.
            if (event.getAction() == KeyEvent.ACTION_UP) main.postDelayed(() -> MouseMode.afterSwitch(this), 150);
            return true;
        }
        if (pairing != null && pairing.isShown()) {
            pairing.onKey(event);
            return true;
        }
        if (code == RemotePairing.KEY && RemoteModel.isVoice()) {
            // By Bluetooth: the microphone. By infrared: the microphone or the mouse, not linked yet.
            if (RemotePairing.isRemote(event.getDevice()) || VoiceActivity.testing()) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    // Looked at now, before Aura's window covers it. Not in the key's own call: that must return fast.
                    main.post(() -> {
                        VoiceActivity.searchIn = AppSearch.inFront(this);
                        show(VoiceActivity.searchIn != null ? VoiceActivity.InSearch.class : VoiceActivity.class);
                    });
                }
                return true;
            }
            if (event.getAction() == KeyEvent.ACTION_UP) {
                main.post(() -> {
                    if (pairing == null) pairing = new RemotePairing(this);
                    pairing.show();
                });
            }
            return true;
        }
        if (code == RemoteModel.GEAR && RemoteModel.isVoice()) {
            if (event.getAction() == KeyEvent.ACTION_UP) show(SettingsPanel.class);
            return true;
        }
        if (KeyMap.isReserved(code)) return false;

        CaptureListener l = capture;
        if (l != null) {
            if (event.getAction() == KeyEvent.ACTION_UP) main.post(() -> l.onKeyCaptured(code));
            return true;
        }

        String pkg = KeyMap.get(this, code);
        if (pkg == null) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) launch(pkg);
        return true;
    }

    /** One of Aura's own screens, over whatever is in front. */
    private void show(Class<?> screen) {
        try {
            startActivity(new Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (RuntimeException ignored) {
            // Nothing to show.
        }
    }

    private void launch(String pkg) {
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) return;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // App was removed after being assigned; nothing to open.
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Nothing to do: AppSearch looks at the window itself, when the microphone is pressed.
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt.
    }
}
