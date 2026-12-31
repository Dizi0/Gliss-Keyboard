package io.github.dizi0.gliss.ime;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.SparseIntArray;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import io.github.dizi0.gliss.prefs.KeyboardTheme;

/**
 * Custom-drawn controller panel: unified cross D-pad on the left, A/B circular buttons on the
 * right, and an ABC pill at bottom-center. Supports simultaneous multi-touch (D-pad + A/B).
 */
public final class GamepadPanelView extends View {

    public interface Listener {
        void onGamepadKeyEvent(int keyCode, int action);
        void onGamepadClose();
    }

    private static final int BTN_CLOSE = -999;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint padFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint padRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeArmPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pivotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path crossPath = new Path();
    private final Path arrowPath = new Path();
    private final RectF tmpRect = new RectF();
    private final SparseIntArray activePointers = new SparseIntArray();

    private Listener listener;
    private KeyboardTheme theme = KeyboardTheme.BLACK;
    private int accent = KeyboardTheme.BLACK.defaultTrailColor;

    // Geometry updated in onSizeChanged
    private float dpadCx, dpadCy, dpadRadius, armHalfW;
    private float btnACx, btnACy, btnBCx, btnBCy, abRadius;
    private final RectF closeRect = new RectF();
    private android.graphics.CornerPathEffect crossCornerEffect;

