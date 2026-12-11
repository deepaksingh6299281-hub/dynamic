package com.island.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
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
import java.util.List;
import java.util.Locale;

/**
 * The island: a black pill sized like the iPhone 17 Pro Dynamic Island
 * (126 x 37 points) with spring animations, lock screen padlock, Face ID
 * wake animation, app-switch bounce, music player, flashlight, charging,
 * Bluetooth, hotspot, clock and notifications.
 */
class Island {

    static final String PREFS = "island";
    static Island current;

    private static final int NORMAL = 0, EXPANDED = 1, LOCKED = 2, FACE = 3, MUSIC = 4;
    private static final int C_NONE = 0, C_MUSIC = 1, C_TORCH = 2, C_HOTSPOT = 3;

    private static final int GREEN = 0xFF30D158;
    private static final int YELLOW = 0xFFFFD60A;
    private static final int BLUE = 0xFF0A84FF;
    private static final int GRAY = 0xFF8E8E93;

    /** Open / close: smooth with a tiny settle. */
    private static final TimeInterpolator SOFT = new Spring(11f, 11f);
    /** Bounce back: one small bounce, then still. */
    private static final TimeInterpolator ONCE = new Spring(7.5f, 11f);

    private final Context ctx;
    private final int windowType;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable collapseRun = this::collapse;
    private final Runnable faceTimeout = this::faceToLock;

    private WindowManager.LayoutParams lp;
    private FrameLayout pill;
    private GradientDrawable bg;

    // Expanded text row (clock, notifications, alerts)
    private LinearLayout content;
    private FrameLayout iconBox;
    private ImageView icon;
    private GlyphView iconGlyph;
    private TextView title, subtitle, right;
    private GlyphView torchBtn;
    private GradientDrawable torchBg;

    // Expanded music player
    private LinearLayout musicPanel;
    private ImageView mArt;
    private TextView mTitle, mArtist;
    private EqView mEq;
    private GlyphView mPlay;

    // Small idle extras (music art + bars, flashlight, hotspot)
    private FrameLayout leftAcc;
    private ImageView accArt;
    private GlyphView accGlyph;
    private EqView accEq;

    // Lock screen
    private GlyphView glyph;
    private View faceDot;

    private ValueAnimator shapeAnim, glyphAnim, scanAnim;

    private boolean attached = false;
    private int state = NORMAL;
    private boolean locked = false;
    private float curR = 0f;
    private int batteryPct = -1;
    private boolean charging = false;

    // Music
    private MediaSessionManager msm;
    private MediaController controller;
    private boolean musicListening = false;
    private boolean musicPlaying = false;
    private int artColor = Color.WHITE;

    // Flashlight
    private CameraManager cam;
    private String torchId;
    private boolean torchOn = false;

