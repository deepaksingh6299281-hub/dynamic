package com.island.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Little dancing music bars, like the iPhone's now-playing waveform. */
class EqView extends View {

    private static final float[] SPEED = {2.1f, 2.9f, 1.7f, 2.5f};
    private static final float[] OFFSET = {0f, 1.3f, 2.4f, 0.7f};

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private ValueAnimator anim;
    private boolean running = false;

    EqView(Context c) {
        super(c);
        p.setColor(Color.WHITE);
    }

    void setColor(int color) {
        p.setColor(color);
        invalidate();
    }

    void setRunning(boolean run) {
        if (run == running) return;
        running = run;
        if (run) {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1000);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> invalidate());
            anim.start();
        } else if (anim != null) {
            anim.cancel();
            anim = null;
        }
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        setRunning(false);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        int n = 4;
        float bar = w / (n * 2f - 1f);
        float t = SystemClock.uptimeMillis() / 1000f;
        for (int i = 0; i < n; i++) {
            float k = running
                    ? 0.3f + 0.7f * (float) Math.abs(Math.sin(t * SPEED[i] + OFFSET[i]))
                    : 0.3f;
            float bh = h * k;
            float x = i * bar * 2f;
            r.set(x, (h - bh) / 2f, x + bar, (h + bh) / 2f);
            c.drawRoundRect(r, bar / 2f, bar / 2f, p);
        }
    }
}
