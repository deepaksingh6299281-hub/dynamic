package com.island.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The island itself: a black pill sized like the iPhone 17 Pro Dynamic Island
 * (126 x 37 points) with spring animations, a lock-screen padlock, a Face ID
 * style wake animation, an app-switch bounce, clock, charging and notifications.
 *
 * It can be hosted by IslandService (normal overlay) or by IslandAccessibility
 * (accessibility overlay, which also shows on the lock screen).
 */
class Island {

    static final String PREFS = "island";
    static Island current;

    private static final int NORMAL = 0, EXPANDED = 1, LOCKED = 2, FACE = 3;

    /** Gentle spring for opening / closing. */
    private static final TimeInterpolator SOFT = new Spring(9f, 12f);
    /** Jelly spring for bounces and the padlock. */
    private static final TimeInterpolator BOUNCY = new Spring(6.5f, 16f);

    private final Context ctx;
    private final int windowType;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable collapseRun = this::collapse;
    private final Runnable faceTimeout = this::faceToLock;

    private WindowManager.LayoutParams lp;
    private FrameLayout pill;
    private GradientDrawable bg;
    private LinearLayout content;
    private ImageView icon;
    private TextView title, subtitle, right;
    private GlyphView glyph;
    private ValueAnimator shapeAnim, glyphAnim, scanAnim;

    private boolean attached = false;
    private int state = NORMAL;
    private boolean locked = false;
    private float curR = 0f;
    private int batteryPct = -1;
    private boolean charging = false;

    Island(Context ctx, int windowType) {
        this.ctx = ctx;
        this.windowType = windowType;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    // ================= attach / detach =================

    void attach() {
        if (attached) return;
        build();
        try {
            wm.addView(pill, lp);
        } catch (Exception e) {
            return;
        }
        attached = true;
        current = this;

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(rx, f);
        }

        if (isKeyguardLocked()) {
            locked = true;
            goLockedInstant();
        }
        onConfigurationChanged(ctx.getResources().getConfiguration());
    }

    void detach() {
        if (!attached) return;
        attached = false;
        h.removeCallbacksAndMessages(null);
        cancel(shapeAnim);
        cancel(glyphAnim);
        cancel(scanAnim);
        try {
            ctx.unregisterReceiver(rx);
        } catch (Exception ignored) {
        }
        try {
            wm.removeView(pill);
        } catch (Exception ignored) {
        }
        if (current == this) current = null;
    }

    void onConfigurationChanged(Configuration c) {
        if (!attached) return;
        boolean landscape = c.orientation == Configuration.ORIENTATION_LANDSCAPE;
        pill.setVisibility(landscape ? View.GONE : View.VISIBLE);
        if (landscape) {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        wm.updateViewLayout(pill, lp);
        if (landscape && state == EXPANDED) collapse();
    }

    // ================= building =================

    private void build() {
        pill = new FrameLayout(ctx);
        bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        pill.setBackground(bg);
        pill.setClipToOutline(true);

        content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(16), 0, dp(18), 0);
        content.setAlpha(0f);

        icon = new ImageView(ctx);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(40), dp(40));
        ilp.rightMargin = dp(12);
        content.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(ctx);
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

        glyph = new GlyphView(ctx);
        glyph.setAlpha(0f);
        pill.addView(glyph);
        placeGlyph(false);

        lp = new WindowManager.LayoutParams(
                cw(), ch(), windowType,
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
        setShape(cw(), ch(), ch() / 2f);

        pill.setOnClickListener(v -> {
            if (state == EXPANDED) collapse();
            else if (state == NORMAL || state == LOCKED) showClock();
        });
        pill.setOnLongClickListener(v -> {
            Intent i = new Intent(ctx, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                ctx.startActivity(i);
            } catch (Exception ignored) {
            }
            return true;
        });
    }

