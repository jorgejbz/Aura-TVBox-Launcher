package com.jajua.aura;

import android.os.Build;
import android.view.KeyEvent;

/**
 * Which remote came with this box. The Rockchip boxes have the infrared one with the YTB / PVD / GOG / DIN row; the
 * HiSilicon Hi3798MV300 ones (docs/06) have one with a microphone (Bluetooth) and YouTube / Netflix / Prime Video /
 * Google Play at the bottom. Set with remote=voz in {@link Defaults}, or known by the firmware's build.
 */
final class RemoteModel {
    /** The four app buttons on remote_voz.webp, as fractions of the picture: left, top, right, bottom. */
    static final float[] VOICE_APPS = {0.090f, 0.662f, 0.908f, 0.785f};
    /** The OK button: centre x, centre y, width (of the width), height (of the height). */
    static final float[] VOICE_OK = {0.488f, 0.302f, 0.31f, 0.088f};

    /** VOL-, pressed with OK to link it by Bluetooth ({@link RemotePairing}). */
    static final float[] VOICE_VOL_DOWN = {0.200f, 0.619f, 0.17f, 0.040f};

    /** The gear button, which the firmware would open Android's settings with (Teclas in the profile). */
    static final int GEAR = KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU;

    private static Boolean voice;

    private RemoteModel() {}

    /**
     * What is printed on the four app buttons. The firmware opens YouTube, Netflix... itself before Aura sees the key,
     * so the box's key layout sends the colour keys instead (Teclas in the profile, scripts/perfiles).
     */
    static String voiceButton(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_PROG_RED: return "YouTube";
            case KeyEvent.KEYCODE_PROG_GREEN: return "Netflix";
            case KeyEvent.KEYCODE_PROG_YELLOW: return "Prime Video";
            case KeyEvent.KEYCODE_PROG_BLUE: return "Google Play";
            case KeyEvent.KEYCODE_TV_DATA_SERVICE: return "TV"; // Only by Bluetooth. Not GUIDE: Android keeps that one for Google TV.
            default: return null;
        }
    }

    static boolean isVoice() {
        if (voice == null) {
            String set = Defaults.remote();
            voice = set != null ? set.equals("voz") : Build.DISPLAY.startsWith("ATV-20260521-201YS300");
        }
        return voice;
    }
}
