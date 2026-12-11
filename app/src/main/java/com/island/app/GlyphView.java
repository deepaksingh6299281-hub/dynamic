package com.island.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.View;

/** Draws every small icon used inside the island. */
class GlyphView extends View {

    static final int NONE = 0, LOCK = 1, FACE = 2, TORCH = 3, HOTSPOT = 4,
            BLUETOOTH = 5, HEADPHONES = 6, BATTERY = 7, PLAY = 8, PAUSE = 9,
            NEXT = 10, PREV = 11;

    int mode = NONE;
    int color = Color.WHITE;
    /** Padlock: 0 = closed, 1 = shackle open. */
    float open = 0f;
    /** Face ID: 0..1 looping scan animation. */
    float scan = 0f;
    /** Face ID: 0..1 morph from face into a tick. */
    float success = 0f;
    /** Battery: 0..1 charge level. */
    float level = 0f;

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path check = new Path();
    private final Path seg = new Path();
    private final PathMeasure pm = new PathMeasure();
    private final RectF rect = new RectF();

    GlyphView(Context c) {
        super(c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
    }

    void set(int mode, int color) {
        this.mode = mode;
        this.color = color;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = Math.min(getWidth() - getPaddingLeft() - getPaddingRight(),
                getHeight() - getPaddingTop() - getPaddingBottom());
        if (s <= 0) return;
        stroke.setColor(color);
        fill.setColor(color);
        c.save();
        c.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
        switch (mode) {
            case LOCK: drawLock(c, s); break;
            case FACE: drawFace(c, s); break;
            case TORCH: drawTorch(c, s); break;
            case HOTSPOT: drawHotspot(c, s); break;
            case BLUETOOTH: drawBluetooth(c, s); break;
            case HEADPHONES: drawHeadphones(c, s); break;
            case BATTERY: drawBattery(c, s); break;
            case PLAY: drawPlay(c, s); break;
            case PAUSE: drawPause(c, s); break;
            case NEXT: drawNext(c, s); break;
            case PREV:
                c.scale(-1f, 1f, s / 2f, s / 2f);
                drawNext(c, s);
                break;
            default: break;
        }
        c.restore();
    }

    // ---------- padlock ----------

    private void drawLock(Canvas c, float s) {
        stroke.setStrokeWidth(s * 0.12f);
        rect.set(s * 0.16f, s * 0.46f, s * 0.84f, s * 0.96f);
        c.drawRoundRect(rect, s * 0.1f, s * 0.1f, fill);

        float lift = s * 0.16f * open;
        float l = s * 0.32f, r = s * 0.68f;
        float top = s * 0.06f - lift;
        float legTop = top + (r - l) / 2f;
        float legBottom = s * 0.48f - lift;
        path.reset();
        path.moveTo(l, legBottom);
        path.lineTo(l, legTop);
        rect.set(l, top, r, top + (r - l));
        path.arcTo(rect, 180f, 180f, false);
        path.lineTo(r, legBottom);
        c.drawPath(path, stroke);
    }

    // ---------- Face ID ----------

    private void drawFace(Canvas c, float s) {
        double wave = Math.sin(scan * Math.PI * 2);

        // Corner brackets gently pulse
        c.save();
        float pulse = 1f - 0.035f * (float) Math.abs(wave) * (1f - success);
        float shrink = 1f - 0.08f * success;
        c.scale(pulse * shrink, pulse * shrink, s / 2f, s / 2f);
        stroke.setStrokeWidth(s * 0.055f);
        float m = s * 0.06f, len = s * 0.24f, rr = s * 0.14f;
        path.reset();
        bracket(m, m + len, m, m, m + len, m, rr);
        bracket(s - m - len, m, s - m, m, s - m, m + len, rr);
        bracket(s - m, s - m - len, s - m, s - m, s - m - len, s - m, rr);
        bracket(m + len, s - m, m, s - m, m, s - m - len, rr);
        c.drawPath(path, stroke);
        c.restore();

        // Soft scan line sweeping down while scanning
        if (success == 0f) {
            float y = s * (0.2f + 0.6f * scan);
            fill.setAlpha(55);
            rect.set(s * 0.18f, y - s * 0.015f, s * 0.82f, y + s * 0.015f);
            c.drawRoundRect(rect, s * 0.015f, s * 0.015f, fill);
            fill.setAlpha(255);
        }

        // Face features turn left and right like a head being scanned
        int alpha = Math.round(255 * Math.max(0f, 1f - success * 1.5f));
        if (alpha > 0) {
            c.save();
            float dx = s * 0.06f * (float) wave;
            float squeeze = 1f - 0.12f * (float) Math.abs(wave);
            c.translate(dx, 0f);
            c.scale(squeeze, 1f, s / 2f, s / 2f);
            stroke.setAlpha(alpha);
            stroke.setStrokeWidth(s * 0.06f);
            // Eyes
            c.drawLine(s * 0.36f, s * 0.35f, s * 0.36f, s * 0.44f, stroke);
            c.drawLine(s * 0.64f, s * 0.35f, s * 0.64f, s * 0.44f, stroke);
            // Nose
            path.reset();
            path.moveTo(s * 0.51f, s * 0.36f);
            path.lineTo(s * 0.51f, s * 0.53f);
            path.quadTo(s * 0.51f, s * 0.58f, s * 0.45f, s * 0.58f);
            c.drawPath(path, stroke);
            // Smile
            path.reset();
            path.moveTo(s * 0.34f, s * 0.66f);
            path.quadTo(s * 0.50f, s * 0.78f, s * 0.66f, s * 0.66f);
            c.drawPath(path, stroke);
            stroke.setAlpha(255);
            c.restore();
        }

        if (success > 0f) {
            check.reset();
            check.moveTo(s * 0.31f, s * 0.52f);
            check.lineTo(s * 0.45f, s * 0.66f);
            check.lineTo(s * 0.71f, s * 0.37f);
            pm.setPath(check, false);
            seg.reset();
            pm.getSegment(0f, pm.getLength() * Math.min(success, 1f), seg, true);
            stroke.setStrokeWidth(s * 0.075f);
            c.drawPath(seg, stroke);
        }
    }

    /** One rounded corner: line in, curve round the corner, line out. */
    private void bracket(float x1, float y1, float cx, float cy, float x2, float y2, float r) {
        float ax = cx + Math.signum(x1 - cx) * r, ay = cy + Math.signum(y1 - cy) * r;
        float bx = cx + Math.signum(x2 - cx) * r, by = cy + Math.signum(y2 - cy) * r;
        path.moveTo(x1, y1);
        path.lineTo(ax, ay);
        path.quadTo(cx, cy, bx, by);
        path.lineTo(x2, y2);
    }

    // ---------- status icons ----------

    private void drawTorch(Canvas c, float s) {
        path.reset();
        path.moveTo(s * 0.26f, s * 0.10f);
        path.lineTo(s * 0.74f, s * 0.10f);
        path.lineTo(s * 0.74f, s * 0.22f);
        path.lineTo(s * 0.62f, s * 0.42f);
        path.lineTo(s * 0.38f, s * 0.42f);
        path.lineTo(s * 0.26f, s * 0.22f);
        path.close();
        c.drawPath(path, fill);
        rect.set(s * 0.38f, s * 0.46f, s * 0.62f, s * 0.92f);
        c.drawRoundRect(rect, s * 0.06f, s * 0.06f, fill);
    }

    private void drawHotspot(Canvas c, float s) {
        stroke.setStrokeWidth(s * 0.1f);
        rect.set(s * 0.08f, s * 0.34f, s * 0.58f, s * 0.66f);
        c.drawRoundRect(rect, s * 0.16f, s * 0.16f, stroke);
        rect.set(s * 0.42f, s * 0.34f, s * 0.92f, s * 0.66f);
        c.drawRoundRect(rect, s * 0.16f, s * 0.16f, stroke);
    }

    private void drawBluetooth(Canvas c, float s) {
        stroke.setStrokeWidth(s * 0.09f);
        path.reset();
        path.moveTo(s * 0.28f, s * 0.32f);
        path.lineTo(s * 0.70f, s * 0.68f);
        path.lineTo(s * 0.50f, s * 0.88f);
        path.lineTo(s * 0.50f, s * 0.12f);
        path.lineTo(s * 0.70f, s * 0.32f);
        path.lineTo(s * 0.28f, s * 0.68f);
        c.drawPath(path, stroke);
    }

    private void drawHeadphones(Canvas c, float s) {
        stroke.setStrokeWidth(s * 0.09f);
        rect.set(s * 0.16f, s * 0.14f, s * 0.84f, s * 0.82f);
        c.drawArc(rect, 180f, 180f, false, stroke);
        rect.set(s * 0.10f, s * 0.50f, s * 0.32f, s * 0.88f);
        c.drawRoundRect(rect, s * 0.08f, s * 0.08f, fill);
        rect.set(s * 0.68f, s * 0.50f, s * 0.90f, s * 0.88f);
        c.drawRoundRect(rect, s * 0.08f, s * 0.08f, fill);
    }

    private void drawBattery(Canvas c, float s) {
        stroke.setStrokeWidth(s * 0.06f);
        stroke.setAlpha(150);
        rect.set(s * 0.06f, s * 0.30f, s * 0.84f, s * 0.70f);
        c.drawRoundRect(rect, s * 0.1f, s * 0.1f, stroke);
        stroke.setAlpha(255);
        fill.setAlpha(150);
        rect.set(s * 0.87f, s * 0.42f, s * 0.95f, s * 0.58f);
        c.drawRoundRect(rect, s * 0.03f, s * 0.03f, fill);
        fill.setAlpha(255);
        float l = Math.max(0.08f, Math.min(level, 1f));
        rect.set(s * 0.12f, s * 0.36f, s * 0.12f + s * 0.66f * l, s * 0.64f);
        c.drawRoundRect(rect, s * 0.05f, s * 0.05f, fill);
    }

    // ---------- music controls ----------

    private void drawPlay(Canvas c, float s) {
        path.reset();
        path.moveTo(s * 0.28f, s * 0.16f);
        path.lineTo(s * 0.84f, s * 0.50f);
        path.lineTo(s * 0.28f, s * 0.84f);
        path.close();
        c.drawPath(path, fill);
    }

    private void drawPause(Canvas c, float s) {
        rect.set(s * 0.24f, s * 0.16f, s * 0.42f, s * 0.84f);
        c.drawRoundRect(rect, s * 0.05f, s * 0.05f, fill);
        rect.set(s * 0.58f, s * 0.16f, s * 0.76f, s * 0.84f);
        c.drawRoundRect(rect, s * 0.05f, s * 0.05f, fill);
    }

    private void drawNext(Canvas c, float s) {
        path.reset();
        path.moveTo(s * 0.10f, s * 0.24f);
        path.lineTo(s * 0.50f, s * 0.50f);
        path.lineTo(s * 0.10f, s * 0.76f);
        path.close();
        path.moveTo(s * 0.48f, s * 0.24f);
        path.lineTo(s * 0.88f, s * 0.50f);
        path.lineTo(s * 0.48f, s * 0.76f);
        path.close();
        c.drawPath(path, fill);
    }
}
