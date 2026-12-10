package io.github.dizi0.gliss.ime;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java multi-layout geometry model supporting QWERTY, AZERTY, QWERTZ, ARABIC,
 * SYMBOLS (page 1: 123), and SYMBOLS_ALT (page 2: =\*).
 */
public final class QwertyLayoutModel {

    /** What the field expects: the bottom row adapts (@ and .com for addresses). */
    public enum FieldKind {
        TEXT,
        EMAIL,
        URL
    }

    public enum Mode {
        QWERTY,
        AZERTY,
        QWERTZ,
        /** Arabic (the usual phone layout, ض top left); a harakat key where shift is. */
        ARABIC,
        SYMBOLS,
        SYMBOLS_ALT,
        /** 3x4 numeric keypad for number / phone / datetime fields. */
        NUMPAD
    }

    public static final int KEYCODE_SHIFT = -1;
    public static final int KEYCODE_SYMBOLS = -2;
    public static final int KEYCODE_LANG_SWITCH = -3; // Also acts as Gliss Shortcut key (Gliss -> A/C/X/V/Z)
    public static final int KEYCODE_GLISS = -3;
    public static final int KEYCODE_BACKSPACE = -5;
    public static final int KEYCODE_SYMBOLS_PAGE = -6;
    /** ".com" in e-mail and web address fields (long press: .fr, .net...). Its label is the text. */
    public static final int KEYCODE_DOMAIN = -7;
    /** Not a key: Backspace held long enough deletes the previous word at each step. */
    public static final int KEYCODE_DELETE_WORD = -8;
    public static final int KEYCODE_SPACE = 32;
    public static final int KEYCODE_ENTER = 10;
    /**
     * Arabic harakat (fatha, damma, kasra, sukun, shadda, the three tanwin), offered by holding
     * the punctuation key right of the space bar, as on Gboard.
     */
    public static final String HARAKAT = "\u064E\u064F\u0650\u0652\u0651\u064B\u064C\u064D";
    public static final char ARABIC_COMMA = '\u060C';
    private static final String ARABIC_DIGITS = "\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669\u0660";

    public static final class KeySpec {
        public final int code;
        public final String label;
        public final String hint;
        /** Long-press choices replacing the usual ones (AccentMap + hint), or null. */
        public String popup;
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        public KeySpec(int code, String label, float left, float top, float right, float bottom) {
            this(code, label, null, left, top, right, bottom);
        }

        public KeySpec(int code, String label, String hint, float left, float top, float right, float bottom) {
            this.code = code;
            this.label = label;
            this.hint = hint;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public boolean contains(float x, float y) {
            return x >= left && x <= right && y >= top && y <= bottom;
        }

        public float centerX() {
            return (left + right) * 0.5f;
        }

        public float centerY() {
            return (top + bottom) * 0.5f;
        }
    }

    private final List<KeySpec> keys = new ArrayList<>(48);
    private Mode mode = Mode.QWERTY;
    private boolean showNumberRow = false;
    private FieldKind fieldKind = FieldKind.TEXT;
    private char leftOfSpace = ',';
    private char rightOfSpace = '.';
    private int width;
    private int height;
    /** The letters the symbol pages come from: an Arabic keyboard gets Arabic digits there. */
    private Mode letterMode = Mode.QWERTY;

    private boolean arabic() {
        return letterMode == Mode.ARABIC;
    }

    public void setMode(Mode newMode) {
        if (newMode != null && newMode != this.mode) {
            this.mode = newMode;
            if (newMode != Mode.SYMBOLS && newMode != Mode.SYMBOLS_ALT && newMode != Mode.NUMPAD) {
                letterMode = newMode;
            }
            if (width > 0 && height > 0) {
                buildKeys(width, height);
            }
        }
    }

    public Mode getMode() {
        return mode;
    }

    public void setShowNumberRow(boolean show) {
        if (this.showNumberRow != show) {
            this.showNumberRow = show;
            if (width > 0 && height > 0) {
                buildKeys(width, height);
            }
        }
    }

    public void setFieldKind(FieldKind kind) {
        if (kind != null && kind != fieldKind) {
            fieldKind = kind;
            if (width > 0 && height > 0) {
                buildKeys(width, height);
            }
        }
    }

    /** The keys either side of the space bar (user choice: "," and "." by default). */
    public void setSideKeys(char left, char right) {
        if (left != leftOfSpace || right != rightOfSpace) {
            leftOfSpace = left;
            rightOfSpace = right;
            if (width > 0 && height > 0) {
                buildKeys(width, height);
            }
        }
    }

