package io.github.dizi0.gliss.settings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;
import io.github.dizi0.gliss.ime.KeyboardIconPainter;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A small looping animation of one gesture on a mini keyboard: a finger swipes, slides, holds or
 * taps, and what it writes appears in the little text line above. Used by the home and tips pages;
 * still, it shows the finished gesture (theme previews, or when the phone wants no animations).
 */
final class GestureDemoView extends View {

    /** One gesture to show. */
    static final class Demo {
        enum Kind { SWIPE, HOLD_MENU, DOUBLE_TAP }

        final Kind kind;
        final int[] keys;        // key codes the finger passes through (SWIPE), or the held/tapped key
        final String[] menu;     // HOLD_MENU: the bubble's choices...
        final boolean vertical;  // ...one above the other (languages) or side by side (accents)
        final int pick;          // ...the one the finger slides to (-1: released in place)
        final int preselected;   // ...highlighted before the finger moves
        final String before;     // text already in the field
        final String result;     // what the gesture adds
        // Language demos: the keyboard before and after the switch (null: the page's keyboard).
        QwertyLayoutModel.Mode fromMode, toMode;
        String fromLabel, toLabel;
        private boolean erases;  // the result replaces the text

        private Demo(Kind kind, int[] keys, String[] menu, boolean vertical, int pick, int preselected,
                     String before, String result) {
            this.kind = kind;
            this.keys = keys;
            this.menu = menu;
            this.vertical = vertical;
            this.pick = pick;
            this.preselected = preselected;
            this.before = before;
            this.result = result;
        }

