package com.jajua.aura;

import android.accessibilityservice.AccessibilityService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Arrays;
import java.util.List;

/**
 * 1.6.6: searching by voice inside Xuper TV, Xuper X1X, Xuper GM and Telelatino GM. With their search screen open, the
 * microphone button writes what is said in its box and presses "Busca". The four are builds of the same app, with the
 * same names for both. Only those two views of only these apps are ever looked at.
 */
final class AppSearch {
    private static final String TAG = "AuraBuscar";
    private static final List<String> APPS = Arrays.asList(
            XuperApps.TV_PKG, XuperApps.X1X_PKG, XuperApps.GM_PKG, XuperApps.TELELATINO_PKG);
    private static final String BOX = ":id/etSearchInput", BUTTON = ":id/mBtKeySearch";

    /**
     * The two views, kept from the press: when Aura's own window closes the system does not tell which one is active
     * again (getRootInActiveWindow stays empty). These still work, thanks to FLAG_RETRIEVE_INTERACTIVE_WINDOWS.
     */
    private static AccessibilityNodeInfo box, button;

    private AppSearch() {}

    /** The app whose search screen is in front, or null. */
    static String inFront(AccessibilityService s) {
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root == null || root.getPackageName() == null) {
            Log.i(TAG, "no window to look at");
            return null;
        }
        String pkg = root.getPackageName().toString();
        if (!APPS.contains(pkg)) return null;
        box = find(root, pkg + BOX);
        button = find(root, pkg + BUTTON);
        boolean open = box != null;
        Log.i(TAG, pkg + (open ? ": search open" : ": no search open"));
        return open ? pkg : null;
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root, String id) {
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(id)) if (n.isVisibleToUser()) return n;
        return null;
    }

    /** Main thread. Once Aura's own window is gone: writes what was said and searches. */
    static void write(String text) {
        final AccessibilityNodeInfo into = box, go = button;
        box = button = null;
        if (into == null) return;
        final Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(new Runnable() {
            private int tries = 10;

            @Override
            public void run() {
                Bundle b = new Bundle();
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                if (!into.refresh() || !into.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
                    if (--tries > 0) main.postDelayed(this, 300);
                    else Log.w(TAG, "search box gone");
                    return;
                }
                main.postDelayed(() -> Log.i(TAG, "written, searched: " + (go != null && go.refresh()
                        && go.performAction(AccessibilityNodeInfo.ACTION_CLICK))), 400);
            }
        }, 350);
    }
}
