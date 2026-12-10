package com.island.app;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Draws a black pill on top of every app, sized like the iPhone 17 Pro
 * Dynamic Island (126 x 37 points), and animates it open for the clock,
 * charging and incoming notifications.
 */
public class IslandService extends Service {

    static final String PREFS = "island";
    static IslandService instance;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private FrameLayout pill;
    private GradientDrawable bg;
    private LinearLayout content;
    private ImageView icon;
    private TextView title, subtitle, right;
    private ValueAnimator anim;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable collapseRun = this::collapse;

    private boolean expanded = false;
    private int batteryPct = -1;
    private boolean charging = false;

    // ---------- lifecycle ----------

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        startForegroundNotif();

        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }

        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        buildIsland();

        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batteryReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(batteryReceiver, f);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (anim != null) anim.cancel();
        try {
            unregisterReceiver(batteryReceiver);
        } catch (Exception ignored) {
        }
        if (pill != null && pill.isAttachedToWindow()) {
            wm.removeView(pill);
        }
        pill = null;
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pill == null) return;
        // Hide in landscape (videos, games), like the real island stays out of the way
        boolean landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        pill.setVisibility(landscape ? View.GONE : View.VISIBLE);
        if (expanded) collapse();
    }

    private void startForegroundNotif() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(
                "island", "Island running", NotificationManager.IMPORTANCE_MIN);
        nm.createNotificationChannel(ch);

        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, "island")
                .setContentTitle("Dynamic Island is on")
                .setContentText("Tap to change size and position")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
    }

    // ---------- building the pill ----------

    private void buildIsland() {
        pill = new FrameLayout(this);
        bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        pill.setBackground(bg);
        pill.setClipToOutline(true);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(16), 0, dp(18), 0);
        content.setAlpha(0f);

        icon = new ImageView(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(40), dp(40));
        ilp.rightMargin = dp(12);
        content.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        title = makeText(15, Color.WHITE, true);
        subtitle = makeText(13, 0xFFAAAAAA, false);
        subtitle.setMaxLines(2);
        texts.addView(title);
        texts.addView(subtitle);
        content.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        right = makeText(15, Color.WHITE, true);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(10);
        content.addView(right, rlp);

        pill.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        lp = new WindowManager.LayoutParams(
                collapsedW(), collapsedH(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        if (Build.VERSION.SDK_INT >= 30) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        applyPosition();
        bg.setCornerRadius(collapsedH() / 2f);
        wm.addView(pill, lp);

        pill.setOnClickListener(v -> {
            if (expanded) collapse();
            else showClock();
        });
        pill.setOnLongClickListener(v -> {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        });
    }

    private TextView makeText(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setSingleLine(false);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    // ---------- settings (size / position) ----------

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private float scale() {
        return prefs().getInt("scale", 100) / 100f;
    }

    /** iPhone 17 Pro island: 126 x 37 points. */
    private int collapsedW() {
        return dp(126 * scale());
    }

    private int collapsedH() {
        return dp(37 * scale());
    }

    private void applyPosition() {
        lp.y = dp(prefs().getInt("top", 11));
        lp.x = dp(prefs().getInt("x", 100) - 100);
    }

    /** Called from the settings screen when a slider moves. */
    static void refresh() {
        IslandService s = instance;
        if (s == null || s.pill == null) return;
        s.applyPosition();
        if (!s.expanded) {
            if (s.anim != null) s.anim.cancel();
            s.setSize(s.collapsedW(), s.collapsedH());
        } else {
            s.wm.updateViewLayout(s.pill, s.lp);
        }
    }

    /** Called by the notification listener. */
    static void notify(Drawable appIcon, CharSequence t, CharSequence text) {
        IslandService s = instance;
        if (s == null) return;
        s.handler.post(() -> {
            if (s.pill != null && s.pill.getVisibility() == View.VISIBLE) {
                s.showNotification(appIcon, t, text);
            }
        });
    }

    // ---------- states ----------

    private int expandedW() {
        int screen = getResources().getDisplayMetrics().widthPixels;
        return Math.min(screen - dp(24), dp(372));
    }

    private void showClock() {
        String time = new SimpleDateFormat("h:mm", Locale.getDefault()).format(new Date());
        String date = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(new Date());
        expandTo(expandedW(), dp(84), () -> {
            icon.setVisibility(View.GONE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
            title.setTextColor(Color.WHITE);
            title.setText(time);
            subtitle.setVisibility(View.VISIBLE);
            subtitle.setText(date);
            right.setTextColor(charging ? 0xFF34C759 : Color.WHITE);
            right.setText(batteryPct >= 0 ? (charging ? "⚡ " : "") + batteryPct + "%" : "");
        }, 5000);
    }

    private void showCharging() {
        expandTo(Math.min(expandedW(), dp(260)), collapsedH(), () -> {
            icon.setVisibility(View.GONE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setTextColor(Color.WHITE);
            title.setText("Charging");
            subtitle.setVisibility(View.GONE);
            right.setTextColor(0xFF34C759);
            right.setText("⚡ " + Math.max(batteryPct, 0) + "%");
        }, 3000);
    }

    private void showNotification(Drawable appIcon, CharSequence t, CharSequence text) {
        expandTo(expandedW(), dp(84), () -> {
            if (appIcon != null) {
                icon.setImageDrawable(appIcon);
                icon.setVisibility(View.VISIBLE);
            } else {
                icon.setVisibility(View.GONE);
            }
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setTextColor(Color.WHITE);
            title.setText(t == null ? "" : t);
            subtitle.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
            subtitle.setText(text == null ? "" : text);
            right.setText("");
        }, 5000);
    }

    private void expandTo(int w, int h, Runnable fill, long autoCollapseMs) {
        expanded = true;
        handler.removeCallbacks(collapseRun);
        content.animate().cancel();
        content.setAlpha(0f);
        fill.run();
        animateSize(w, h);
        content.animate().alpha(1f).setStartDelay(160).setDuration(180).start();
        if (autoCollapseMs > 0) handler.postDelayed(collapseRun, autoCollapseMs);
    }

    private void collapse() {
        expanded = false;
        handler.removeCallbacks(collapseRun);
        content.animate().cancel();
        content.animate().alpha(0f).setStartDelay(0).setDuration(100).start();
        animateSize(collapsedW(), collapsedH());
    }

    // ---------- animation ----------

    private void animateSize(int targetW, int targetH) {
        if (anim != null) anim.cancel();
        final int startW = lp.width;
        final int startH = lp.height;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(420);
        anim.setInterpolator(new OvershootInterpolator(0.9f));
        anim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            setSize(Math.round(startW + (targetW - startW) * f),
                    Math.round(startH + (targetH - startH) * f));
        });
        anim.start();
    }

    private void setSize(int w, int h) {
        if (pill == null) return;
        lp.width = Math.max(w, 1);
        lp.height = Math.max(h, 1);
        bg.setCornerRadius(lp.height / 2f);
        if (pill.isAttachedToWindow()) wm.updateViewLayout(pill, lp);
    }

    // ---------- battery ----------

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String action = i.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) batteryPct = level * 100 / scale;
                int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
            } else if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
                charging = true;
                handler.postDelayed(IslandService.this::showCharging, 400);
            }
        }
    };

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
