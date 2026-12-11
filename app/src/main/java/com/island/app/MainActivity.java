package com.island.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Setup screen: permissions, start/stop, effects and position sliders. */
public class MainActivity extends Activity {

    private SharedPreferences prefs;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(Island.PREFS, MODE_PRIVATE);

        askPermissions();

        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(60), dp(20), dp(40));
        scroll.addView(col);

        TextView head = new TextView(this);
        head.setText("Dynamic Island");
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(Color.WHITE);
        col.addView(head);

        status = new TextView(this);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        status.setPadding(0, dp(8), 0, dp(16));
        col.addView(status);

        col.addView(button("1. Allow \"Display over other apps\"", () ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())))));
        col.addView(button("2. Turn on Accessibility (lock screen + bounce)", () -> {
            Toast.makeText(this, "Tap \"Dynamic Island\" in the list and turn it on",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        }));
        col.addView(button("3. Allow notification access (notifications + music)", () ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        col.addView(button("Blocked? Open App info → ⋮ → Allow restricted settings", () ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())))));

        col.addView(button("Start island", this::startIsland));
        col.addView(button("Stop island", () -> {
            prefs.edit().putBoolean("on", false).apply();
            IslandAccessibility.syncNow();
            stopService(new Intent(this, IslandService.class));
            status.postDelayed(this::updateStatus, 300);
        }));

        col.addView(check("Bounce when switching apps / going home", "bounce"));
        col.addView(check("Face ID animation when the screen turns on", "faceid"));

        col.addView(slider("Distance from top (dp)", "top", 0, 80, 11, 0));
        col.addView(slider("Move left / right (dp)", "x", 0, 200, 100, -100));
        col.addView(slider("Size (%)", "scale", 60, 150, 100, 0));

        TextView tips = new TextView(this);
        tips.setText("\nTips\n"
                + "• Tap the island to see the time and battery.\n"
                + "• Long-press it to open this screen.\n"
                + "• Tap the island, then the torch button, to turn the flashlight on or off.\n"
                + "• Music player needs step 3 (notification access).\n"
                + "• Bluetooth pop-up needs the \"Nearby devices\" permission. If you said no, "
                + "allow it in App info → Permissions.\n"
                + "• Lock screen padlock, Face ID animation and the app-switch bounce "
                + "need step 2 (Accessibility).\n"
                + "• If Android says \"Restricted setting\", use the \"Blocked?\" button, "
                + "tap ⋮ at the top right, choose \"Allow restricted settings\", then try again.\n"
                + "• If it disappears after a while, turn off battery optimisation for this app.");
        tips.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        col.addView(tips);

        setContentView(scroll);
    }

    /** Notifications (for the running notice) and Bluetooth (device name pop-up). */
    private void askPermissions() {
        java.util.ArrayList<String> need = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.getBoolean("on", false) && IslandService.instance == null
                && (Settings.canDrawOverlays(this) || IslandAccessibility.instance != null)) {
            startForegroundService(new Intent(this, IslandService.class));
        }
        IslandAccessibility.syncNow();
        updateStatus();
    }

    private void startIsland() {
        if (!Settings.canDrawOverlays(this) && IslandAccessibility.instance == null) {
            Toast.makeText(this, "First allow \"Display over other apps\" or turn on Accessibility",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        prefs.edit().putBoolean("on", true).apply();
        IslandAccessibility.syncNow();
        startForegroundService(new Intent(this, IslandService.class));
        status.postDelayed(this::updateStatus, 300);
    }

    private void updateStatus() {
        boolean overlay = Settings.canDrawOverlays(this);
        boolean access = IslandAccessibility.instance != null;
        String listeners = Settings.Secure.getString(getContentResolver(),
                "enabled_notification_listeners");
        boolean notif = listeners != null && listeners.contains(getPackageName());
        boolean on = prefs.getBoolean("on", false);
        status.setText("Overlay permission: " + (overlay ? "✅" : "❌")
                + "\nAccessibility (lock screen + bounce): " + (access ? "✅" : "❌")
                + "\nNotification access (music): " + (notif ? "✅" : "❌")
                + "\nIsland: " + (on ? "on" : "off"));
    }

    private Button button(String text, Runnable action) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6);
        btn.setLayoutParams(p);
        return btn;
    }

    private CheckBox check(String text, String key) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cb.setChecked(prefs.getBoolean(key, true));
        cb.setOnCheckedChangeListener((v, checked) ->
                prefs.edit().putBoolean(key, checked).apply());
        cb.setPadding(dp(4), dp(12), 0, dp(4));
        return cb;
    }

    private LinearLayout slider(String label, String key, int min, int max, int def, int shown) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(18), 0, 0);

        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        box.addView(t);

        SeekBar s = new SeekBar(this);
        s.setMin(min);
        s.setMax(max);
        int value = prefs.getInt(key, def);
        s.setProgress(value);
        t.setText(label + ": " + (value + shown));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                t.setText(label + ": " + (v + shown));
                prefs.edit().putInt(key, v).apply();
                Island.refresh();
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });
        box.addView(s);
        return box;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
