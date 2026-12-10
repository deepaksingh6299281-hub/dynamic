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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Setup screen: permissions, start/stop, and sliders to line the island up with your camera. */
public class MainActivity extends Activity {

    private SharedPreferences prefs;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(IslandService.PREFS, MODE_PRIVATE);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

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
        col.addView(button("2. Allow notification access (optional)", () ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        col.addView(button("Start island", this::startIsland));
        col.addView(button("Stop island", () -> {
            prefs.edit().putBoolean("on", false).apply();
            stopService(new Intent(this, IslandService.class));
            updateStatus();
        }));

        col.addView(slider("Distance from top (dp)", "top", 0, 80, 11, 0));
        col.addView(slider("Move left / right (dp)", "x", 0, 200, 100, -100));
        col.addView(slider("Size (%)", "scale", 60, 150, 100, 0));

        TextView tips = new TextView(this);
        tips.setText("\nTips\n• Tap the island to see the time and battery.\n"
                + "• Long-press it to open this screen.\n"
                + "• Plug in your charger to see the charging animation.\n"
                + "• With notification access, new messages pop out of the island.\n"
                + "• Use the sliders to place it over your front camera.\n"
                + "• If it disappears after a while, turn off battery optimisation for this app.");
        tips.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        col.addView(tips);

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.getBoolean("on", false) && Settings.canDrawOverlays(this)
                && IslandService.instance == null) {
            startForegroundService(new Intent(this, IslandService.class));
        }
        updateStatus();
    }

    private void startIsland() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "First allow \"Display over other apps\"", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        prefs.edit().putBoolean("on", true).apply();
        startForegroundService(new Intent(this, IslandService.class));
        status.postDelayed(this::updateStatus, 300);
    }

    private void updateStatus() {
        boolean overlay = Settings.canDrawOverlays(this);
        String listeners = Settings.Secure.getString(getContentResolver(),
                "enabled_notification_listeners");
        boolean notif = listeners != null && listeners.contains(getPackageName());
        status.setText("Overlay permission: " + (overlay ? "✅" : "❌")
                + "\nNotification access: " + (notif ? "✅" : "— (optional)")
                + "\nIsland: " + (IslandService.instance != null ? "running" : "off"));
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
                IslandService.refresh();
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
