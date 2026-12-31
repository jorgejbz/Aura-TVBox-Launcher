package com.jajua.aura;

import android.accessibilityservice.AccessibilityService;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Links the voice remote ({@link RemoteModel}) by Bluetooth, which its microphone and mouse need; every other button
 * works by infrared with nothing to link. Shown only when one of those two buttons is pressed on a remote that is not
 * linked: then they arrive by infrared, as {@link #KEY} (Teclas in the profile). Once linked, the firmware gets
 * them by Bluetooth and this never appears.
 *
 * The firmware's own app (com.dymt.bluetoothremote) searches for the remote and links it, but its screen is in English:
 * it does its work below this one, which is drawn by the button service.
 *
 * It also has a fault: right after linking it asks for a connection that the system is already making, takes the
 * refusal for a failure, deletes the link and searches again, for ever (seen on the box 2026-12-28). So it is only
 * used to find the remote: as soon as the linking starts Aura switches it off, and the system finishes on its own.
 * That fault can also leave the system's Bluetooth stuck "connecting", refusing every later remote: only switching
 * Bluetooth off and on clears it ({@link #isStuck}).
 */
final class RemotePairing {
    private static final String TAG = "AuraControl";
    /** The firmware keeps KEYCODE_PAIRING for itself; nothing uses this one. */
    static final int KEY = KeyEvent.KEYCODE_TV_TELETEXT;
    private static final ComponentName LINKER =
            new ComponentName("com.dymt.bluetoothremote", "com.dymt.bluetoothremote.MainActivity");
    private static final int VENDOR = 0x1d5a, PRODUCT = 0xc081;
    /** Linked but not connected after this long: search again. */
    private static final long CONNECT_MS = 15_000L;
    /** BluetoothProfile.HID_HOST (hidden): keyboards and remotes. */
    private static final int HID_HOST = 4;
    /** A remote linked before gets this long to come back: the search deletes its link. */
    private static final long KNOWN_MS = 15_000L;
    private static final long GIVE_UP_MS = 3 * 60_000L;
    /** Once found, a repeated search (the first link often fails and the next one works) stays on "Enlazando…". */
    private static final long FOUND_MS = 40_000L;

    private final AccessibilityService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private View screen;
    private TextView status;
    private long since;
    private boolean linked;
    /** When the linking of a found remote started (elapsedRealtime), 0 while none was found. */
    private long found;
    private final BroadcastReceiver bonds = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            int state = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
            Log.i(TAG, "link state " + state);
            if (screen == null || linked) return;
            main.removeCallbacks(search);
            if (state == BluetoothDevice.BOND_BONDING) {
                switchLinker(false);
                if (!isFound()) found = SystemClock.elapsedRealtime();
                status.setText(LINKING);
            } else {
                // Linked: the system connects it by itself. Failed: search again.
                main.postDelayed(search, state == BluetoothDevice.BOND_BONDED ? CONNECT_MS : 1000);
            }
        }
    };
    private final Runnable search = this::search;
    private static final String LINKING = "Control encontrado. Enlazando…";

    /** A remote was found a moment ago: the screen must not go back to "Buscando…". */
    private boolean isFound() {
        return found != 0 && SystemClock.elapsedRealtime() - found < FOUND_MS;
    }

    RemotePairing(AccessibilityService service) {
        this.service = service;
    }

    boolean isShown() {
        return screen != null;
    }

    static boolean isLinked() {
        for (int id : InputDevice.getDeviceIds()) {
            if (isRemote(InputDevice.getDevice(id))) return true;
        }
        return false;
    }

    static boolean isRemote(InputDevice d) {
        return d != null && d.getVendorId() == VENDOR && d.getProductId() == PRODUCT;
    }

    /** Linked before, though it may be asleep or still connecting (for a while after switching the box on). */
    private static boolean isKnown() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null) return false;
        java.util.Set<BluetoothDevice> all = bt.getBondedDevices();
        if (all != null) for (BluetoothDevice d : all) if (d.getName() != null && d.getName().startsWith("MG4")) return true;
        return false;
    }

    /** Off also ends it at once, before it can delete the link. */
    private void switchLinker(boolean on) {
        try {
            service.getPackageManager().setComponentEnabledSetting(LINKER,
                    on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    on ? PackageManager.DONT_KILL_APP : 0);
        } catch (RuntimeException e) {
            Log.w(TAG, "linking app not switched " + (on ? "on: " : "off: ") + e);
        }
    }

    private static boolean isStuck(BluetoothAdapter bt) {
        return bt.getState() == BluetoothAdapter.STATE_ON
                && bt.getProfileConnectionState(HID_HOST) == BluetoothProfile.STATE_CONNECTING;
    }

    /** Switches Bluetooth on (off first when it is on), then searches. Repeats itself until it is ready. */
    private final Runnable restart = new Runnable() {
        @Override
        public void run() {
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            if (screen == null || bt == null) return;
            int state = bt.getState();
            if (state == BluetoothAdapter.STATE_ON && !isStuck(bt)) {
                search();
                return;
            }
            Log.i(TAG, "restarting Bluetooth, state " + state);
            if (state == BluetoothAdapter.STATE_ON) bt.disable();
            else if (state == BluetoothAdapter.STATE_OFF) bt.enable();
            main.postDelayed(this, 1000);
        }
    };

    /** Opens the firmware's app, which searches by itself. It is off after every link, its own or ours. */
    private boolean search() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (screen != null && bt != null && (bt.getState() != BluetoothAdapter.STATE_ON || isStuck(bt))) {
            switchLinker(false);
            status.setText(isFound() ? LINKING : "Preparando el Bluetooth…");
            main.post(restart);
            return true;
        }
        switchLinker(true);
        try {
            service.startActivity(new Intent().setComponent(LINKER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "no linking app: " + e);
            return false;
        }
        if (status != null) status.setText(isFound() ? LINKING : "Buscando tu control…");
        return true;
    }

    /** Main thread. */
    void show() {
        if (screen != null || isLinked()) return;
        Ui.init(service);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        View v = build();
        try {
            ((WindowManager) service.getSystemService(Context.WINDOW_SERVICE)).addView(v, lp);
        } catch (RuntimeException e) {
            Log.w(TAG, "screen refused: " + e);
            return;
        }
        screen = v;
        linked = false;
        found = 0;
        service.registerReceiver(bonds, new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED));
        since = SystemClock.elapsedRealtime();
        main.postDelayed(check, 1000);
        if (isKnown()) {
            status.setText("Conectando con tu control… Presiona cualquier botón.");
            main.postDelayed(search, KNOWN_MS);
        } else if (!search()) {
            close();
        }
    }

    private final Runnable check = new Runnable() {
        @Override
        public void run() {
            if (screen == null) return;
            if (isLinked()) {
                linked = true;
                main.removeCallbacks(search);
                status.setText("✓  ¡Listo! Ya puedes usar el micrófono y el ratón.");
                status.setTextColor(0xFF7BD88F);
                main.postDelayed(RemotePairing.this::close, 3000);
            } else if (SystemClock.elapsedRealtime() - since > GIVE_UP_MS) {
                close();
            } else {
                if (found != 0 && !isFound()) {
                    // Too long: the person must press the buttons again.
                    found = 0;
                    status.setText("No se pudo enlazar. Repite los pasos 2 y 3.");
                }
                main.postDelayed(this, 1000);
            }
        }
    };

    /** Every key while the screen is up: only Atrás and Inicio do something. */
    void onKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_UP && !linked
                && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME)) main.post(this::close);
    }

    void close() {
        main.removeCallbacksAndMessages(null);
        if (screen == null) return;
        service.unregisterReceiver(bonds);
        // Leaves the firmware's app first, so its screen does not flash.
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
        final View v = screen;
        screen = null;
        if (!linked) switchLinker(false); // Or it would keep searching behind, and delete a later link.
        main.postDelayed(() -> {
            try {
                ((WindowManager) service.getSystemService(Context.WINDOW_SERVICE)).removeView(v);
            } catch (RuntimeException ignored) {
                // Already gone with the service.
            }
        }, 700);
    }

    private View build() {
        Context c = service;
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(0xFF10111A);
        row.setPadding(Ui.u(Ui.SAFE_X), Ui.u(Ui.SAFE_Y), Ui.u(Ui.SAFE_X), Ui.u(Ui.SAFE_Y));
        row.addView(new WelcomeActivity.RemoteView(c, RemoteModel.VOICE_OK, RemoteModel.VOICE_VOL_DOWN),
                new LinearLayout.LayoutParams(Ui.u(300), -1));
        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 1f);
        rlp.leftMargin = Ui.u(40);
        row.addView(right, rlp);
        TextView title = Ui.text(c, 32, Ui.medium, 1f);
        title.setSingleLine(false);
        title.setText("Activa el micrófono de tu control");
        right.addView(title);
        line(right, "Solo se hace una vez. También activa el ratón.", 0.7f, 10);
        line(right, "1.  Acerca el control a la TV Box.", 0.95f, 22);
        line(right, "2.  Mantén presionados OK y VOL− al mismo tiempo (los que brillan en la foto).", 0.95f, 12);
        line(right, "3.  Suéltalos cuando parpadee la luz del control y espera unos segundos.", 0.95f, 12);
        status = line(right, "Buscando tu control…", 1f, 26);
        line(right, "Atrás: dejarlo para después. Lo demás funciona sin esto.", 0.5f, 18);
        return row;
    }

    private TextView line(LinearLayout into, String text, float alpha, float top) {
        TextView t = Ui.text(service, 18, Ui.regular, alpha);
        t.setSingleLine(false);
        t.setEllipsize(null);
        t.setText(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.u(top);
        into.addView(t, lp);
        return t;
    }
}
