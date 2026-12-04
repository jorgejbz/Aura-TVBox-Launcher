package com.jajua.aura;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;
import android.view.PointerIcon;
import android.widget.Toast;

/**
 * The remote's mouse button (KEYCODE_TV_KEYMOUSE_MODE_SWITCH on these Rockchip firmwares). The firmware itself
 * switches the arrows to a mouse pointer and back (system property {@link #PROP}); two things about it are fixed here:
 * <ul>
 * <li>Its notices are hard-coded in English in the firmware's Activity.onKeyDown ("Enter into mouse mode, click again
 * to quit" / "Restore to default button mode"). The button service keeps the key from reaching the app in front, so
 * they never show, and shows Aura's own in the box's language instead.</li>
 * <li>Switched off, the firmware leaves the pointer on screen until it times out (about 15 s). Aura swaps it for a
 * transparent one at once, and back to the arrow when the mode is switched on.</li>
 * </ul>
 */
final class MouseMode {
    static final int KEYCODE_SWITCH = 288;
    private static final String PROP = "sys.KeyMouse.mKeyMouseState";
    private static final String TAG = "AuraMouse";

    private static Toast shown;

    private MouseMode() {}

    static boolean isOn() {
        return "on".equals(SystemInfo.prop(PROP));
    }

    /** After the switch key: the firmware has toggled the mode; match the pointer and say so. */
    static void afterSwitch(Context c) {
        boolean on = isOn();
        pointer(on);
        if (shown != null) shown.cancel();
        shown = Toast.makeText(c.getApplicationContext(),
                on ? R.string.mouse_on : R.string.mouse_off, on ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT);
        shown.show();
    }

    /** The arrow, or a 1x1 transparent pointer so it disappears now instead of after the firmware's timeout. */
    static void pointer(boolean visible) {
        try {
            Class<?> im = Class.forName("android.hardware.input.InputManager");
            Object inst = im.getMethod("getInstance").invoke(null);
            if (visible) {
                im.getMethod("setPointerIconType", int.class).invoke(inst, PointerIcon.TYPE_ARROW);
            } else {
                Bitmap clear = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                PointerIcon icon = PointerIcon.create(clear, 0f, 0f);
                im.getMethod("setCustomPointerIcon", PointerIcon.class).invoke(inst, icon);
            }
        } catch (Throwable t) {
            Log.w(TAG, "pointer " + visible + ": " + t);
        }
    }
}
