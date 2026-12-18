package io.github.dizi0.gliss.ime;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.inputmethod.EditorInfo;

/**
 * Vector keycap icon drawing helpers (Shift, Backspace, Enter, Gliss, Spacebar grip).
 */
final class KeyboardIconPainter {

    private KeyboardIconPainter() {}

    static void drawShiftIcon(
            Canvas c, Path path, Paint strokePaint, Paint fillPaint,
            float cx, float cy, float r, boolean active, boolean caps, int textColor) {
        float topY = cy - r * 0.95f;
        float wingY = cy + r * 0.05f;
        float stemBottomY = caps ? (cy + r * 0.52f) : (cy + r * 0.82f);
        float wingX = r * 0.92f;
        float stemX = r * 0.38f;

        path.rewind();
        path.moveTo(cx, topY);
        path.lineTo(cx + wingX, wingY);
        path.lineTo(cx + stemX, wingY);
        path.lineTo(cx + stemX, stemBottomY);
        path.lineTo(cx - stemX, stemBottomY);
        path.lineTo(cx - stemX, wingY);
        path.lineTo(cx - wingX, wingY);
        path.close();

        if (caps) {
            int onAccent = Color.parseColor("#0D1117");
            fillPaint.setColor(onAccent);
            c.drawPath(path, fillPaint);
            float barY = cy + r * 0.88f;
            strokePaint.setColor(onAccent);
            c.drawLine(cx - stemX, barY, cx + stemX, barY, strokePaint);
            fillPaint.setColor(textColor);
            strokePaint.setColor(textColor);
        } else if (active) {
            fillPaint.setColor(textColor);
            c.drawPath(path, fillPaint);
        } else {
            strokePaint.setColor(textColor);
            c.drawPath(path, strokePaint);
        }
    }

    static void drawBackspaceIcon(
            Canvas c, Path path, Paint strokePaint,
            float cx, float cy, float r, int textColor) {
        float leftTip = cx - r * 1.10f;
        float shoulderX = cx - r * 0.42f;
        float rightX = cx + r * 0.98f;
        float halfH = r * 0.66f;

        path.rewind();
        path.moveTo(leftTip, cy);
        path.lineTo(shoulderX, cy - halfH);
        path.lineTo(rightX, cy - halfH);
        path.lineTo(rightX, cy + halfH);
        path.lineTo(shoulderX, cy + halfH);
        path.close();
        float prevW = strokePaint.getStrokeWidth();
        strokePaint.setStrokeWidth(prevW * 0.85f);
        strokePaint.setColor(textColor);
        c.drawPath(path, strokePaint);

        float crossCx = cx + r * 0.28f;
        float cr = r * 0.26f;
        c.drawLine(crossCx - cr, cy - cr, crossCx + cr, cy + cr, strokePaint);
        c.drawLine(crossCx + cr, cy - cr, crossCx - cr, cy + cr, strokePaint);
        strokePaint.setStrokeWidth(prevW);
    }

    static void drawEnterIcon(
            Canvas c, Path path, Paint strokePaint,
            float cx, float cy, float r, int enterAction, int textColor) {
        strokePaint.setColor(Color.parseColor("#0D1117"));
        switch (enterAction) {
            case EditorInfo.IME_ACTION_SEND -> {
                path.rewind();
                path.moveTo(cx - r * 0.85f, cy - r * 0.8f);
                path.lineTo(cx + r * 0.95f, cy);
                path.lineTo(cx - r * 0.85f, cy + r * 0.8f);
                path.lineTo(cx - r * 0.45f, cy);
                path.close();
                path.moveTo(cx - r * 0.45f, cy);
                path.lineTo(cx + r * 0.95f, cy);
                c.drawPath(path, strokePaint);
                strokePaint.setColor(textColor);
                return;
            }
            case EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> {
                float ah = r * 0.55f;
                c.drawLine(cx - r * 0.85f, cy, cx + r * 0.85f, cy, strokePaint);
                c.drawLine(cx + r * 0.85f, cy, cx + r * 0.85f - ah, cy - ah, strokePaint);
                c.drawLine(cx + r * 0.85f, cy, cx + r * 0.85f - ah, cy + ah, strokePaint);
                strokePaint.setColor(textColor);
                return;
            }
            case EditorInfo.IME_ACTION_SEARCH -> {
                c.drawCircle(cx - r * 0.18f, cy - r * 0.18f, r * 0.55f, strokePaint);
                c.drawLine(cx + r * 0.22f, cy + r * 0.22f, cx + r * 0.85f, cy + r * 0.85f, strokePaint);
                strokePaint.setColor(textColor);
                return;
            }
            case EditorInfo.IME_ACTION_DONE -> {
                path.rewind();
                path.moveTo(cx - r * 0.8f, cy);
                path.lineTo(cx - r * 0.2f, cy + r * 0.6f);
                path.lineTo(cx + r * 0.85f, cy - r * 0.6f);
                c.drawPath(path, strokePaint);
                strokePaint.setColor(textColor);
                return;
            }
            default -> { }
        }

        float startX = cx + r * 0.75f;
        float startY = cy - r * 0.65f;
        float midY = cy + r * 0.22f;
        float endX = cx - r * 0.75f;

        path.rewind();
        path.moveTo(startX, startY);
        path.lineTo(startX, midY);
        path.lineTo(endX, midY);
        c.drawPath(path, strokePaint);

        float ah = r * 0.42f;
        c.drawLine(endX, midY, endX + ah, midY - ah, strokePaint);
        c.drawLine(endX, midY, endX + ah, midY + ah, strokePaint);
        strokePaint.setColor(textColor);
    }

    static void drawGlissIcon(
            Canvas c, Path path, Paint strokePaint, Paint fillPaint,
            float cx, float cy, float r, int accentColor, int textColor) {
        strokePaint.setColor(accentColor);
        path.rewind();
        path.moveTo(cx - r * 0.85f, cy + r * 0.55f);
        path.cubicTo(cx - r * 0.95f, cy - r * 0.85f, cx + r * 0.95f, cy + r * 0.85f, cx + r * 0.85f, cy - r * 0.55f);
        c.drawPath(path, strokePaint);
        fillPaint.setColor(accentColor);
        c.drawCircle(cx + r * 0.85f, cy - r * 0.55f, r * 0.22f, fillPaint);
        strokePaint.setColor(textColor);
        fillPaint.setColor(textColor);
    }
}