    public GamepadPanelView(Context context) {
        super(context);
        padRimPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        applyTheme(theme, accent);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void applyTheme(KeyboardTheme theme, int accentColor) {
        this.theme = theme;
        this.accent = accentColor;
        bgPaint.setColor(theme.boardBgColor);
        shadowPaint.setColor(Color.argb(95, 0, 0, 0));
        padFillPaint.setColor(theme.keyBgColor);
        padRimPaint.setColor(Color.argb(65, 255, 255, 255));
        activeArmPaint.setColor(accentColor);
        pivotPaint.setColor(theme.boardBgColor);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float d = getResources().getDisplayMetrics().density;

        // Left: unified cross D-pad
        float leftZoneW = w * 0.44f;
        dpadCx = leftZoneW * 0.52f;
        dpadCy = h * 0.50f;
        dpadRadius = Math.min(leftZoneW * 0.41f, h * 0.41f);
        armHalfW = dpadRadius * 0.34f;
        crossCornerEffect = new android.graphics.CornerPathEffect(8f * d);
        buildCrossPath();

        // Bottom-center: ABC return pill
        float closeW = Math.min(62f * d, w * 0.16f);
        float closeH = 32f * d;
        float closeCx = w * 0.50f;
        float closeBottom = h - 10f * d;
        closeRect.set(closeCx - closeW * 0.5f, closeBottom - closeH, closeCx + closeW * 0.5f, closeBottom);

        // Right: diagonal B & A circular buttons
        float rightStart = w * 0.58f;
        float rightW = w - rightStart;
        abRadius = Math.min(rightW * 0.21f, h * 0.18f);
        btnBCx = rightStart + rightW * 0.30f;
        btnBCy = h * 0.62f;
        btnACx = rightStart + rightW * 0.72f;
        btnACy = h * 0.38f;
    }

    private void buildCrossPath() {
        crossPath.reset();
        float r = dpadRadius;
        float a = armHalfW;
        // Clockwise 12-vertex cross starting at top-left of top arm
        crossPath.moveTo(dpadCx - a, dpadCy - r);
        crossPath.lineTo(dpadCx + a, dpadCy - r);
        crossPath.lineTo(dpadCx + a, dpadCy - a);
        crossPath.lineTo(dpadCx + r, dpadCy - a);
        crossPath.lineTo(dpadCx + r, dpadCy + a);
        crossPath.lineTo(dpadCx + a, dpadCy + a);
        crossPath.lineTo(dpadCx + a, dpadCy + r);
        crossPath.lineTo(dpadCx - a, dpadCy + r);
        crossPath.lineTo(dpadCx - a, dpadCy + a);
        crossPath.lineTo(dpadCx - r, dpadCy + a);
        crossPath.lineTo(dpadCx - r, dpadCy - a);
        crossPath.lineTo(dpadCx - a, dpadCy - a);
        crossPath.close();
    }

    private boolean isKeyHeld(int keyCode) {
        for (int i = 0; i < activePointers.size(); i++) {
            if (activePointers.valueAt(i) == keyCode) return true;
        }
        return false;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawRect(0f, 0f, getWidth(), getHeight(), bgPaint);
        float d = getResources().getDisplayMetrics().density;

        // 1. Unified Cross D-Pad
        float cornerR = 8f * d;
        padFillPaint.setPathEffect(crossCornerEffect);
        padRimPaint.setPathEffect(crossCornerEffect);
        shadowPaint.setPathEffect(crossCornerEffect);

        canvas.save();
        canvas.translate(0f, 2.5f * d);
        canvas.drawPath(crossPath, shadowPaint);
        canvas.restore();

        canvas.drawPath(crossPath, padFillPaint);
        padRimPaint.setStrokeWidth(1.2f * d);
        canvas.drawPath(crossPath, padRimPaint);

        padFillPaint.setPathEffect(null);
        padRimPaint.setPathEffect(null);
        shadowPaint.setPathEffect(null);

        // Highlight pressed D-pad arm
        drawArmHighlight(canvas, KeyEvent.KEYCODE_DPAD_UP, dpadCx - armHalfW, dpadCy - dpadRadius, dpadCx + armHalfW, dpadCy - armHalfW * 0.5f, cornerR);
        drawArmHighlight(canvas, KeyEvent.KEYCODE_DPAD_DOWN, dpadCx - armHalfW, dpadCy + armHalfW * 0.5f, dpadCx + armHalfW, dpadCy + dpadRadius, cornerR);
        drawArmHighlight(canvas, KeyEvent.KEYCODE_DPAD_LEFT, dpadCx - dpadRadius, dpadCy - armHalfW, dpadCx - armHalfW * 0.5f, dpadCy + armHalfW, cornerR);
        drawArmHighlight(canvas, KeyEvent.KEYCODE_DPAD_RIGHT, dpadCx + armHalfW * 0.5f, dpadCy - armHalfW, dpadCx + dpadRadius, dpadCy + armHalfW, cornerR);

        // Subtle recessed center pivot
        canvas.drawCircle(dpadCx, dpadCy, armHalfW * 0.42f, pivotPaint);

        // Crisp directional chevrons inside each arm
        float chevronDist = (dpadRadius + armHalfW) * 0.52f;
        float chevronSize = armHalfW * 0.34f;
        arrowPaint.setStrokeWidth(2.2f * d);
        drawChevron(canvas, dpadCx, dpadCy - chevronDist, chevronSize, 0, isKeyHeld(KeyEvent.KEYCODE_DPAD_UP));
        drawChevron(canvas, dpadCx + chevronDist, dpadCy, chevronSize, 90, isKeyHeld(KeyEvent.KEYCODE_DPAD_RIGHT));
        drawChevron(canvas, dpadCx, dpadCy + chevronDist, chevronSize, 180, isKeyHeld(KeyEvent.KEYCODE_DPAD_DOWN));
        drawChevron(canvas, dpadCx - chevronDist, dpadCy, chevronSize, 270, isKeyHeld(KeyEvent.KEYCODE_DPAD_LEFT));

        // 2. ABC close pill
        boolean closeHeld = isKeyHeld(BTN_CLOSE);
        padFillPaint.setColor(closeHeld ? accent : theme.fnKeyBgColor);
        canvas.drawRoundRect(closeRect, closeRect.height() * 0.5f, closeRect.height() * 0.5f, padFillPaint);
        padRimPaint.setStrokeWidth(1f * d);
        canvas.drawRoundRect(closeRect, closeRect.height() * 0.5f, closeRect.height() * 0.5f, padRimPaint);
        padFillPaint.setColor(theme.keyBgColor);
        textPaint.setTextSize(12.5f * d);
        textPaint.setColor(closeHeld ? KeyboardTheme.onColor(accent) : theme.hintTextColor);
        Paint.FontMetrics cfm = textPaint.getFontMetrics();
        canvas.drawText("ABC", closeRect.centerX(), closeRect.centerY() - (cfm.descent + cfm.ascent) * 0.5f, textPaint);

        // 3. B & A circular buttons
        drawRoundPadButton(canvas, btnBCx, btnBCy, abRadius, "B", false, isKeyHeld(KeyEvent.KEYCODE_BUTTON_B), d);
        drawRoundPadButton(canvas, btnACx, btnACy, abRadius, "A", true, isKeyHeld(KeyEvent.KEYCODE_BUTTON_A), d);
    }

    private void drawArmHighlight(Canvas canvas, int keyCode, float l, float t, float r, float b, float rad) {
        if (!isKeyHeld(keyCode)) return;
        tmpRect.set(l + 2f, t + 2f, r - 2f, b - 2f);
        activeArmPaint.setAlpha(210);
        canvas.drawRoundRect(tmpRect, rad, rad, activeArmPaint);
        activeArmPaint.setAlpha(255);
    }

    private void drawChevron(Canvas canvas, float cx, float cy, float s, float deg, boolean held) {
        arrowPaint.setColor(held ? KeyboardTheme.onColor(accent) : theme.keyTextColor);
        canvas.save();
        canvas.rotate(deg, cx, cy);
        arrowPath.rewind();
        arrowPath.moveTo(cx - s, cy + s * 0.45f);
        arrowPath.lineTo(cx, cy - s * 0.55f);
        arrowPath.lineTo(cx + s, cy + s * 0.45f);
        canvas.drawPath(arrowPath, arrowPaint);
        canvas.restore();
    }

    private void drawRoundPadButton(Canvas canvas, float cx, float cy, float r, String label,
                                    boolean primary, boolean held, float d) {
        float scale = held ? 0.93f : 1f;
        float rr = r * scale;
        canvas.drawCircle(cx, cy + 2.5f * d, rr, shadowPaint);

        if (held) {
            activeArmPaint.setColor(accent);
            canvas.drawCircle(cx, cy, rr, activeArmPaint);
            textPaint.setColor(KeyboardTheme.onColor(accent));
        } else if (primary) {
            padFillPaint.setColor(accent);
            canvas.drawCircle(cx, cy, rr, padFillPaint);
            padFillPaint.setColor(theme.keyBgColor);
            textPaint.setColor(KeyboardTheme.onColor(accent));
        } else {
            padFillPaint.setColor(theme.fnKeyBgColor);
            canvas.drawCircle(cx, cy, rr, padFillPaint);
            padFillPaint.setColor(theme.keyBgColor);
            int ring = KeyboardTheme.readable(accent, theme.fnKeyBgColor, theme.keyTextColor);
            padRimPaint.setColor(ring);
            padRimPaint.setStrokeWidth(1.8f * d);
            canvas.drawCircle(cx, cy, rr - 1f * d, padRimPaint);
            padRimPaint.setColor(Color.argb(65, 255, 255, 255));
            textPaint.setColor(ring);
        }
        textPaint.setTextSize(rr * 0.72f);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        canvas.drawText(label, cx, cy - (fm.descent + fm.ascent) * 0.5f, textPaint);
    }

    private int hitTest(float x, float y) {
        if (Math.hypot(x - btnACx, y - btnACy) <= abRadius * 1.25f) return KeyEvent.KEYCODE_BUTTON_A;
        if (Math.hypot(x - btnBCx, y - btnBCy) <= abRadius * 1.25f) return KeyEvent.KEYCODE_BUTTON_B;
        if (closeRect.contains(x, y)) return BTN_CLOSE;

        float dx = x - dpadCx;
        float dy = y - dpadCy;
        float dist = (float) Math.hypot(dx, dy);
        if (dist <= dpadRadius * 1.28f && dist >= armHalfW * 0.30f) {
            if (Math.abs(dx) > Math.abs(dy)) {
                return dx < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
            } else {
                return dy < 0 ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN;
            }
        }
        return 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                int idx = event.getActionIndex();
                int pid = event.getPointerId(idx);
                int code = hitTest(event.getX(idx), event.getY(idx));
                if (code != 0) {
                    activePointers.put(pid, code);
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    if (code != BTN_CLOSE && listener != null) {
                        listener.onGamepadKeyEvent(code, KeyEvent.ACTION_DOWN);
                    }
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                boolean changed = false;
                for (int i = 0; i < event.getPointerCount(); i++) {
                    int pid = event.getPointerId(i);
                    int prev = activePointers.get(pid, 0);
                    if (prev == 0 || prev == BTN_CLOSE || prev == KeyEvent.KEYCODE_BUTTON_A || prev == KeyEvent.KEYCODE_BUTTON_B) {
                        continue;
                    }
                    int next = hitTest(event.getX(i), event.getY(i));
                    if (next != prev && isDpadKey(next)) {
                        if (listener != null) {
                            listener.onGamepadKeyEvent(prev, KeyEvent.ACTION_UP);
                            listener.onGamepadKeyEvent(next, KeyEvent.ACTION_DOWN);
                        }
                        activePointers.put(pid, next);
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        changed = true;
                    }
                }
                if (changed) invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                int idx = event.getActionIndex();
                int pid = event.getPointerId(idx);
                int prev = activePointers.get(pid, 0);
                if (prev != 0) {
                    activePointers.delete(pid);
                    if (prev == BTN_CLOSE) {
                        if (closeRect.contains(event.getX(idx), event.getY(idx)) && listener != null) {
                            listener.onGamepadClose();
                        }
                    } else if (listener != null) {
                        listener.onGamepadKeyEvent(prev, KeyEvent.ACTION_UP);
                    }
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
                for (int i = 0; i < activePointers.size(); i++) {
                    int code = activePointers.valueAt(i);
                    if (code != 0 && code != BTN_CLOSE && listener != null) {
                        listener.onGamepadKeyEvent(code, KeyEvent.ACTION_UP);
                    }
                }
                activePointers.clear();
                invalidate();
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    private static boolean isDpadKey(int code) {
        return code == KeyEvent.KEYCODE_DPAD_UP
                || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT
                || code == KeyEvent.KEYCODE_DPAD_RIGHT;
    }
}