    private TextView makeText(float sp, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** Big and centred for Face ID, small on the left for the padlock. */
    private void placeGlyph(boolean center) {
        FrameLayout.LayoutParams g;
        if (center) {
            g = new FrameLayout.LayoutParams(dp(62), dp(62), Gravity.CENTER);
        } else {
            g = new FrameLayout.LayoutParams(dp(17), dp(17),
                    Gravity.START | Gravity.CENTER_VERTICAL);
            g.leftMargin = dp(13);
        }
        glyph.setLayoutParams(g);
    }

    // ================= settings =================

    private SharedPreferences prefs() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private float scale() {
        return prefs().getInt("scale", 100) / 100f;
    }

    /** iPhone 17 Pro island: 126 x 37 points. */
    private int cw() {
        return dp(126 * scale());
    }

    private int ch() {
        return dp(37 * scale());
    }

    private int lockW() {
        return cw() + dp(28);
    }

    private void applyPosition() {
        lp.y = dp(prefs().getInt("top", 11));
        lp.x = dp(prefs().getInt("x", 100) - 100);
    }

    /** Called from the settings screen when a slider moves. */
    static void refresh() {
        Island i = current;
        if (i == null || !i.attached) return;
        i.applyPosition();
        if (i.state == NORMAL) {
            cancel(i.shapeAnim);
            i.setShape(i.cw(), i.ch(), i.ch() / 2f);
        } else if (i.state == LOCKED) {
            cancel(i.shapeAnim);
            i.setShape(i.lockW(), i.ch(), i.ch() / 2f);
        } else {
            i.wm.updateViewLayout(i.pill, i.lp);
        }
    }

    /** Called by the notification listener. */
    static void notifyPosted(Drawable appIcon, CharSequence t, CharSequence text) {
        Island i = current;
        if (i == null) return;
        i.h.post(() -> {
            if (i.attached && i.pill.getVisibility() == View.VISIBLE) {
                i.showNotification(appIcon, t, text);
            }
        });
    }

    // ================= app switch bounce =================

    void bounce(boolean home) {
        if (!attached || state != NORMAL || pill.getVisibility() != View.VISIBLE) return;
        if (!prefs().getBoolean("bounce", true)) return;
        final int w0 = cw(), h0 = ch();
        float kx = home ? 1.30f : 1.15f;
        float ky = home ? 1.14f : 1.07f;
        int bw = Math.round(w0 * kx), bh = Math.round(h0 * ky);
        animateShape(bw, bh, bh / 2f, 130, new DecelerateInterpolator(), () -> {
            if (state == NORMAL) animateShape(w0, h0, h0 / 2f, 750, BOUNCY, null);
        });
    }

    // ================= lock screen =================

    private boolean isKeyguardLocked() {
        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isKeyguardLocked();
    }

    private void onScreenOff() {
        locked = true;
        h.removeCallbacksAndMessages(null);
        cancel(scanAnim);
        goLockedInstant();
    }

    private void onScreenOn() {
        if (!isKeyguardLocked()) {
            if (locked) onUnlocked();
            return;
        }
        locked = true;
        if (prefs().getBoolean("faceid", true)) startFace();
        else goLockedInstant();
    }

    /** Padlock pill, no animation (screen is off). */
    private void goLockedInstant() {
        state = LOCKED;
        cancel(shapeAnim);
        cancel(glyphAnim);
        content.animate().cancel();
        content.setAlpha(0f);
        glyph.animate().cancel();
        glyph.mode = GlyphView.LOCK;
        glyph.open = 0f;
        glyph.success = 0f;
        placeGlyph(false);
        glyph.setAlpha(1f);
        glyph.invalidate();
        setShape(lockW(), ch(), ch() / 2f);
    }

    /** Island grows into a rounded square with a scanning Face ID glyph. */
    private void startFace() {
        state = FACE;
        h.removeCallbacks(collapseRun);
        h.removeCallbacks(faceTimeout);
        content.animate().cancel();
        content.setAlpha(0f);
        glyph.animate().cancel();
        cancel(glyphAnim);
        glyph.mode = GlyphView.FACE;
        glyph.success = 0f;
        glyph.open = 0f;
        placeGlyph(true);
        glyph.setAlpha(0f);
        glyph.invalidate();

        int s = dp(116);
        animateShape(s, s, dp(40), 650, SOFT, null);
        glyph.animate().alpha(1f).setStartDelay(140).setDuration(220).start();

        cancel(scanAnim);
        scanAnim = ValueAnimator.ofFloat(0f, 1f);
        scanAnim.setDuration(1100);
        scanAnim.setRepeatCount(ValueAnimator.INFINITE);
        scanAnim.setInterpolator(new LinearInterpolator());
        scanAnim.addUpdateListener(a -> {
            glyph.scan = (float) a.getAnimatedValue();
            glyph.invalidate();
        });
        scanAnim.start();

        h.postDelayed(faceTimeout, 2000);
    }

    /** No unlock happened: shrink back to the padlock pill. */
    private void faceToLock() {
        if (state != FACE) return;
        cancel(scanAnim);
        state = LOCKED;
        glyph.animate().cancel();
        glyph.animate().alpha(0f).setStartDelay(0).setDuration(120).withEndAction(() -> {
            if (state != LOCKED) return;
            glyph.mode = GlyphView.LOCK;
            glyph.open = 0f;
            placeGlyph(false);
            glyph.invalidate();
            glyph.animate().alpha(1f).setStartDelay(0).setDuration(200).start();
        }).start();
        animateShape(lockW(), ch(), ch() / 2f, 650, SOFT, null);
    }

    private void onUnlocked() {
        if (!locked) return;
        locked = false;
        h.removeCallbacks(faceTimeout);
        if (state == FACE) {
            // Face glyph turns into a tick, then the island shrinks away
            cancel(scanAnim);
            glyph.scan = 0f;
            animateGlyph(v -> glyph.success = v, 0f, 1f, 320, new DecelerateInterpolator());
            h.postDelayed(this::unlockFinish, 700);
        } else if (state == LOCKED) {
            // Padlock shackle springs open with a little pop
            animateGlyph(v -> glyph.open = v, 0f, 1f, 500, BOUNCY);
            animateShape(lockW() + dp(12), ch(), ch() / 2f, 350, BOUNCY, null);
            h.postDelayed(this::unlockFinish, 600);
        }
        // If expanded (clock / notification), it simply collapses to normal later.
    }

    private void unlockFinish() {
        if (locked) return;
        state = NORMAL;
        glyph.animate().cancel();
        glyph.animate().alpha(0f).setStartDelay(0).setDuration(160).start();
        animateShape(cw(), ch(), ch() / 2f, 700, SOFT, null);
    }

    // ================= expanded states =================

    private int expandedW() {
        int screen = ctx.getResources().getDisplayMetrics().widthPixels;
        return Math.min(screen - dp(24), dp(372));
    }

    private void showClock() {
        Date now = new Date();
        String time = new SimpleDateFormat("h:mm", Locale.getDefault()).format(now);
        String date = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now);
        expandTo(expandedW(), dp(84), () -> {
            icon.setVisibility(View.GONE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
            title.setText(time);
            subtitle.setVisibility(View.VISIBLE);
            subtitle.setText(date);
            right.setTextColor(charging ? 0xFF34C759 : Color.WHITE);
            right.setText(batteryPct >= 0 ? (charging ? "⚡ " : "") + batteryPct + "%" : "");
        }, 5000);
    }

    private void showCharging() {
        expandTo(Math.min(expandedW(), dp(260)), ch(), () -> {
            icon.setVisibility(View.GONE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setText("Charging");
            subtitle.setVisibility(View.GONE);
            right.setTextColor(0xFF34C759);
            right.setText("⚡ " + Math.max(batteryPct, 0) + "%");
        }, 3000);
    }

    private void showNotification(Drawable appIcon, CharSequence t, CharSequence text) {
        // On the lock screen only show the app and title, not the message itself
        final CharSequence body = locked ? null : text;
        expandTo(expandedW(), dp(84), () -> {
            if (appIcon != null) {
                icon.setImageDrawable(appIcon);
                icon.setVisibility(View.VISIBLE);
            } else {
                icon.setVisibility(View.GONE);
            }
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setText(t == null ? "" : t);
            subtitle.setVisibility(TextUtils.isEmpty(body) ? View.GONE : View.VISIBLE);
            subtitle.setText(body == null ? "" : body);
            right.setText("");
        }, 5000);
    }

    private void expandTo(int w, int hh, Runnable fill, long autoCollapseMs) {
        if (!attached || state == FACE) return;
        state = EXPANDED;
        h.removeCallbacks(collapseRun);
        glyph.animate().cancel();
        glyph.setAlpha(0f);
        content.animate().cancel();
        content.setAlpha(0f);
        title.setTextColor(Color.WHITE);
        fill.run();
        animateShape(w, hh, Math.min(hh / 2f, dp(42)), 650, SOFT, null);
        content.animate().alpha(1f).setStartDelay(170).setDuration(200).start();
        if (autoCollapseMs > 0) h.postDelayed(collapseRun, autoCollapseMs);
    }

    private void collapse() {
        if (!attached) return;
        h.removeCallbacks(collapseRun);
        content.animate().cancel();
        content.animate().alpha(0f).setStartDelay(0).setDuration(110).start();
        if (locked) {
            state = LOCKED;
            glyph.mode = GlyphView.LOCK;
            glyph.open = 0f;
            placeGlyph(false);
            glyph.invalidate();
            glyph.animate().cancel();
            glyph.animate().alpha(1f).setStartDelay(180).setDuration(200).start();
            animateShape(lockW(), ch(), ch() / 2f, 650, SOFT, null);
        } else {
            state = NORMAL;
            animateShape(cw(), ch(), ch() / 2f, 650, SOFT, null);
        }
    }

    // ================= animation helpers =================

    private void animateShape(int tw, int th, float tr, long dur,
                              TimeInterpolator interp, Runnable end) {
        cancel(shapeAnim);
        final int sw = lp.width, sh = lp.height;
        final float sr = curR;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(dur);
        a.setInterpolator(interp);
        a.addUpdateListener(v -> {
            float f = (float) v.getAnimatedValue();
            setShape(Math.round(sw + (tw - sw) * f),
                    Math.round(sh + (th - sh) * f),
                    sr + (tr - sr) * f);
        });
        a.addListener(new AnimatorListenerAdapter() {
            boolean canceled = false;

            @Override
            public void onAnimationCancel(Animator animation) {
                canceled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (canceled) return;
                setShape(tw, th, tr);
                if (end != null) end.run();
            }
        });
        shapeAnim = a;
        a.start();
    }

    private interface FloatSetter {
        void set(float v);
    }

    private void animateGlyph(FloatSetter s, float from, float to, long dur,
                              TimeInterpolator interp) {
        cancel(glyphAnim);
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        a.setDuration(dur);
        a.setInterpolator(interp);
        a.addUpdateListener(v -> {
            s.set((float) v.getAnimatedValue());
            glyph.invalidate();
        });
        glyphAnim = a;
        a.start();
    }

    private void setShape(int w, int hh, float r) {
        lp.width = Math.max(w, 1);
        lp.height = Math.max(hh, 1);
        curR = Math.max(0f, Math.min(r, Math.min(lp.width, lp.height) / 2f));
        bg.setCornerRadius(curR);
        pill.invalidateOutline();
        if (attached) {
            try {
                wm.updateViewLayout(pill, lp);
            } catch (Exception ignored) {
            }
        }
    }

    private static void cancel(ValueAnimator a) {
        if (a != null) a.cancel();
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    /** Damped spring: overshoots a little and settles, like iOS. */
    private static class Spring implements TimeInterpolator {
        private final float damping, frequency;

        Spring(float damping, float frequency) {
            this.damping = damping;
            this.frequency = frequency;
        }

        @Override
        public float getInterpolation(float t) {
            return (float) (1.0 - Math.exp(-damping * t) * Math.cos(frequency * t));
        }
    }

    // ================= system events =================

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (a == null) return;
            switch (a) {
                case Intent.ACTION_BATTERY_CHANGED: {
                    int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    if (level >= 0 && scale > 0) batteryPct = level * 100 / scale;
                    int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                            || status == BatteryManager.BATTERY_STATUS_FULL;
                    break;
                }
                case Intent.ACTION_POWER_CONNECTED:
                    charging = true;
                    h.postDelayed(Island.this::showCharging, 400);
                    break;
                case Intent.ACTION_SCREEN_OFF:
                    onScreenOff();
                    break;
                case Intent.ACTION_SCREEN_ON:
                    onScreenOn();
                    break;
                case Intent.ACTION_USER_PRESENT:
                    onUnlocked();
                    break;
                default:
                    break;
            }
        }
    };
}