    // Hotspot / Bluetooth
    private boolean hotspotOn = false;
    private String lastBtAddress;
    private long lastBtTime;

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
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED");
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(rx, f);
        }

        startTorchWatch();
        startMusic();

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
        accEq.setRunning(false);
        mEq.setRunning(false);
        try {
            ctx.unregisterReceiver(rx);
        } catch (Exception ignored) {
        }
        try {
            if (cam != null) cam.unregisterTorchCallback(torchCb);
        } catch (Exception ignored) {
        }
        try {
            if (msm != null) msm.removeOnActiveSessionsChangedListener(sessionsListener);
        } catch (Exception ignored) {
        }
        if (controller != null) {
            try {
                controller.unregisterCallback(controllerCb);
            } catch (Exception ignored) {
            }
            controller = null;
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
        if (landscape && (state == EXPANDED || state == MUSIC)) collapse();
    }

    // ================= building =================

    private void build() {
        pill = new FrameLayout(ctx);
        bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        pill.setBackground(bg);
        pill.setClipToOutline(true);

        buildContentRow();
        buildMusicPanel();
        buildAccessories();

        glyph = new GlyphView(ctx);
        glyph.setAlpha(0f);
        pill.addView(glyph);
        placeGlyph(false);

        faceDot = new View(ctx);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(GREEN);
        faceDot.setBackground(dot);
        faceDot.setAlpha(0f);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(8), dp(8),
                Gravity.TOP | Gravity.END);
        dlp.topMargin = dp(15);
        dlp.rightMargin = dp(15);
        pill.addView(faceDot, dlp);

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
            if (state == EXPANDED || state == MUSIC) collapse();
            else if (state == NORMAL) {
                if (compactKind() == C_MUSIC) showMusic();
                else showClock();
            } else if (state == LOCKED) showClock();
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

    private void buildContentRow() {
        content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(16), 0, dp(14), 0);
        content.setAlpha(0f);
        content.setVisibility(View.INVISIBLE);

        iconBox = new FrameLayout(ctx);
        icon = new ImageView(ctx);
        iconGlyph = new GlyphView(ctx);
        iconBox.addView(icon, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        iconBox.addView(iconGlyph, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        content.addView(iconBox, new LinearLayout.LayoutParams(dp(40), dp(40)));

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

        // Flashlight button (shown in the clock view)
        torchBtn = new GlyphView(ctx);
        torchBtn.setPadding(dp(9), dp(9), dp(9), dp(9));
        torchBg = new GradientDrawable();
        torchBg.setShape(GradientDrawable.OVAL);
        torchBtn.setBackground(torchBg);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(40), dp(40));
        tlp.leftMargin = dp(12);
        content.addView(torchBtn, tlp);
        torchBtn.setVisibility(View.GONE);
        torchBtn.setOnClickListener(v -> {
            toggleTorch();
            restartCollapse(5000);
        });
        updateTorchBtn();

        pill.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void buildMusicPanel() {
        musicPanel = new LinearLayout(ctx);
        musicPanel.setOrientation(LinearLayout.VERTICAL);
        musicPanel.setPadding(dp(18), dp(16), dp(18), dp(12));
        musicPanel.setAlpha(0f);
        musicPanel.setVisibility(View.INVISIBLE);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        mArt = new ImageView(ctx);
        mArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setColor(0xFF2C2C2E);
        artBg.setCornerRadius(dp(12));
        mArt.setBackground(artBg);
        mArt.setClipToOutline(true);
        top.addView(mArt, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(8), 0);
        mTitle = makeText(15, Color.WHITE, true);
        mArtist = makeText(13, 0xFFAAAAAA, false);
        texts.addView(mTitle);
        texts.addView(mArtist);
        top.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        mEq = new EqView(ctx);
        top.addView(mEq, new LinearLayout.LayoutParams(dp(24), dp(20)));
        musicPanel.addView(top);

        LinearLayout controls = new LinearLayout(ctx);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(10);

        GlyphView prev = controlButton(GlyphView.PREV, 44);
        mPlay = controlButton(GlyphView.PLAY, 52);
        GlyphView next = controlButton(GlyphView.NEXT, 44);
        controls.addView(prev);
        controls.addView(space(30));
        controls.addView(mPlay);
        controls.addView(space(30));
        controls.addView(next);
        musicPanel.addView(controls, clp);

        prev.setOnClickListener(v -> {
            if (controller != null) controller.getTransportControls().skipToPrevious();
            restartCollapse(6000);
        });
        mPlay.setOnClickListener(v -> {
            if (controller != null) {
                if (musicPlaying) controller.getTransportControls().pause();
                else controller.getTransportControls().play();
            }
            restartCollapse(6000);
        });
        next.setOnClickListener(v -> {
            if (controller != null) controller.getTransportControls().skipToNext();
            restartCollapse(6000);
        });

        pill.addView(musicPanel, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private GlyphView controlButton(int mode, int sizeDp) {
        GlyphView g = new GlyphView(ctx);
        g.set(mode, Color.WHITE);
        int pad = dp(sizeDp * 0.22f);
        g.setPadding(pad, pad, pad, pad);
        g.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return g;
    }

    private View space(int widthDp) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(widthDp), 1));
        return v;
    }

    private void buildAccessories() {
        int size = Math.max(dp(16), ch() - dp(12));
        leftAcc = new FrameLayout(ctx);
        leftAcc.setAlpha(0f);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(size, size,
                Gravity.START | Gravity.CENTER_VERTICAL);
        llp.leftMargin = dp(7);
        pill.addView(leftAcc, llp);

        accArt = new ImageView(ctx);
        accArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setColor(0xFF2C2C2E);
        artBg.setCornerRadius(dp(7));
        accArt.setBackground(artBg);
        accArt.setClipToOutline(true);
        leftAcc.addView(accArt, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        accGlyph = new GlyphView(ctx);
        accGlyph.setPadding(dp(3), dp(3), dp(3), dp(3));
        leftAcc.addView(accGlyph, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        accEq = new EqView(ctx);
        accEq.setAlpha(0f);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(dp(18), dp(14),
                Gravity.END | Gravity.CENTER_VERTICAL);
        elp.rightMargin = dp(14);
        pill.addView(accEq, elp);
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
            g = new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER);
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

    static void refresh() {
        Island i = current;
        if (i == null || !i.attached) return;
        i.applyPosition();
        if (i.state == NORMAL) {
            cancel(i.shapeAnim);
            i.setShape(i.idleW(), i.ch(), i.ch() / 2f);
        } else if (i.state == LOCKED) {
            cancel(i.shapeAnim);
            i.setShape(i.lockW(), i.ch(), i.ch() / 2f);
        } else {
            i.wm.updateViewLayout(i.pill, i.lp);
        }
    }

    static void notifyPosted(Drawable appIcon, CharSequence t, CharSequence text) {
        Island i = current;
        if (i == null) return;
        i.h.post(() -> {
            if (i.attached && i.pill.getVisibility() == View.VISIBLE) {
                i.showNotification(appIcon, t, text);
            }
        });
    }

    /** Notification access was just granted: start watching music. */
    static void listenerReady() {
        Island i = current;
        if (i != null) i.h.post(i::startMusic);
    }

    // ================= idle (small) island =================

    private int compactKind() {
        if (locked) return C_NONE;
        if (musicPlaying) return C_MUSIC;
        if (torchOn) return C_TORCH;
        if (hotspotOn) return C_HOTSPOT;
        return C_NONE;
    }

    private int idleW() {
        int k = compactKind();
        if (k == C_MUSIC) return cw() + dp(84);
        if (k == C_TORCH || k == C_HOTSPOT) return cw() + dp(44);
        return cw();
    }

    /** Shrink to the small island, with music / flashlight / hotspot extras. */
    private void goIdle() {
        state = NORMAL;
        int k = compactKind();
        accArt.setVisibility(k == C_MUSIC ? View.VISIBLE : View.GONE);
        accGlyph.setVisibility(k == C_TORCH || k == C_HOTSPOT ? View.VISIBLE : View.GONE);
        if (k == C_TORCH) accGlyph.set(GlyphView.TORCH, YELLOW);
        if (k == C_HOTSPOT) accGlyph.set(GlyphView.HOTSPOT, GREEN);
        accEq.setColor(artColor);
        accEq.setRunning(k == C_MUSIC);

        leftAcc.animate().cancel();
        accEq.animate().cancel();
        float a = k == C_NONE ? 0f : 1f;
        leftAcc.animate().alpha(a).setStartDelay(a > 0 ? 200 : 0).setDuration(200).start();
        accEq.animate().alpha(k == C_MUSIC ? 1f : 0f)
                .setStartDelay(k == C_MUSIC ? 200 : 0).setDuration(200).start();

        animateShape(idleW(), ch(), ch() / 2f, 650, SOFT, null);
    }

    private void hideAccessories() {
        leftAcc.animate().cancel();
        accEq.animate().cancel();
        leftAcc.animate().alpha(0f).setStartDelay(0).setDuration(90).start();
        accEq.animate().alpha(0f).setStartDelay(0).setDuration(90).start();
        accEq.setRunning(false);
    }

    // ================= app switch bounce =================

    void bounce(boolean home) {
        if (!attached || state != NORMAL || pill.getVisibility() != View.VISIBLE) return;
        if (!prefs().getBoolean("bounce", true)) return;
        final int w0 = idleW(), h0 = ch();
        float kx = home ? 1.16f : 1.07f;
        float ky = home ? 1.08f : 1.04f;
        int bw = Math.round(w0 * kx), bh = Math.round(h0 * ky);
        animateShape(bw, bh, bh / 2f, 140, new DecelerateInterpolator(), () -> {
            if (state == NORMAL) animateShape(idleW(), ch(), ch() / 2f, 650, ONCE, null);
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

    private void hideExpandedInstant() {
        content.animate().cancel();
        content.setAlpha(0f);
        content.setVisibility(View.INVISIBLE);
        musicPanel.animate().cancel();
        musicPanel.setAlpha(0f);
        musicPanel.setVisibility(View.INVISIBLE);
        mEq.setRunning(false);
        leftAcc.animate().cancel();
        leftAcc.setAlpha(0f);
        accEq.animate().cancel();
        accEq.setAlpha(0f);
        accEq.setRunning(false);
    }

    private void goLockedInstant() {
        state = LOCKED;
        cancel(shapeAnim);
        cancel(glyphAnim);
        hideExpandedInstant();
        faceDot.animate().cancel();
        faceDot.setAlpha(0f);
        glyph.animate().cancel();
        glyph.set(GlyphView.LOCK, Color.WHITE);
        glyph.open = 0f;
        glyph.success = 0f;
        placeGlyph(false);
        glyph.setAlpha(1f);
        setShape(lockW(), ch(), ch() / 2f);
    }

    /** Island grows into a rounded square with a scanning Face ID face. */
    private void startFace() {
        state = FACE;
        h.removeCallbacks(collapseRun);
        h.removeCallbacks(faceTimeout);
        hideExpandedInstant();
        glyph.animate().cancel();
        cancel(glyphAnim);
        glyph.set(GlyphView.FACE, Color.WHITE);
        glyph.success = 0f;
        glyph.open = 0f;
        placeGlyph(true);
        glyph.setAlpha(0f);

        int s = dp(116);
        animateShape(s, s, dp(40), 650, SOFT, null);
        glyph.animate().alpha(1f).setStartDelay(140).setDuration(220).start();

        cancel(scanAnim);
        scanAnim = ValueAnimator.ofFloat(0f, 1f);
        scanAnim.setDuration(1200);
        scanAnim.setRepeatCount(ValueAnimator.INFINITE);
        scanAnim.setInterpolator(new LinearInterpolator());
        scanAnim.addUpdateListener(a -> {
            float v = (float) a.getAnimatedValue();
            glyph.scan = v;
            glyph.invalidate();
            // Green light pulses while Face ID is "running"
            if (state == FACE) {
                faceDot.setAlpha(0.45f + 0.55f * (float) Math.abs(Math.sin(v * Math.PI * 2)));
            }
        });
        scanAnim.start();

        h.postDelayed(faceTimeout, 2000);
    }

    private void faceToLock() {
        if (state != FACE) return;
        cancel(scanAnim);
        state = LOCKED;
        faceDot.animate().cancel();
        faceDot.animate().alpha(0f).setStartDelay(0).setDuration(120).start();
        glyph.animate().cancel();
        glyph.animate().alpha(0f).setStartDelay(0).setDuration(120).withEndAction(() -> {
            if (state != LOCKED) return;
            glyph.set(GlyphView.LOCK, Color.WHITE);
            glyph.open = 0f;
            placeGlyph(false);
            glyph.animate().alpha(1f).setStartDelay(0).setDuration(200).start();
        }).start();
        animateShape(lockW(), ch(), ch() / 2f, 650, SOFT, null);
    }

    private void onUnlocked() {
        if (!locked) return;
        locked = false;
        h.removeCallbacks(faceTimeout);
        if (state == FACE) {
            cancel(scanAnim);
            glyph.scan = 0f;
            faceDot.animate().cancel();
            faceDot.setAlpha(1f);
            animateGlyph(v -> glyph.success = v, 0f, 1f, 320, new DecelerateInterpolator());
            h.postDelayed(this::unlockFinish, 700);
        } else if (state == LOCKED) {
            animateGlyph(v -> glyph.open = v, 0f, 1f, 450, ONCE);
            animateShape(lockW() + dp(10), ch(), ch() / 2f, 320, ONCE, null);
            h.postDelayed(this::unlockFinish, 600);
        }
    }

    private void unlockFinish() {
        if (locked) return;
        glyph.animate().cancel();
        glyph.animate().alpha(0f).setStartDelay(0).setDuration(160).start();
        faceDot.animate().cancel();
        faceDot.animate().alpha(0f).setStartDelay(0).setDuration(160).start();
        goIdle();
    }

    // ================= expanded states =================

    private int expandedW() {
        int screen = ctx.getResources().getDisplayMetrics().widthPixels;
        return Math.min(screen - dp(24), dp(372));
    }

    private void setIcon(Drawable d, int glyphMode, int glyphColor, float level, int sizeDp) {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) iconBox.getLayoutParams();
        p.width = dp(sizeDp);
        p.height = dp(sizeDp);
        p.rightMargin = dp(sizeDp > 30 ? 12 : 10);
        iconBox.setLayoutParams(p);
        if (d == null && glyphMode == GlyphView.NONE) {
            iconBox.setVisibility(View.GONE);
            return;
        }
        iconBox.setVisibility(View.VISIBLE);
        icon.setVisibility(d != null ? View.VISIBLE : View.GONE);
        if (d != null) icon.setImageDrawable(d);
        iconGlyph.setVisibility(d == null ? View.VISIBLE : View.GONE);
        iconGlyph.level = level;
        iconGlyph.set(glyphMode, glyphColor);
    }

    private void showClock() {
        Date now = new Date();
        String time = new SimpleDateFormat("h:mm", Locale.getDefault()).format(now);
        String date = new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now);
        expandTo(expandedW(), dp(84), () -> {
            setIcon(null, GlyphView.NONE, 0, 0, 40);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
            title.setText(time);
            subtitle.setVisibility(View.VISIBLE);
            subtitle.setText(date);
            right.setTextColor(charging ? GREEN : Color.WHITE);
            right.setText(batteryPct >= 0 ? (charging ? "⚡ " : "") + batteryPct + "%" : "");
            torchBtn.setVisibility(torchId != null ? View.VISIBLE : View.GONE);
            updateTorchBtn();
        }, 5000);
    }

    /** Short wide pill like iPhone alerts: icon left, text, status right. */
    private void showAlert(int glyphMode, int glyphColor, float level, String text,
                           String status, int statusColor, long ms) {
        expandTo(Math.min(expandedW(), dp(310)), ch(), () -> {
            setIcon(null, glyphMode, glyphColor, level, 22);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            title.setText(text);
            subtitle.setVisibility(View.GONE);
            right.setTextColor(statusColor);
            right.setText(status);
        }, ms);
    }

    private void showCharging() {
        int pct = Math.max(batteryPct, 0);
        showAlert(GlyphView.BATTERY, GREEN, pct / 100f, "Charging", pct + "%", GREEN, 3000);
    }

    private void showNotification(Drawable appIcon, CharSequence t, CharSequence text) {
        final CharSequence body = locked ? null : text;
        expandTo(expandedW(), dp(84), () -> {
            setIcon(appIcon, GlyphView.NONE, 0, 0, 40);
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
        faceDot.setAlpha(0f);
        hideAccessories();
        musicPanel.animate().cancel();
        musicPanel.setAlpha(0f);
        musicPanel.setVisibility(View.INVISIBLE);
        mEq.setRunning(false);

        content.animate().cancel();
        content.setAlpha(0f);
        content.setVisibility(View.VISIBLE);
        torchBtn.setVisibility(View.GONE);
        title.setTextColor(Color.WHITE);
        fill.run();
        animateShape(w, hh, Math.min(hh / 2f, dp(42)), 650, SOFT, null);
        content.animate().alpha(1f).setStartDelay(170).setDuration(200).start();
        if (autoCollapseMs > 0) h.postDelayed(collapseRun, autoCollapseMs);
    }

    private void showMusic() {
        if (!attached || controller == null || state == FACE) {
            showClock();
            return;
        }
        state = MUSIC;
        h.removeCallbacks(collapseRun);
        hideAccessories();
        content.animate().cancel();
        content.setAlpha(0f);
        content.setVisibility(View.INVISIBLE);
        fillMusicPanel();
        musicPanel.animate().cancel();
        musicPanel.setAlpha(0f);
        musicPanel.setVisibility(View.VISIBLE);
        animateShape(expandedW(), dp(150), dp(44), 650, SOFT, null);
        musicPanel.animate().alpha(1f).setStartDelay(170).setDuration(220).start();
        h.postDelayed(collapseRun, 6000);
    }

    private void restartCollapse(long ms) {
        h.removeCallbacks(collapseRun);
        h.postDelayed(collapseRun, ms);
    }

    private void collapse() {
        if (!attached) return;
        h.removeCallbacks(collapseRun);
        content.animate().cancel();
        content.animate().alpha(0f).setStartDelay(0).setDuration(110).withEndAction(() -> {
            if (state != EXPANDED) content.setVisibility(View.INVISIBLE);
        }).start();
        musicPanel.animate().cancel();
        musicPanel.animate().alpha(0f).setStartDelay(0).setDuration(110).withEndAction(() -> {
            if (state != MUSIC) {
                musicPanel.setVisibility(View.INVISIBLE);
                mEq.setRunning(false);
            }
        }).start();
        if (locked) {
            state = LOCKED;
            glyph.set(GlyphView.LOCK, Color.WHITE);
            glyph.open = 0f;
            placeGlyph(false);
            glyph.animate().cancel();
            glyph.animate().alpha(1f).setStartDelay(180).setDuration(200).start();
            animateShape(lockW(), ch(), ch() / 2f, 650, SOFT, null);
        } else {
            goIdle();
        }
    }

    // ================= music =================

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            this::pickController;

    private void startMusic() {
        if (!attached || musicListening) return;
        try {
            msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName cn = new ComponentName(ctx, NotifListener.class);
            msm.addOnActiveSessionsChangedListener(sessionsListener, cn, h);
            musicListening = true;
            pickController(msm.getActiveSessions(cn));
        } catch (Exception e) {
            // No notification access yet: music will start once it is granted.
        }
    }

    private void pickController(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController m : list) {
                PlaybackState ps = m.getPlaybackState();
                if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) {
                    best = m;
                    break;
                }
            }
            if (best == null && !list.isEmpty()) best = list.get(0);
        }
        if (controller != null) {
            try {
                controller.unregisterCallback(controllerCb);
            } catch (Exception ignored) {
            }
        }
        controller = best;
        if (controller != null) controller.registerCallback(controllerCb, h);
        updateMusic();
    }

    private final MediaController.Callback controllerCb = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            updateMusic();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            updateMusic();
        }

        @Override
        public void onSessionDestroyed() {
            controller = null;
            updateMusic();
        }
    };

    private void updateMusic() {
        if (!attached) return;
        boolean wasPlaying = musicPlaying;
        PlaybackState ps = controller != null ? controller.getPlaybackState() : null;
        musicPlaying = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;

        Bitmap art = null;
        MediaMetadata md = controller != null ? controller.getMetadata() : null;
        if (md != null) {
            art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        }
        accArt.setImageBitmap(art);
        artColor = colorFrom(art);

        if (state == MUSIC) fillMusicPanel();
        if (state == NORMAL && wasPlaying != musicPlaying) goIdle();
        else if (state == NORMAL) {
            accEq.setColor(artColor);
            accEq.setRunning(compactKind() == C_MUSIC);
        }
    }

    private void fillMusicPanel() {
        MediaMetadata md = controller != null ? controller.getMetadata() : null;
        String t = md != null ? md.getString(MediaMetadata.METADATA_KEY_TITLE) : null;
        String a = md != null ? md.getString(MediaMetadata.METADATA_KEY_ARTIST) : null;
        mTitle.setText(t != null ? t : "Not playing");
        mArtist.setText(a != null ? a : "");
        mArt.setImageDrawable(accArt.getDrawable());
        mEq.setColor(artColor);
        mEq.setRunning(musicPlaying);
        mPlay.set(musicPlaying ? GlyphView.PAUSE : GlyphView.PLAY, Color.WHITE);
    }

    /** Bright version of the album art's main colour, for the music bars. */
    private int colorFrom(Bitmap b) {
        if (b == null) return Color.WHITE;
        try {
            Bitmap one = Bitmap.createScaledBitmap(b, 1, 1, true);
            int c = one.getPixel(0, 0);
            float[] hsv = new float[3];
            Color.colorToHSV(c, hsv);
            hsv[1] = Math.min(1f, hsv[1] * 1.3f);
            hsv[2] = Math.max(hsv[2], 0.9f);
            return Color.HSVToColor(hsv);
        } catch (Exception e) {
            return Color.WHITE;
        }
    }

    // ================= flashlight =================

    private void startTorchWatch() {
        try {
            cam = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            for (String id : cam.getCameraIdList()) {
                CameraCharacteristics cc = cam.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && facing != null
                        && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchId = id;
                    break;
                }
            }
            if (torchId != null) cam.registerTorchCallback(torchCb, h);
        } catch (Exception e) {
            torchId = null;
        }
    }

    private final CameraManager.TorchCallback torchCb = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (!cameraId.equals(torchId) || enabled == torchOn) return;
            torchOn = enabled;
            updateTorchBtn();
            if (state == NORMAL) goIdle();
        }
    };

    private void toggleTorch() {
        if (cam == null || torchId == null) return;
        try {
            cam.setTorchMode(torchId, !torchOn);
        } catch (Exception ignored) {
        }
    }

    private void updateTorchBtn() {
        if (torchBtn == null) return;
        torchBg.setColor(torchOn ? YELLOW : 0x40FFFFFF);
        torchBtn.set(GlyphView.TORCH, torchOn ? Color.BLACK : Color.WHITE);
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

    /** Damped spring. Higher damping = fewer bounces. */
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
                    h.postDelayed(Island.this::showCharging, 500);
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
                case BluetoothDevice.ACTION_ACL_CONNECTED:
                    onBluetooth(i);
                    break;
                case "android.net.wifi.WIFI_AP_STATE_CHANGED": {
                    boolean on = i.getIntExtra("wifi_state", -1) == 13;
                    if (on == hotspotOn) break;
                    hotspotOn = on;
                    if (isInitialStickyBroadcast()) {
                        if (state == NORMAL) goIdle();
                    } else {
                        showAlert(GlyphView.HOTSPOT, GREEN, 0f, "Personal Hotspot",
                                on ? "On" : "Off", on ? GREEN : GRAY, 2500);
                    }
                    break;
                }
                default:
                    break;
            }
        }
    };

    @SuppressWarnings("deprecation")
    private void onBluetooth(Intent i) {
        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        String name = "Bluetooth device";
        boolean audio = false;
        String address = null;
        if (d != null) {
            try {
                address = d.getAddress();
                String n = d.getName();
                if (n != null && !n.isEmpty()) name = n;
                BluetoothClass bc = d.getBluetoothClass();
                audio = bc != null
                        && bc.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
            } catch (SecurityException ignored) {
            }
        }
        long now = System.currentTimeMillis();
        if (address != null && address.equals(lastBtAddress) && now - lastBtTime < 4000) return;
        lastBtAddress = address;
        lastBtTime = now;
        showAlert(audio ? GlyphView.HEADPHONES : GlyphView.BLUETOOTH,
                audio ? Color.WHITE : BLUE, 0f, name, "Connected", GREEN, 3000);
    }
}
