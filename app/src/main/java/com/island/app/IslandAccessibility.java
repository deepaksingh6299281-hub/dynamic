package com.island.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Hosts the island as an accessibility overlay so it also shows on the lock
 * screen, and watches for app switches to trigger the bounce.
 */
public class IslandAccessibility extends AccessibilityService {

    static IslandAccessibility instance;

    private Island island;
    private String launcher = "";
    private String lastPkg;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        launcher = findLauncher();
        sync();
    }

    /** Called by the settings screen after Start / Stop. */
    static void syncNow() {
        IslandAccessibility a = instance;
        if (a != null) a.sync();
    }

    private void sync() {
        boolean on = getSharedPreferences(Island.PREFS, MODE_PRIVATE).getBoolean("on", false);
        if (on && island == null) {
            IslandService.releaseOverlay();
            island = new Island(this, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
            island.attach();
        } else if (!on && island != null) {
            island.detach();
            island = null;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (island == null || e == null) return;
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence p = e.getPackageName();
        if (p == null) return;
        String pkg = p.toString();

        // Ignore our own windows, the status bar / lock screen and keyboards
        if (pkg.equals(getPackageName())
                || pkg.equals("com.android.systemui")
                || pkg.contains("inputmethod")
                || pkg.contains("keyboard")) {
            return;
        }
        if (pkg.equals(lastPkg)) return;
        boolean first = lastPkg == null;
        lastPkg = pkg;
        if (first) return;

        island.bounce(pkg.equals(launcher));
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (island != null) island.onConfigurationChanged(newConfig);
    }

    @Override
    public void onDestroy() {
        if (island != null) island.detach();
        island = null;
        instance = null;
        IslandService.restoreOverlay();
        super.onDestroy();
    }

    private String findLauncher() {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo r = getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            if (r != null && r.activityInfo != null) return r.activityInfo.packageName;
        } catch (Exception ignored) {
        }
        return "";
    }
}