    public FieldKind getFieldKind() {
        return fieldKind;
    }

    public boolean isShowNumberRow() {
        return showNumberRow;
    }

    public void layout(int widthPx, int heightPx) {
        if (widthPx <= 0 || heightPx <= 0) {
            return;
        }
        if (widthPx == width && heightPx == height && !keys.isEmpty()) {
            return;
        }
        this.width = widthPx;
        this.height = heightPx;
        buildKeys(widthPx, heightPx);
    }

    private void buildKeys(int widthPx, int heightPx) {
        keys.clear();
        float padX = widthPx * 0.0075f;
        float colW10 = widthPx / 10f;

        if (mode == Mode.SYMBOLS) {
            float rowH = heightPx / 4f;
            float padY = rowH * 0.085f;
            // Arabic: Arabic-Indic digits (held: the Western one) and Arabic punctuation.
            addRow(0, arabic() ? ARABIC_DIGITS : "1234567890", null, 0f, widthPx, rowH, padX, padY);
            addRow(1, "@#€_&-+()/", null, 0f, widthPx, rowH, padX, padY);
            float y2 = 2f * rowH;
            keys.add(new KeySpec(KEYCODE_SYMBOLS_PAGE, "=\\*", padX, y2 + padY, colW10 * 1.45f - padX, y2 + rowH - padY));
            addRow(2, arabic() ? "*\"':؛!؟" : "*\"':;!?", null, colW10 * 1.5f, widthPx - colW10 * 1.5f, rowH, padX, padY);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", widthPx - colW10 * 1.45f + padX, y2 + padY, widthPx - padX, y2 + rowH - padY));
            addBottomRow(3, widthPx, rowH, padX, padY, colW10, "ABC");
            return;
        }

        if (mode == Mode.SYMBOLS_ALT) {
            float rowH = heightPx / 4f;
            float padY = rowH * 0.085f;
            addRow(0, "~`|•√π÷×§Δ", null, 0f, widthPx, rowH, padX, padY);
            addRow(1, "£¢$¥^°={}\\", null, 0f, widthPx, rowH, padX, padY);
            float y2 = 2f * rowH;
            keys.add(new KeySpec(KEYCODE_SYMBOLS_PAGE, "123", padX, y2 + padY, colW10 * 1.45f - padX, y2 + rowH - padY));
            addRow(2, "%©®[]<>", null, colW10 * 1.5f, widthPx - colW10 * 1.5f, rowH, padX, padY);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", widthPx - colW10 * 1.45f + padX, y2 + padY, widthPx - padX, y2 + rowH - padY));
            addBottomRow(3, widthPx, rowH, padX, padY, colW10, "ABC");
            return;
        }

        if (mode == Mode.NUMPAD) {
            float rowH = heightPx / 4f;
            float padY = rowH * 0.085f;
            float colW4 = widthPx / 4f;
            addRow(0, "123", null, 0f, colW4 * 3f, rowH, padX, padY);
            KeySpec minus = new KeySpec('-', "-", "+", colW4 * 3f + padX, padY, widthPx - padX, rowH - padY);
            minus.popup = "-+*#/";
            keys.add(minus);

            float y1 = rowH;
            addRow(1, "456", null, 0f, colW4 * 3f, rowH, padX, padY);
            KeySpec dot = new KeySpec('.', ".", ",", colW4 * 3f + padX, y1 + padY, widthPx - padX, y1 + rowH - padY);
            dot.popup = ".,:/";
            keys.add(dot);

            float y2 = 2f * rowH;
            addRow(2, "789", null, 0f, colW4 * 3f, rowH, padX, padY);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", colW4 * 3f + padX, y2 + padY, widthPx - padX, y2 + rowH - padY));

            float y3 = 3f * rowH;
            keys.add(new KeySpec(KEYCODE_SYMBOLS, "=+*", padX, y3 + padY, colW4 - padX, y3 + rowH - padY));
            KeySpec zero = new KeySpec('0', "0", "+", colW4 + padX, y3 + padY, colW4 * 2f - padX, y3 + rowH - padY);
            zero.popup = "0+";
            keys.add(zero);
            keys.add(new KeySpec(KEYCODE_SPACE, "", colW4 * 2f + padX, y3 + padY, colW4 * 3f - padX, y3 + rowH - padY));
            keys.add(new KeySpec(KEYCODE_ENTER, "", colW4 * 3f + padX, y3 + padY, widthPx - padX, y3 + rowH - padY));
            return;
        }

        int totalRows = showNumberRow ? 5 : 4;
        float rowH = heightPx / (float) totalRows;
        float padY = rowH * 0.08f;
        int r = 0;

        if (showNumberRow) {
            addRow(r++, mode == Mode.ARABIC ? ARABIC_DIGITS : "1234567890", null, 0f, widthPx, rowH, padX, padY);
        }
        String topRowHints = showNumberRow ? null : "1234567890";

        if (mode == Mode.ARABIC) {
            addRow(r++, "ضصثقفغعهخحج", showNumberRow ? null : ARABIC_DIGITS, 0f, widthPx, rowH, padX, padY);
            addRow(r++, "شسيبلاتنمكط", null, 0f, widthPx, rowH, padX, padY);
            float y2 = r * rowH;
            float backL = widthPx * 0.875f;
            addRow(r++, "ذءؤرىةوزظد", null, 0f, backL, rowH, padX, padY);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", backL + padX, y2 + padY, widthPx - padX, y2 + rowH - padY));
            addBottomRow(r, widthPx, rowH, padX, padY, colW10, "123");
            return;
        }

        if (mode == Mode.AZERTY) {
            addRow(r++, "azertyuiop", topRowHints, 0f, widthPx, rowH, padX, padY);
            addRow(r++, "qsdfghjklm", "à  \"è  *ù ", 0f, widthPx, rowH, padX, padY);
            float y2 = r * rowH;
            keys.add(new KeySpec(KEYCODE_SHIFT, "", padX, y2 + padY, colW10 * 1.42f - padX, y2 + rowH - padY));
            // "?" where Swype had the apostrophe: elisions (l'ami, c'est) are swiped without it, and
            // it stays on "?" and "," held.
            addRow(r++, "wxcvbn?", ";!ç:-/'", colW10 * 1.48f, widthPx - colW10 * 1.48f, rowH, padX, padY);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", widthPx - colW10 * 1.42f + padX, y2 + padY, widthPx - padX, y2 + rowH - padY));
            addBottomRow(r, widthPx, rowH, padX, padY, colW10, "123");
            return;
        }

        if (mode == Mode.QWERTZ) {
            addRow(r++, "qwertzuiop", topRowHints, 0f, widthPx, rowH, padX, padY);
            float row2Inset = widthPx * 0.05f;
            addRow(r++, "asdfghjkl", "ä       ö", row2Inset, widthPx - row2Inset, rowH, padX, padY);
            float y2 = r * rowH;
            keys.add(new KeySpec(KEYCODE_SHIFT, "", padX, y2 + padY, colW10 * 1.42f - padX, y2 + rowH - padY));
            addRow(r++, "yxcvbnm", "-!ç:;'?", colW10 * 1.48f, widthPx - colW10 * 1.48f, rowH, padX, padY);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", widthPx - colW10 * 1.42f + padX, y2 + padY, widthPx - padX, y2 + rowH - padY));
            addBottomRow(r, widthPx, rowH, padX, padY, colW10, "123");
            return;
        }

        // Default QWERTY
        addRow(r++, "qwertyuiop", topRowHints, 0f, widthPx, rowH, padX, padY);
        float row2Inset = widthPx * 0.05f;
        addRow(r++, "asdfghjkl", "à       ", row2Inset, widthPx - row2Inset, rowH, padX, padY);
        float y2 = r * rowH;
        keys.add(new KeySpec(KEYCODE_SHIFT, "", padX, y2 + padY, colW10 * 1.42f - padX, y2 + rowH - padY));
        addRow(r++, "zxcvbnm", "-!ç:;'?", colW10 * 1.48f, widthPx - colW10 * 1.48f, rowH, padX, padY);
        keys.add(new KeySpec(KEYCODE_BACKSPACE, "", widthPx - colW10 * 1.42f + padX, y2 + padY, widthPx - padX, y2 + rowH - padY));
        addBottomRow(r, widthPx, rowH, padX, padY, colW10, "123");
    }

