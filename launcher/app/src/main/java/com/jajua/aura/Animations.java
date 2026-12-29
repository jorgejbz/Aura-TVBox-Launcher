package com.jajua.aura;

import android.animation.ValueAnimator;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;

/**
 * Switches off Android's animations for the other apps, because of heat. While a channel of the Xuper apps does not
 * load, or there is no internet, their spinner redraws the whole screen up to 60 times a second for as long as it is
 * there. Measured with Xuper TV (2026-12-28): an RK3228A with a fan went 84 → 110 °C in 100 s (its chip resets at
 * 120 °C) and the Hi3798MV300 83 → 98 °C; with live TV both stay at 81-86 °C. With this at 0 the spinner stands
 * still, and the same RK3228A cooled down to 76 °C instead. Aura keeps its own animations, which always end.
 */
final class Animations {
    private static final String TAG = "AuraCalor";

    private Animations() {}

    /** The models that need it. The older Hi3798MV300H is left alone: 60 °C with live TV, 75 °C with the spinner. */
    static boolean hotBox() {
        return SystemInfo.prop("ro.board.platform").startsWith("rk322") || RemoteModel.isVoice();
    }

    /** At every start: a factory reset, or the developer options, bring them back. */
    static void calm(Context c) {
        if (!hotBox()) return;
        try {
            if (Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return;
            Settings.Global.putFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 0f);
            Log.i(TAG, "animations of the other apps off");
        } catch (RuntimeException e) { // Without WRITE_SECURE_SETTINGS (Aura not in /system).
            Log.w(TAG, "animations not switched off: " + e);
        }
    }

    /** Android hands the setting to every process with its first window; Aura's screens go back to normal speed. */
    static void keepOurs() {
        if (!hotBox()) return;
        try {
            ValueAnimator.class.getMethod("setDurationScale", float.class).invoke(null, 1f);
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "Aura without animations: " + e);
        }
    }
}
