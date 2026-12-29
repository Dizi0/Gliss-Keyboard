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

    public enum HandMode {
        NORMAL,
        ONE_HAND_LEFT,
        ONE_HAND_RIGHT,
        SPLIT,
        FLOATING
    }

    public static final int KEYCODE_HAND_EXPAND = -12;
    public static final int KEYCODE_HAND_FLIP = -13;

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
    private HandMode handMode = HandMode.NORMAL;
    private FieldKind fieldKind = FieldKind.TEXT;
    private char leftOfSpace = ',';
    private char rightOfSpace = '.';
    private int width;
    private int height;
    /** The letters the symbol pages come from: an Arabic keyboard gets Arabic digits there. */
    private Mode letterMode = Mode.QWERTY;

    private boolean westernDigits;

    private boolean arabic() {
        return letterMode == Mode.ARABIC;
    }

    /** Arabic keyboard: 1 2 3 (Maghreb) instead of ١ ٢ ٣. */
    public void setWesternDigits(boolean western) {
        if (western == westernDigits) return;
        westernDigits = western;
        if (width > 0 && height > 0) {
            buildKeys(width, height);
        }
    }

    private String digits() {
        return arabic() && !westernDigits ? ARABIC_DIGITS : "1234567890";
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

    public void setHandMode(HandMode next) {
        HandMode m = next != null ? next : HandMode.NORMAL;
        if (this.handMode != m) {
            this.handMode = m;
            if (width > 0 && height > 0) {
                buildKeys(width, height);
            }
        }
    }

    public HandMode getHandMode() {
        return handMode;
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
        if (handMode == HandMode.ONE_HAND_LEFT || handMode == HandMode.ONE_HAND_RIGHT) {
            float activeW = widthPx * 0.74f;
            float x0 = handMode == HandMode.ONE_HAND_LEFT ? 0f : (widthPx - activeW);
            buildKeysInBox(x0, activeW, heightPx, false);
            float gL = handMode == HandMode.ONE_HAND_LEFT ? activeW + widthPx * 0.01f : widthPx * 0.01f;
            float gR = handMode == HandMode.ONE_HAND_LEFT ? widthPx - widthPx * 0.01f : x0 - widthPx * 0.01f;
            float padY = heightPx * 0.04f;
            float midY = heightPx * 0.5f;
            keys.add(new KeySpec(KEYCODE_HAND_EXPAND, "⤢", gL, padY, gR, midY - padY * 0.5f));
            keys.add(new KeySpec(KEYCODE_HAND_FLIP, "⇄", gL, midY + padY * 0.5f, gR, heightPx - padY));
            return;
        }
        buildKeysInBox(0f, widthPx, heightPx, handMode == HandMode.SPLIT);
    }

    private void buildKeysInBox(float x0, float widthPx, int heightPx, boolean split) {
        float padX = widthPx * 0.0075f;
        float colW10 = widthPx / 10f;
        float splitGap = split ? widthPx * 0.16f : 0f;
        float halfW = split ? (widthPx - splitGap) * 0.5f : widthPx;
        float rightStart = x0 + widthPx - halfW;

        if (mode == Mode.SYMBOLS) {
            float rowH = heightPx / 4f;
            float padY = rowH * 0.085f;
            // Arabic: Arabic-Indic digits (held: the Western one) and Arabic punctuation.
            addRow(0, digits(), null, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            addRow(1, "@#€_&-+()/", null, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            float y2 = 2f * rowH;
            float fnW = split ? halfW * 0.24f : colW10 * 1.45f;
            keys.add(new KeySpec(KEYCODE_SYMBOLS_PAGE, "=\\*", x0 + padX, y2 + padY, x0 + fnW - padX, y2 + rowH - padY));
            addRow(2, arabic() ? "*\"':؛!؟" : "*\"':;!?", null, x0 + fnW, x0 + widthPx - fnW, rowH, padX, padY, split, x0, halfW, rightStart);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", x0 + widthPx - fnW + padX, y2 + padY, x0 + widthPx - padX, y2 + rowH - padY));
            addBottomRow(x0, widthPx, 3, rowH, padX, padY, colW10, "ABC", split, halfW, rightStart);
            return;
        }

        if (mode == Mode.SYMBOLS_ALT) {
            float rowH = heightPx / 4f;
            float padY = rowH * 0.085f;
            addRow(0, "~`|•√π÷×§Δ", null, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            addRow(1, "£¢$¥^°={}\\", null, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            float y2 = 2f * rowH;
            float fnW = split ? halfW * 0.24f : colW10 * 1.45f;
            keys.add(new KeySpec(KEYCODE_SYMBOLS_PAGE, "123", x0 + padX, y2 + padY, x0 + fnW - padX, y2 + rowH - padY));
            addRow(2, "%©®[]<>", null, x0 + fnW, x0 + widthPx - fnW, rowH, padX, padY, split, x0, halfW, rightStart);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", x0 + widthPx - fnW + padX, y2 + padY, x0 + widthPx - padX, y2 + rowH - padY));
            addBottomRow(x0, widthPx, 3, rowH, padX, padY, colW10, "ABC", split, halfW, rightStart);
            return;
        }

        if (mode == Mode.NUMPAD) {
            float rowH = heightPx / 4f;
            float padY = rowH * 0.085f;
            float colW4 = widthPx / 4f;
            addRow(0, "123", null, x0, x0 + colW4 * 3f, rowH, padX, padY, false, x0, halfW, rightStart);
            KeySpec minus = new KeySpec('-', "-", "+", x0 + colW4 * 3f + padX, padY, x0 + widthPx - padX, rowH - padY);
            minus.popup = "-+*#/";
            keys.add(minus);

            float y1 = rowH;
            addRow(1, "456", null, x0, x0 + colW4 * 3f, rowH, padX, padY, false, x0, halfW, rightStart);
            KeySpec dot = new KeySpec('.', ".", ",", x0 + colW4 * 3f + padX, y1 + padY, x0 + widthPx - padX, y1 + rowH - padY);
            dot.popup = ".,:/";
            keys.add(dot);

            float y2 = 2f * rowH;
            addRow(2, "789", null, x0, x0 + colW4 * 3f, rowH, padX, padY, false, x0, halfW, rightStart);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", x0 + colW4 * 3f + padX, y2 + padY, x0 + widthPx - padX, y2 + rowH - padY));

            float y3 = 3f * rowH;
            keys.add(new KeySpec(KEYCODE_SYMBOLS, "=+*", x0 + padX, y3 + padY, x0 + colW4 - padX, y3 + rowH - padY));
            KeySpec zero = new KeySpec('0', "0", "+", x0 + colW4 + padX, y3 + padY, x0 + colW4 * 2f - padX, y3 + rowH - padY);
            zero.popup = "0+";
            keys.add(zero);
            keys.add(new KeySpec(KEYCODE_SPACE, "", x0 + colW4 * 2f + padX, y3 + padY, x0 + colW4 * 3f - padX, y3 + rowH - padY));
            keys.add(new KeySpec(KEYCODE_ENTER, "", x0 + colW4 * 3f + padX, y3 + padY, x0 + widthPx - padX, y3 + rowH - padY));
            return;
        }

        int totalRows = showNumberRow ? 5 : 4;
        float rowH = heightPx / (float) totalRows;
        float padY = rowH * 0.08f;
        int r = 0;

        if (showNumberRow) {
            addRow(r++, digits(), null, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
        }
        String topRowHints = showNumberRow ? null : "1234567890";

        if (mode == Mode.ARABIC) {
            addRow(r++, "ضصثقفغعهخحج", showNumberRow ? null : digits(), x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            addRow(r++, "شسيبلاتنمكط", null, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            float y2 = r * rowH;
            float backL = split ? widthPx - halfW * 0.24f : widthPx * 0.875f;
            addRow(r++, "ذءؤرىةوزظد", null, x0, x0 + backL, rowH, padX, padY, split, x0, halfW, rightStart);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", x0 + backL + padX, y2 + padY, x0 + widthPx - padX, y2 + rowH - padY));
            addBottomRow(x0, widthPx, r, rowH, padX, padY, colW10, "?123", split, halfW, rightStart);
            return;
        }

        if (mode == Mode.AZERTY) {
            addRow(r++, "azertyuiop", topRowHints, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            addRow(r++, "qsdfghjklm", "à  \"è  *ù ", x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            float y2 = r * rowH;
            float fnW = split ? halfW * 0.22f : colW10 * 1.42f;
            float row2Pad = split ? fnW : colW10 * 1.48f;
            keys.add(new KeySpec(KEYCODE_SHIFT, "", x0 + padX, y2 + padY, x0 + fnW - padX, y2 + rowH - padY));
            // "?" where Swype had the apostrophe: elisions (l'ami, c'est) are swiped without it, and
            // it stays on "?" and "," held.
            addRow(r++, "wxcvbn?", ";!ç:-/'", x0 + row2Pad, x0 + widthPx - row2Pad, rowH, padX, padY, split, x0, halfW, rightStart);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", x0 + widthPx - fnW + padX, y2 + padY, x0 + widthPx - padX, y2 + rowH - padY));
            addBottomRow(x0, widthPx, r, rowH, padX, padY, colW10, "?123", split, halfW, rightStart);
            return;
        }

        if (mode == Mode.QWERTZ) {
            addRow(r++, "qwertzuiop", topRowHints, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
            float row2Inset = split ? 0f : widthPx * 0.05f;
            addRow(r++, "asdfghjkl", "ä       ö", x0 + row2Inset, x0 + widthPx - row2Inset, rowH, padX, padY, split, x0, halfW, rightStart);
            float y2 = r * rowH;
            float fnW = split ? halfW * 0.22f : colW10 * 1.42f;
            float row2Pad = split ? fnW : colW10 * 1.48f;
            keys.add(new KeySpec(KEYCODE_SHIFT, "", x0 + padX, y2 + padY, x0 + fnW - padX, y2 + rowH - padY));
            addRow(r++, "yxcvbnm", "-!ç:;'?", x0 + row2Pad, x0 + widthPx - row2Pad, rowH, padX, padY, split, x0, halfW, rightStart);
            keys.add(new KeySpec(KEYCODE_BACKSPACE, "", x0 + widthPx - fnW + padX, y2 + padY, x0 + widthPx - padX, y2 + rowH - padY));
            addBottomRow(x0, widthPx, r, rowH, padX, padY, colW10, "?123", split, halfW, rightStart);
            return;
        }

        // Default QWERTY
        addRow(r++, "qwertyuiop", topRowHints, x0, x0 + widthPx, rowH, padX, padY, split, x0, halfW, rightStart);
        float row2Inset = split ? 0f : widthPx * 0.05f;
        addRow(r++, "asdfghjkl", "à       ", x0 + row2Inset, x0 + widthPx - row2Inset, rowH, padX, padY, split, x0, halfW, rightStart);
        float y2 = r * rowH;
        float fnW = split ? halfW * 0.22f : colW10 * 1.42f;
        float row2Pad = split ? fnW : colW10 * 1.48f;
        keys.add(new KeySpec(KEYCODE_SHIFT, "", x0 + padX, y2 + padY, x0 + fnW - padX, y2 + rowH - padY));
        addRow(r++, "zxcvbnm", "-!ç:;'?", x0 + row2Pad, x0 + widthPx - row2Pad, rowH, padX, padY, split, x0, halfW, rightStart);
        keys.add(new KeySpec(KEYCODE_BACKSPACE, "", x0 + widthPx - fnW + padX, y2 + padY, x0 + widthPx - padX, y2 + rowH - padY));
        addBottomRow(x0, widthPx, r, rowH, padX, padY, colW10, "?123", split, halfW, rightStart);
    }

    private static char arabicPunct(char c) {
        return switch (c) {
            case ',' -> ARABIC_COMMA;
            case '?' -> '\u061F';
            case ';' -> '\u061B';
            default -> c;
        };
    }

    private void addBottomRow(float x0, float widthPx, int rowIndex, float rowH, float padX, float padY,
                              float colW10, String modeLabel, boolean split, float halfW, float rightStart) {
        float y3 = rowIndex * rowH;
        float top = y3 + padY;
        float bottom = y3 + rowH - padY;
        char left = arabic() ? arabicPunct(leftOfSpace) : leftOfSpace;
        char right = arabic() ? arabicPunct(rightOfSpace) : rightOfSpace;
        if (split) {
            float lw = halfW;
            keys.add(new KeySpec(KEYCODE_GLISS, "", x0 + padX, top, x0 + lw * 0.22f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_SYMBOLS, modeLabel, x0 + lw * 0.22f + padX, top, x0 + lw * 0.46f - padX, bottom));
            char sepLeft = fieldKind == FieldKind.TEXT ? left : (fieldKind == FieldKind.EMAIL ? '@' : '/');
            keys.add(new KeySpec(sepLeft, String.valueOf(sepLeft), x0 + lw * 0.46f + padX, top, x0 + lw * 0.62f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_SPACE, "", x0 + lw * 0.62f + padX, top, x0 + lw - padX, bottom));

            float rx = rightStart;
            keys.add(new KeySpec(KEYCODE_SPACE, "", rx + padX, top, rx + lw * 0.48f - padX, bottom));
            KeySpec rightKey = new KeySpec(right, String.valueOf(right), rx + lw * 0.48f + padX, top, rx + lw * 0.68f - padX, bottom);
            if (mode == Mode.ARABIC) {
                rightKey.popup = HARAKAT + (right == '.' ? "؟" : right == '؟' ? "." : "");
            }
            keys.add(rightKey);
            keys.add(new KeySpec(KEYCODE_ENTER, "", rx + lw * 0.68f + padX, top, rx + lw - padX, bottom));
            return;
        }
        keys.add(new KeySpec(KEYCODE_GLISS, "", x0 + padX, top, x0 + colW10 * 1.15f - padX, bottom));
        if (fieldKind == FieldKind.TEXT) {
            keys.add(new KeySpec(KEYCODE_SYMBOLS, modeLabel, x0 + colW10 * 1.15f + padX, top, x0 + colW10 * 2.45f - padX, bottom));
            // Arabic: the comma and question mark face the other way (، ؟).
            keys.add(new KeySpec(left, String.valueOf(left), x0 + colW10 * 2.45f + padX, top, x0 + colW10 * 3.3f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_SPACE, "", x0 + colW10 * 3.3f + padX, top, x0 + widthPx - colW10 * 2.35f - padX, bottom));
            KeySpec rightKey = new KeySpec(right, String.valueOf(right), x0 + widthPx - colW10 * 2.35f + padX, top,
                    x0 + widthPx - colW10 * 1.5f - padX, bottom);
            if (mode == Mode.ARABIC) {
                // As on Gboard: holding it offers the harakat, then the other end-of-sentence marks.
                rightKey.popup = HARAKAT + (right == '.' ? "؟" : right == '؟' ? "." : "");
            }
            keys.add(rightKey);
        } else {
            // Addresses: "@" (e-mail) or "/" (web) instead of the comma, ".com" right of the period.
            char sep = fieldKind == FieldKind.EMAIL ? '@' : '/';
            keys.add(new KeySpec(KEYCODE_SYMBOLS, modeLabel, x0 + colW10 * 1.15f + padX, top, x0 + colW10 * 2.3f - padX, bottom));
            keys.add(new KeySpec(sep, String.valueOf(sep), x0 + colW10 * 2.3f + padX, top, x0 + colW10 * 3.15f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_SPACE, "", x0 + colW10 * 3.15f + padX, top, x0 + widthPx - colW10 * 3.6f - padX, bottom));
            keys.add(new KeySpec('.', ".", x0 + widthPx - colW10 * 3.6f + padX, top, x0 + widthPx - colW10 * 2.8f - padX, bottom));
            keys.add(new KeySpec(KEYCODE_DOMAIN, ".com", x0 + widthPx - colW10 * 2.8f + padX, top, x0 + widthPx - colW10 * 1.5f - padX, bottom));
        }
        keys.add(new KeySpec(KEYCODE_ENTER, "", x0 + widthPx - colW10 * 1.5f + padX, top, x0 + widthPx - padX, bottom));
    }

    private void addRow(int rowIndex, String chars, String hints, float startX, float endX, float rowH, float padX, float padY,
                        boolean split, float boxX0, float halfW, float rightStart) {
        int n = chars.length();
        float y = rowIndex * rowH;
        if (!split || n < 4) {
            float keyW = (endX - startX) / n;
            for (int i = 0; i < n; i++) {
                char c = chars.charAt(i);
                String h = (hints != null && i < hints.length() && hints.charAt(i) != ' ')
                        ? String.valueOf(hints.charAt(i)) : null;
                float l = startX + i * keyW + padX;
                float r = startX + (i + 1) * keyW - padX;
                keys.add(new KeySpec(c, String.valueOf(c), h, l, y + padY, r, y + rowH - padY));
            }
            return;
        }
        int leftN = (n + 1) / 2;
        int rightN = n - leftN;
        float leftEnd = boxX0 + halfW;
        float rightEnd = rightStart + halfW - (startX - boxX0);
        float lKeyW = (leftEnd - startX) / leftN;
        float rKeyW = (rightEnd - rightStart) / rightN;
        for (int i = 0; i < n; i++) {
            char c = chars.charAt(i);
            String h = (hints != null && i < hints.length() && hints.charAt(i) != ' ')
                    ? String.valueOf(hints.charAt(i)) : null;
            float l, r;
            if (i < leftN) {
                l = startX + i * lKeyW + padX;
                r = startX + (i + 1) * lKeyW - padX;
            } else {
                int j = i - leftN;
                l = rightStart + j * rKeyW + padX;
                r = rightStart + (j + 1) * rKeyW - padX;
            }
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

    /**
     * Context-aware tap lookup: when {@code validCharMask} is non-zero (bits 0..25 for 'a'..'z'),
     * an edge tap landing on an invalid letter snaps to a nearby valid next letter—unless the
     * tapped key itself is valid or two valid letters are comparably close.
     */
    public KeySpec findKeyAt(float x, float y, int validCharMask) {
        KeySpec base = findKeyAt(x, y);
        if (validCharMask == 0 || base == null || base.code < 'a' || base.code > 'z') {
            return base;
        }
        int baseBit = 1 << (base.code - 'a');
        if ((validCharMask & baseBit) != 0) {
            return base;  // tapped key is already a valid next letter: never override
        }
        float keyW = base.right - base.left;
        float expandR = keyW * 0.42f;
        float maxDsq = expandR * expandR;
        KeySpec bestValid = null;
        float bestDsq = Float.MAX_VALUE;
        float secondDsq = Float.MAX_VALUE;
        for (int i = 0; i < keys.size(); i++) {
            KeySpec k = keys.get(i);
            if (k.code < 'a' || k.code > 'z') continue;
            if ((validCharMask & (1 << (k.code - 'a'))) == 0) continue;
            float dx = Math.max(0f, Math.max(k.left - x, x - k.right));
            float dy = Math.max(0f, Math.max(k.top - y, y - k.bottom));
            float dsq = dx * dx + dy * dy;
            if (dsq > maxDsq) continue;
            if (dsq < bestDsq) {
                secondDsq = bestDsq;
                bestDsq = dsq;
                bestValid = k;
            } else if (dsq < secondDsq) {
                secondDsq = dsq;
            }
        }
        if (bestValid == null) {
            return base;
        }
        // If two valid letters are both close (e.g. 'a' and 'z' next to each other), don't guess.
        if (secondDsq < Float.MAX_VALUE && bestDsq >= secondDsq * 0.55f) {
            return base;
        }
        return bestValid;
    }
}