        /** Swipe through the letters of {@code word}. */
        static Demo swipe(String word, String before, String result) {
            String folded = Normalizer.normalize(word.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                    .replaceAll("[^a-z\\p{InArabic}]", "");
            List<Integer> codes = new ArrayList<>();
            for (int i = 0; i < folded.length(); i++) {
                int c = folded.charAt(i);
                if (codes.isEmpty() || codes.get(codes.size() - 1) != c) codes.add(c);
            }
            int[] k = new int[codes.size()];
            for (int i = 0; i < k.length; i++) k[i] = codes.get(i);
            return new Demo(Kind.SWIPE, k, null, false, -1, -1, before, result);
        }

        /** The word it writes is Arabic. */
        boolean isArabic() {
            return isArabic(result);
        }

        static boolean isArabic(String s) {
            for (int i = 0; i < s.length(); i++) {
                if (Character.getDirectionality(s.charAt(i)) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true;
            }
            return false;
        }

        /** Slide from one key to another (x -> space, Gliss key -> C...). */
        static Demo slide(int fromCode, int toCode, String before, String result) {
            return new Demo(Kind.SWIPE, new int[] {fromCode, toCode}, null, false, -1, -1, before, result);
        }

        /** Backspace pulled left: the text goes. */
        static Demo erase(String before, String left) {
            Demo d = slide(QwertyLayoutModel.KEYCODE_BACKSPACE, 'c', before, left);
            d.erases = true;
            return d;
        }

        static Demo holdMenu(int code, String[] menu, boolean vertical, int preselected, int pick,
                             String before, String result) {
            return new Demo(Kind.HOLD_MENU, new int[] {code}, menu, vertical, pick, preselected, before, result);
        }

        /** The keyboard changes layout and space bar name once the gesture is done. */
        Demo switchingKeyboard(QwertyLayoutModel.Mode from, String fromLabel,
                               QwertyLayoutModel.Mode to, String toLabel) {
            fromMode = from;
            this.fromLabel = fromLabel;
            toMode = to;
            this.toLabel = toLabel;
            return this;
        }

        static Demo doubleTap(int code, String before, String result) {
            return new Demo(Kind.DOUBLE_TAP, new int[] {code}, null, false, -1, -1, before, result);
        }
    }

    private static final long IDLE_MS = 500;
    private static final long SEGMENT_MS = 260;
    private static final long HOLD_MS = 650;
    private static final long MENU_MOVE_MS = 550;
    private static final long RESULT_MS = 1400;

    private final QwertyLayoutModel model = new QwertyLayoutModel();
    private final QwertyLayoutModel afterModel;  // language demos: the keyboard switched to
    private KeyboardTheme theme;
    private int accent;
    private float keyRadiusDp;
    private final Demo demo;
    private final String spaceLabel;
    private final float density;
    private final boolean still;
    private final Rect visible = new Rect();
    private float scale = 1f;  // small previews: everything smaller

    private final Paint keyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint touchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fingerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fingerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fieldPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fieldTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint menuPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint menuSelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint menuTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path trail = new Path();
    private final Path logoPath = new Path();
    private final Paint logoStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint logoFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float stripH;
    private float[] px = new float[0];
    private float[] py = new float[0];
    private long start = SystemClock.uptimeMillis();
    private boolean running;

    GestureDemoView(Context context, QwertyLayoutModel.Mode mode, KeyboardTheme theme, int accent,
                    String spaceLabel, Demo demo, boolean still) {
        super(context);
        this.still = still || !SettingsUi.animationsOn(context);
        this.demo = demo;
        this.spaceLabel = demo.fromLabel != null ? demo.fromLabel : spaceLabel;
        this.density = context.getResources().getDisplayMetrics().density;
        model.setMode(demo.fromMode != null ? demo.fromMode : mode);
        model.setWesternDigits(new KeyboardPreferences(context).getActiveLanguage().usesWesternDigits());
        if (demo.toMode != null) {
            afterModel = new QwertyLayoutModel();
            afterModel.setMode(demo.toMode);
        } else {
            afterModel = null;
        }

        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTypeface(medium);
        hintPaint.setTextAlign(Paint.Align.RIGHT);
        trailPaint.setStyle(Paint.Style.STROKE);
        logoStrokePaint.setStyle(Paint.Style.STROKE);
        logoStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        logoStrokePaint.setStrokeJoin(Paint.Join.ROUND);
        trailPaint.setStrokeCap(Paint.Cap.ROUND);
        trailPaint.setStrokeJoin(Paint.Join.ROUND);
        fingerRingPaint.setStyle(Paint.Style.STROKE);
        fingerRingPaint.setStrokeWidth(2.5f * density);
        fieldTextPaint.setTypeface(medium);
        menuPaint.setShadowLayer(6f * density, 0, 2f * density, Color.argb(120, 0, 0, 0));
        menuTextPaint.setTypeface(medium);
        if (demo.kind == Demo.Kind.HOLD_MENU) setLayerType(LAYER_TYPE_SOFTWARE, null);  // the menu's shadow
        setColors(theme, accent);
    }

    /** The keyboard's look changed (the custom theme's colours). */
    void setColors(KeyboardTheme theme, int accent) {
        this.theme = theme;
        labelPaint.setColor(theme.keyTextColor);
        hintPaint.setColor(theme.hintTextColor);
        trailPaint.setColor(theme.trailOnKeys(accent));
        this.accent = accent;
        this.keyRadiusDp = new KeyboardPreferences(getContext()).getKeyShape().radiusDp;
        touchPaint.setColor(accent);
        fingerRingPaint.setColor(accent);
        fieldPaint.setColor(theme.keyBgColor);
        fieldTextPaint.setColor(theme.keyTextColor);
        menuPaint.setColor(theme.fnKeyBgColor);
        menuSelPaint.setColor(accent);
        menuTextPaint.setColor(theme.keyTextColor);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(w, Math.round(Math.min(w * 0.56f, 220f * density)));  // capped on its side
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        scale = Math.min(1f, w / (320f * density));
        stripH = 34f * density * scale;
        hintPaint.setTextSize(7.5f * density * scale);
        fieldTextPaint.setTextSize(14f * density * scale);
        trailPaint.setStrokeWidth(4.5f * density * Math.max(0.65f, scale));
        trailPaint.setPathEffect(new CornerPathEffect(16f * density * scale));  // as a finger rounds the turns
        model.layout(w, Math.round(h - stripH));
        if (afterModel != null) afterModel.layout(w, Math.round(h - stripH));
        labelPaint.setTextSize(Math.min(15f * density, w / 30f));
        // Finger path: centres of the keys of the gesture.
        px = new float[demo.keys.length];
        py = new float[demo.keys.length];
        for (int i = 0; i < demo.keys.length; i++) {
            QwertyLayoutModel.KeySpec k = key(demo.keys[i]);
            px[i] = k != null ? k.centerX() : w / 2f;
            py[i] = (k != null ? k.centerY() : h / 2f) + stripH;
        }
    }

    private QwertyLayoutModel.KeySpec key(int code) {
        for (QwertyLayoutModel.KeySpec k : model.getKeys()) {
            if (k.code == code) return k;
        }
        return null;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        start = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    private long gestureMs() {
        return switch (demo.kind) {
            case SWIPE -> Math.max(700, SEGMENT_MS * Math.max(1, demo.keys.length - 1));
            case HOLD_MENU -> HOLD_MS + (demo.pick >= 0 ? MENU_MOVE_MS : 300);
            case DOUBLE_TAP -> 520;
        };
    }

    @Override
    protected void onDraw(Canvas c) {
        long total = IDLE_MS + gestureMs() + RESULT_MS;
        long t = (SystemClock.uptimeMillis() - start) % total - IDLE_MS;  // < 0: idle
        long g = gestureMs();
        boolean done = still || t >= g;

        c.drawColor(theme.boardBgColor);
        drawField(c, done, t);
        boolean after = done && afterModel != null;
        QwertyLayoutModel shown = after ? afterModel : model;
        c.save();
        c.translate(0, stripH);
        drawKeys(c, shown);
        c.restore();

        // As on the keyboard, the trail passes behind the letters.
        float[] at = null;
        if (demo.kind == Demo.Kind.SWIPE) {
            if (still) {
                drawTrail(c, 1f);
            } else if (t >= 0 && !done) {
                trailPaint.setAlpha(255);
                at = drawTrail(c, (float) t / g);
            } else if (done && t < g + 250) {
                trailPaint.setAlpha(Math.round(255 * (1f - (t - g) / 250f)));
                drawTrail(c, 1f);
            }
        }
        c.save();
        c.translate(0, stripH);
        drawLabels(c, shown, after ? demo.toLabel : spaceLabel);
        c.restore();
        if (still) return;
        if (t >= 0 && !done) {
            switch (demo.kind) {
                case SWIPE -> drawFinger(c, at[0], at[1], true, 1f);
                case HOLD_MENU -> drawHold(c, t);
                case DOUBLE_TAP -> drawTaps(c, t);
            }
        } else if (done && t < g + 250) {
            // The finger lifts off where it ended.
            float[] end = endPoint();
            float left = 1f - (t - g) / 250f;
            drawFinger(c, end[0], end[1], false, left);
        }
        if (running) scheduleNextFrame(t, g);
    }

    /** Full speed only while something moves, and is on screen. */
    private void scheduleNextFrame(long t, long g) {
        if (!getLocalVisibleRect(visible)) {
            postInvalidateDelayed(300);
        } else if (t < 0) {
            postInvalidateDelayed(Math.min(100, -t));
        } else if (t > g + 250) {
            postInvalidateDelayed(100);  // the cursor blinks
        } else {
            postInvalidateOnAnimation();
        }
    }

    private float[] endPoint() {
        if (demo.kind == Demo.Kind.HOLD_MENU && demo.pick >= 0) return menuItemCenter(demo.pick);
        return new float[] {px[px.length - 1], py[py.length - 1]};
    }

    private void drawField(Canvas c, boolean done, long t) {
        float pad = 6f * density * scale;
        r.set(pad, pad * 0.8f, getWidth() - pad, stripH - pad * 0.6f);
        c.drawRoundRect(r, 8f * density * scale, 8f * density * scale, fieldPaint);
        String text = done && demo.erases ? demo.result : demo.before + (done ? demo.result : "");
        float baseline = r.centerY() - (fieldTextPaint.descent() + fieldTextPaint.ascent()) / 2f;
        float x = r.left + 10f * density * scale;
        // Keep the end of long text visible.
        float w = fieldTextPaint.measureText(text);
        float maxW = r.width() - 24f * density;
        boolean rtl = Demo.isArabic(demo.result) && demo.kind == Demo.Kind.SWIPE;
        if (rtl) x = r.right - 10f * density * scale - w;
        else if (w > maxW) x -= w - maxW;
        c.save();
        c.clipRect(r);
        c.drawText(text, x, baseline, fieldTextPaint);
        if (!still && (SystemClock.uptimeMillis() / 500) % 2 == 0) {
            float cx = rtl ? x - 3.5f * density : x + w + 2f * density;
            fieldTextPaint.setAlpha(170);
            c.drawRect(cx, r.top + 7f * density, cx + 1.5f * density, r.bottom - 7f * density, fieldTextPaint);
            fieldTextPaint.setAlpha(255);
        }
        c.restore();
    }

    private void drawKeys(Canvas c, QwertyLayoutModel model) {
        float rad = keyRadiusDp * 0.67f * density * Math.max(0.7f, scale);
        for (QwertyLayoutModel.KeySpec k : model.getKeys()) {
            boolean fn = k.code < 0 || k.code == QwertyLayoutModel.KEYCODE_ENTER;
            keyPaint.setColor(k.code == QwertyLayoutModel.KEYCODE_ENTER ? theme.enterColor(accent)
                    : fn ? theme.fnKeyBgColor : theme.keyBgColor);
            r.set(k.left, k.top, k.right, k.bottom);
            c.drawRoundRect(r, rad, rad, keyPaint);
        }
    }

    private void drawLabels(Canvas c, QwertyLayoutModel model, String spaceLabel) {
        for (QwertyLayoutModel.KeySpec k : model.getKeys()) {
            r.set(k.left, k.top, k.right, k.bottom);
            if (k.code == QwertyLayoutModel.KEYCODE_GLISS) {
                KeyboardIconPainter.drawGlissIcon(c, logoPath, logoStrokePaint, logoFillPaint, r.centerX(), r.centerY(),
                        Math.min(r.width(), r.height()) * 0.25f, KeyboardTheme.readable(accent, theme.fnKeyBgColor, theme.keyTextColor), theme.keyTextColor);
                continue;
            }
            String label = label(k, spaceLabel);
            if (label.isEmpty()) continue;
            float size = labelPaint.getTextSize();
            if (k.code == QwertyLayoutModel.KEYCODE_SPACE || label.length() > 1) {
                labelPaint.setTextSize(size * 0.62f);
                labelPaint.setColor(theme.hintTextColor);
            } else if (k.code == QwertyLayoutModel.KEYCODE_ENTER) {
                labelPaint.setColor(KeyboardTheme.onColor(theme.enterColor(accent)));
            }
            Paint.FontMetrics m = labelPaint.getFontMetrics();
            c.drawText(label, r.centerX(), r.centerY() - (m.descent + m.ascent) / 2f, labelPaint);
            labelPaint.setTextSize(size);
            labelPaint.setColor(theme.keyTextColor);
            if (k.hint != null && scale > 0.75f) {
                c.drawText(k.hint, r.right - 2.5f * density, r.top + 8.5f * density, hintPaint);
            }
        }
    }

    private String label(QwertyLayoutModel.KeySpec k, String spaceLabel) {
        if (k.code >= 'a' && k.code <= 'z') return k.label.toUpperCase(Locale.ROOT);
        return switch (k.code) {
            case QwertyLayoutModel.KEYCODE_SPACE -> spaceLabel;
            case QwertyLayoutModel.KEYCODE_ENTER -> "↵";
            case QwertyLayoutModel.KEYCODE_SHIFT -> "⇧";
            case QwertyLayoutModel.KEYCODE_BACKSPACE -> "⌫";
            default -> k.label != null ? k.label : "";
        };
    }

    /** The trail up to `progress` (0..1) of the gesture; returns where it ends. */
    private float[] drawTrail(Canvas c, float progress) {
        int n = px.length;
        if (n < 2) return new float[] {px[0], py[0]};
        float pos = Math.min(1f, progress) * (n - 1);
        int seg = Math.min(n - 2, (int) pos);
        float f = pos - seg;
        trail.reset();
        trail.moveTo(px[0], py[0]);
        for (int i = 1; i <= seg; i++) trail.lineTo(px[i], py[i]);
        float x = px[seg] + (px[seg + 1] - px[seg]) * f;
        float y = py[seg] + (py[seg + 1] - py[seg]) * f;
        trail.lineTo(x, y);
        c.drawPath(trail, trailPaint);
        return new float[] {x, y};
    }

    private void drawHold(Canvas c, long t) {
        float x = px[0], y = py[0];
        if (t < HOLD_MS) {
            // Holding: a ring fills around the finger.
            touchPaint.setStyle(Paint.Style.STROKE);
            touchPaint.setStrokeWidth(3f * density);
            touchPaint.setAlpha(230);
            float rr = 20f * density;
            r.set(x - rr, y - rr, x + rr, y + rr);
            c.drawArc(r, -90, 360f * t / HOLD_MS, false, touchPaint);
            touchPaint.setStyle(Paint.Style.FILL);
            drawFinger(c, x, y, true, 1f);
            return;
        }
        long m = t - HOLD_MS;
        float f = demo.pick >= 0 ? Math.min(1f, (float) m / MENU_MOVE_MS) : 0f;
        int sel = demo.pick >= 0 && f > 0.55f ? demo.pick : demo.preselected;
        drawMenu(c, sel);
        float[] to = demo.pick >= 0 ? menuItemCenter(demo.pick) : new float[] {x, y};
        float ease = f * f * (3 - 2 * f);
        drawFinger(c, x + (to[0] - x) * ease, y + (to[1] - y) * ease, true, 1f);
    }

    private void drawTaps(Canvas c, long t) {
        float x = px[0], y = py[0];
        boolean down = t < 120 || (t > 260 && t < 380);
        if (down) {
            touchPaint.setAlpha(90);
            c.drawCircle(x, y, 16f * density, touchPaint);
        }
        drawFinger(c, x, y, down, 1f);
    }

    // Menu geometry: above the held key, rows (vertical) or cells (horizontal).
    private float menuCellW() {
        if (!demo.vertical) return Math.max(28f * density, getWidth() / 12f);
        float widest = 0;
        menuTextPaint.setTextSize(11.5f * density);
        for (String s : demo.menu) widest = Math.max(widest, menuTextPaint.measureText(s));
        return widest + 40f * density;
    }

    private float menuCellH() {
        return demo.vertical ? 24f * density : 30f * density;
    }

    private RectF menuRect() {
        int n = demo.menu.length;
        float w = demo.vertical ? menuCellW() : menuCellW() * n;
        float h = demo.vertical ? menuCellH() * n : menuCellH();
        float left = Math.max(4f * density, Math.min(getWidth() - w - 4f * density, px[0] - w / 2f));
        QwertyLayoutModel.KeySpec k = key(demo.keys[0]);
        float keyTop = (k != null ? k.top : py[0]) + stripH;
        float bottom = keyTop - 6f * density;
        return new RectF(left, bottom - h, left + w, bottom);
    }

    private float[] menuItemCenter(int i) {
        RectF m = menuRect();
        return demo.vertical
                ? new float[] {m.centerX(), m.top + menuCellH() * (i + 0.5f)}
                : new float[] {m.left + menuCellW() * (i + 0.5f), m.centerY()};
    }

    private void drawMenu(Canvas c, int sel) {
        RectF m = menuRect();
        c.drawRoundRect(m, 8f * density, 8f * density, menuPaint);
        menuTextPaint.setTextSize(demo.vertical ? 11.5f * density : 14f * density);
        menuTextPaint.setTextAlign(demo.vertical ? Paint.Align.LEFT : Paint.Align.CENTER);
        Paint.FontMetrics fm = menuTextPaint.getFontMetrics();
        float off = (fm.descent + fm.ascent) / 2f;
        for (int i = 0; i < demo.menu.length; i++) {
            float[] ctr = menuItemCenter(i);
            if (i == sel) {
                if (demo.vertical) {
                    r.set(m.left + 3f * density, ctr[1] - menuCellH() / 2f + 1f, m.right - 3f * density,
                            ctr[1] + menuCellH() / 2f - 1f);
                } else {
                    r.set(ctr[0] - menuCellW() / 2f + 2f, m.top + 3f * density, ctr[0] + menuCellW() / 2f - 2f,
                            m.bottom - 3f * density);
                }
                c.drawRoundRect(r, 6f * density, 6f * density, menuSelPaint);
            }
            menuTextPaint.setColor(i == sel ? KeyboardTheme.onColor(accent) : theme.keyTextColor);
            float tx = demo.vertical ? m.left + 10f * density : ctr[0];
            c.drawText(demo.menu[i], tx, ctr[1] - off, menuTextPaint);
        }
    }

    /** The fingertip: a light disc ringed with the accent, wider when it presses. */
    private void drawFinger(Canvas c, float x, float y, boolean pressing, float opacity) {
        if (pressing) {
            touchPaint.setStyle(Paint.Style.FILL);
            touchPaint.setAlpha(60);
            c.drawCircle(x, y, 17f * density, touchPaint);
        }
        fingerPaint.setColor(Color.WHITE);
        fingerPaint.setAlpha(Math.round(235 * opacity));
        fingerRingPaint.setAlpha(Math.round(255 * opacity));
        float rad = (pressing ? 9f : 8f) * density;
        c.drawCircle(x, y, rad, fingerPaint);
        c.drawCircle(x, y, rad, fingerRingPaint);
    }
}