    private static char arabicPunct(char c) {
        return switch (c) {
            case ',' -> ARABIC_COMMA;
            case '?' -> '\u061F';
            case ';' -> '\u061B';
            default -> c;
        };
    }

    private void addBottomRow(
            int rowIndex,
            int widthPx,
            float rowH,
            float padX,
            float padY,
            float colW10,
            String modeLabel) {
        // As on the original Swype: Gliss key in the corner, then 123.
        float y3 = rowIndex * rowH;
        float top = y3 + padY;
        float bottom = y3 + rowH - padY;
        keys.add(new KeySpec(KEYCODE_GLISS, "", padX, top, colW10 * 1.15f - padX, bottom));
        if (fieldKind == FieldKind.TEXT) {
            keys.add(new KeySpec(KEYCODE_SYMBOLS, modeLabel, colW10 * 1.15f + padX, top, colW10 * 2.45f - padX, bottom));
            // Arabic: the comma and question mark face the other way (، ؟).
            char left = arabic() ? arabicPunct(leftOfSpace) : leftOfSpace;
            char right = arabic() ? arabicPunct(rightOfSpace) : rightOfSpace;
            keys.add(new KeySpec(left, String.valueOf(left), colW10 * 2.45f + padX, top, colW10 * 3.3f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_SPACE, "", colW10 * 3.3f + padX, top, widthPx - colW10 * 2.35f - padX, bottom));
            KeySpec rightKey = new KeySpec(right, String.valueOf(right), widthPx - colW10 * 2.35f + padX, top,
                    widthPx - colW10 * 1.5f - padX, bottom);
            if (mode == Mode.ARABIC) {
                // As on Gboard: holding it offers the harakat, then the other end-of-sentence marks.
                rightKey.popup = HARAKAT + (right == '.' ? "؟" : right == '؟' ? "." : "");
            }
            keys.add(rightKey);
        } else {
            // Addresses: "@" (e-mail) or "/" (web) instead of the comma, ".com" right of the period.
            char sep = fieldKind == FieldKind.EMAIL ? '@' : '/';
            keys.add(new KeySpec(KEYCODE_SYMBOLS, modeLabel, colW10 * 1.15f + padX, top, colW10 * 2.3f - padX, bottom));
            keys.add(new KeySpec(sep, String.valueOf(sep), colW10 * 2.3f + padX, top, colW10 * 3.15f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_SPACE, "", colW10 * 3.15f + padX, top, widthPx - colW10 * 3.6f - padX, bottom));
            keys.add(new KeySpec('.', ".", widthPx - colW10 * 3.6f + padX, top, widthPx - colW10 * 2.8f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_DOMAIN, ".com", widthPx - colW10 * 2.8f + padX, top, widthPx - colW10 * 1.5f - padX, bottom));
        }
        keys.add(new KeySpec(KEYCODE_ENTER, "", widthPx - colW10 * 1.5f + padX, top, widthPx - padX, bottom));
    }

