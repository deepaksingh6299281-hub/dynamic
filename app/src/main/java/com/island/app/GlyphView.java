package com.island.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.View;

/** Draws the padlock and the Face ID glyph used inside the island. */
class GlyphView extends View {

    static final int NONE = 0, LOCK = 1, FACE = 2;

    int mode = NONE;
    /** Padlock: 0 = closed, 1 = shackle open. */
    float open = 0f;
    /** Face ID: 0..1 looping scan animation. */
    float scan = 0f;
    /** Face ID: 0..1 morph from face into a tick. */
    float success = 0f;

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
        stroke.setColor(Color.WHITE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.WHITE);
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight());
        if (s <= 0) return;
        c.save();
        c.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
        if (mode == LOCK) drawLock(c, s);
        else if (mode == FACE) drawFace(c, s);
        c.restore();
    }

    private void drawLock(Canvas c, float s) {
        stroke.setAlpha(255);
        stroke.setStrokeWidth(s * 0.12f);

        // Body
        rect.set(s * 0.16f, s * 0.46f, s * 0.84f, s * 0.96f);
        c.drawRoundRect(rect, s * 0.1f, s * 0.1f, fill);

        // Shackle lifts up when opening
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

    private void drawFace(Canvas c, float s) {
        c.save();
        // Breathing + slight "turning head" squeeze while scanning
        double wave = Math.sin(scan * Math.PI * 2);
        float sy = 1f - 0.05f * (float) wave;
        float sx = 1f - 0.10f * (float) Math.abs(wave);
        c.scale(sx, sy, s / 2f, s / 2f);

        stroke.setAlpha(255);
        stroke.setStrokeWidth(s * 0.06f);

        // Four rounded corner brackets
        float m = s * 0.08f, len = s * 0.26f, rr = s * 0.12f;
        path.reset();
        path.moveTo(m, m + len);
        path.lineTo(m, m + rr);
        path.quadTo(m, m, m + rr, m);
        path.lineTo(m + len, m);

        path.moveTo(s - m - len, m);
        path.lineTo(s - m - rr, m);
        path.quadTo(s - m, m, s - m, m + rr);
        path.lineTo(s - m, m + len);

        path.moveTo(s - m, s - m - len);
        path.lineTo(s - m, s - m - rr);
        path.quadTo(s - m, s - m, s - m - rr, s - m);
        path.lineTo(s - m - len, s - m);

        path.moveTo(m + len, s - m);
        path.lineTo(m + rr, s - m);
        path.quadTo(m, s - m, m, s - m - rr);
        path.lineTo(m, s - m - len);
        c.drawPath(path, stroke);

        // Eyes, nose and smile fade out as the tick draws in
        int alpha = Math.round(255 * Math.max(0f, 1f - success * 1.4f));
        if (alpha > 0) {
            stroke.setAlpha(alpha);
            c.drawLine(s * 0.36f, s * 0.36f, s * 0.36f, s * 0.44f, stroke);
            c.drawLine(s * 0.64f, s * 0.36f, s * 0.64f, s * 0.44f, stroke);
            path.reset();
            path.moveTo(s * 0.50f, s * 0.36f);
            path.lineTo(s * 0.50f, s * 0.56f);
            path.lineTo(s * 0.45f, s * 0.56f);
            c.drawPath(path, stroke);
            path.reset();
            path.moveTo(s * 0.36f, s * 0.66f);
            path.quadTo(s * 0.50f, s * 0.76f, s * 0.64f, s * 0.66f);
            c.drawPath(path, stroke);
            stroke.setAlpha(255);
        }

        if (success > 0f) {
            check.reset();
            check.moveTo(s * 0.32f, s * 0.52f);
            check.lineTo(s * 0.45f, s * 0.65f);
            check.lineTo(s * 0.70f, s * 0.38f);
            pm.setPath(check, false);
            seg.reset();
            pm.getSegment(0f, pm.getLength() * Math.min(success, 1f), seg, true);
            stroke.setStrokeWidth(s * 0.08f);
            c.drawPath(seg, stroke);
        }
        c.restore();
    }
}
