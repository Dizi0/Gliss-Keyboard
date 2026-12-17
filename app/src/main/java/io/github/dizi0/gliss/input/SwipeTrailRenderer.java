package io.github.dizi0.gliss.input;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;

/**
 * Single-pass, zero-allocation swipe trail renderer.
 * Replaces KeyboardViewEx.bufferDrawTrace() (no per-frame Path allocation, no multi-drawPath loop).
 */
public final class SwipeTrailRenderer {
    private static final int DEFAULT_MAX_POINTS = 48;

    private final SwipeTrailBuffer buffer;
    private final Path path = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect dirtyRect = new Rect();
    private float strokeWidthPx;
    private int baseColor;

    public SwipeTrailRenderer(int color, float strokeWidthPx) {
        this(DEFAULT_MAX_POINTS, color, strokeWidthPx);
    }

    public SwipeTrailRenderer(int maxPoints, int color, float strokeWidthPx) {
        this.buffer = new SwipeTrailBuffer(maxPoints);
        this.baseColor = color;
        this.strokeWidthPx = strokeWidthPx;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
        paint.setStrokeWidth(strokeWidthPx);
    }

    public void setStyle(int color, float strokeWidthPx) {
        this.baseColor = color;
        this.strokeWidthPx = strokeWidthPx;
        paint.setColor(color);
        paint.setStrokeWidth(strokeWidthPx);
    }

    public void appendPoint(float x, float y) {
        buffer.addPoint(x, y, strokeWidthPx);
    }

    public void appendBatch(float[] xCoords, float[] yCoords, int count) {
        float pad = strokeWidthPx;
        for (int i = 0; i < count; i++) {
            buffer.addPoint(xCoords[i], yCoords[i], pad);
        }
    }

    public boolean consumeDirtyRect(Rect outRect) {
        if (!buffer.hasDirtyBounds()) {
            outRect.setEmpty();
            return false;
        }
        outRect.set(
                (int) Math.floor(buffer.dirtyLeft()),
                (int) Math.floor(buffer.dirtyTop()),
                (int) Math.ceil(buffer.dirtyRight()),
                (int) Math.ceil(buffer.dirtyBottom()));
        buffer.clearDirty();
        return true;
    }

    public Rect borrowDirtyRect() {
        consumeDirtyRect(dirtyRect);
        return dirtyRect;
    }

    public void reset() {
        buffer.reset();
        path.rewind();
    }

    /**
     * Renders a smooth quadratic Bezier trail that starts thicker and tapers down to strokeWidthPx.
     */
    public void draw(Canvas canvas, float fadeAlpha01, float offsetX, float offsetY) {
        int count = buffer.size();
        if (count < 2 || fadeAlpha01 <= 0f) {
            return;
        }
        paint.setColor(baseColor);
        paint.setAlpha(Math.min(255, Math.max(0, Math.round(255f * fadeAlpha01))));

        // Buffer stores points oldest (0, start of stroke) -> newest (count - 1, current finger).
        // Start at 1.75x strokeWidthPx and taper smoothly down to 1.0x at the tip.
        float prevX = buffer.getX(0);
        float prevY = buffer.getY(0);
        float segStartX = prevX;
        float segStartY = prevY;
        int totalSegs = count - 1;

        for (int i = 1; i < count; i++) {
            float nx = buffer.getX(i);
            float ny = buffer.getY(i);
            float endX = (i == count - 1) ? nx : (prevX + nx) * 0.5f;
            float endY = (i == count - 1) ? ny : (prevY + ny) * 0.5f;

            path.rewind();
            path.moveTo(segStartX, segStartY);
            if (i == 1) {
                path.lineTo(endX, endY);
            } else {
                path.quadTo(prevX, prevY, endX, endY);
            }
            if (offsetX != 0f || offsetY != 0f) {
                path.offset(offsetX, offsetY);
            }

            float progress = i / (float) totalSegs;
            float widthScale = 1.75f - 0.75f * progress;
            paint.setStrokeWidth(strokeWidthPx * widthScale * fadeAlpha01);
            canvas.drawPath(path, paint);

            segStartX = endX;
            segStartY = endY;
            prevX = nx;
            prevY = ny;
        }
    }
}