    private void addRow(int rowIndex, String chars, String hints, float startX, float endX, float rowH, float padX, float padY) {
        int n = chars.length();
        float keyW = (endX - startX) / n;
        float y = rowIndex * rowH;
        for (int i = 0; i < n; i++) {
            char c = chars.charAt(i);
            String h = null;
            if (hints != null && i < hints.length()) {
                char hc = hints.charAt(i);
                if (hc != ' ') {
                    h = String.valueOf(hc);
                }
            }
            float l = startX + i * keyW + padX;
            float r = startX + (i + 1) * keyW - padX;
            keys.add(new KeySpec(c, String.valueOf(c), h, l, y + padY, r, y + rowH - padY));
        }
    }

    public List<KeySpec> getKeys() {
        return keys;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    /**
     * The key under the finger, else the nearest one: keys are drawn with margins, and a tap in a
     * margin (between two keys, or between the screen edge and "a" / "p") must not be lost. That
     * matters on narrow screens (a folded phone), where the margins are a large part of a key.
     */
    public KeySpec findKeyAt(float x, float y) {
        KeySpec nearest = null;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < keys.size(); i++) {
            KeySpec k = keys.get(i);
            if (k.contains(x, y)) {
                return k;
            }
            float dx = Math.max(0f, Math.max(k.left - x, x - k.right));
            float dy = Math.max(0f, Math.max(k.top - y, y - k.bottom));
            float d = dx * dx + dy * dy;
            if (d < best) {
                best = d;
                nearest = k;
            }
        }
        // Only the margins: a touch far from every key (outside the keyboard) is still nothing.
        float maxGap = height > 0 ? height * 0.06f : 0f;
        return nearest != null && best <= maxGap * maxGap ? nearest : null;
    }
}
