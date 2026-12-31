package io.github.dizi0.gliss.prefs;

import android.content.Context;
import android.graphics.Color;

import io.github.dizi0.gliss.R;

/**
 * Built-in visual themes for the keyboard surface, keys, and swipe trail.
 */
public enum KeyboardTheme {
    // Each look exists in dark and in light; the trail is the only strong colour on the board.
    BLACK(R.string.theme_black, 0xFF000000, 0xFF262626, 0xFF141414, 0xFFFFFFFF, 0xFF9A9A9A, 0xFFFFFFFF, 0.35f, 0),
    WHITE(R.string.theme_white, 0xFFD9D9D9, 0xFFFFFFFF, 0xFFC4C4C4, 0xFF000000, 0xFF5E5E5E, 0xFF000000, 0.36f, 0),
    HIGHLIGHTER_DARK(R.string.theme_highlighter_dark,
            0xFF1A1A1A, 0xFF333333, 0xFF262626, 0xFFFFFFFF, 0xFFA6A6A6, 0xFFFFE100, 0.38f, 0),
    HIGHLIGHTER_LIGHT(R.string.theme_highlighter_light,
            0xFFDEDEDE, 0xFFFFFFFF, 0xFFCACACA, 0xFF111111, 0xFF5E5E5E, 0xFFFFE100, 0.85f, 0),
    RETRO_DARK(R.string.theme_retro_dark,
            0xFF1F1E1C, 0xFF45433F, 0xFF2E2D2A, 0xFFF2EFE6, 0xFFBAB6AB, 0xFFC9394A, 0.72f, 0xFFE3DFD3),
    RETRO_LIGHT(R.string.theme_retro_light,
            0xFFB9B5A8, 0xFFEFECE2, 0xFF98948A, 0xFF1E1D1A, 0xFF5F5C53, 0xFFA8283A, 0.60f, 0xFF3A3834),
    BOTTLE_DARK(R.string.theme_bottle_dark,
            0xFF0C2E22, 0xFF1A4A39, 0xFF123A2C, 0xFFF6F1DF, 0xFF9DBBAA, 0xFFF6F1DF, 0.25f, 0),
    /** Light keys on a dark green board: what is written on the board itself is cream. */
    BOTTLE_LIGHT(R.string.theme_bottle_light,
            0xFF1F5A45, 0xFFF6F1DF, 0xFFD3CFB6, 0xFF0C2E22, 0xFF55644F, 0xFF7DB892, 0.85f, 0xFF0C2E22) {
        @Override
        void onBoard() {
            boardTextColor = 0xFFF6F1DF;
            boardHintColor = 0xFFBFD3C2;
        }
    },
    /** Android 12+ dynamic wallpaper palette (black on older Android). */
    MATERIAL_YOU("Material You"),
    /** The user's own colours: filled in from the preferences by {@link KeyboardPreferences#getTheme()}. */
    CUSTOM("Personnalisé");

    public final String displayName;

    /** Name shown to the user: the built-in themes keep their own names, "custom" is translated. */
    public String label(Context context) {
        if (nameRes != 0) return context.getString(nameRes);
        return this == CUSTOM ? context.getString(R.string.theme_custom) : displayName;
    }

    public int boardBgColor;
    public int barBgColor;
    public int keyBgColor;
    public int fnKeyBgColor;
    public int keyTextColor;
    public int hintTextColor;
    public int defaultTrailColor;
    /** Text written on the board or the bar, outside the keys. */
    public int boardTextColor;
    public int boardHintColor;
    /** How much of its colour the trail keeps, behind the letters: 1 is solid. */
    private final float trailStrength;
    /** Enter key; 0: the accent. */
    private final int enterColor;
    private final int nameRes;

    KeyboardTheme(int nameRes, int board, int key, int fnKey, int text, int hint, int trail,
                  float trailStrength, int enterColor) {
        this.displayName = name();
        this.nameRes = nameRes;
        this.boardBgColor = board;
        this.barBgColor = board;
        this.keyBgColor = key;
        this.fnKeyBgColor = fnKey;
        this.keyTextColor = text;
        this.hintTextColor = hint;
        this.defaultTrailColor = trail;
        this.trailStrength = trailStrength;
        this.enterColor = enterColor;
        onBoard();
    }

    /** A theme whose colours come later; until then, those of {@link #BLACK}. */
    KeyboardTheme(String displayName) {
        this.displayName = displayName;
        this.boardBgColor = 0xFF000000;
        this.barBgColor = 0xFF000000;
        this.keyBgColor = 0xFF262626;
        this.fnKeyBgColor = 0xFF141414;
        this.keyTextColor = 0xFFFFFFFF;
        this.hintTextColor = 0xFF9A9A9A;
        this.defaultTrailColor = 0xFFFFFFFF;
        this.trailStrength = 0.6f;
        this.enterColor = 0;
        this.nameRes = 0;
        onBoard();
    }

    /** Sets the colours of what is written on the board: those of the keys, unless a theme says otherwise. */
    void onBoard() {
        boardTextColor = keyTextColor;
        boardHintColor = hintTextColor;
    }

    /** The trail as drawn: solid, so its overlapping strokes do not show, and calm enough to read through. */
    public int trailOnKeys(int trail) {
        return blend(keyBgColor, trail, trailStrength);
    }

    public int enterColor(int accent) {
        return enterColor != 0 ? enterColor : accent;
    }

    /** The same look for the other half of the day; null when there is none. */
    public KeyboardTheme otherHalf() {
        return switch (this) {
            case BLACK -> WHITE;
            case WHITE -> BLACK;
            case HIGHLIGHTER_DARK -> HIGHLIGHTER_LIGHT;
            case HIGHLIGHTER_LIGHT -> HIGHLIGHTER_DARK;
            case RETRO_DARK -> RETRO_LIGHT;
            case RETRO_LIGHT -> RETRO_DARK;
            case BOTTLE_DARK -> BOTTLE_LIGHT;
            case BOTTLE_LIGHT -> BOTTLE_DARK;
            default -> null;
        };
    }

    /**
     * Sets the custom theme from four chosen colours; the others are derived from them
     * (suggestion bar, function keys, small hint characters).
     */
    public void setCustomColors(int board, int key, int text, int accent) {
        if (this != CUSTOM) return;
        boardBgColor = board;
        keyBgColor = key;
        keyTextColor = text;
        defaultTrailColor = accent;
        barBgColor = board;
        int lifted = blend(key, isLightColor(key) ? Color.BLACK : Color.WHITE, 0.16f);
        fnKeyBgColor = blend(lifted, accent, 0.08f);
        hintTextColor = blend(text, key, 0.45f);
        onBoard();
        boardTextColor = readable(text, board, onColor(board));
        boardHintColor = blend(boardTextColor, board, 0.4f);
    }

    /** Populates {@link #MATERIAL_YOU} from Android 12+ system wallpaper colours. */
    public void resolveSystemColors(Context ctx, boolean dark) {
        if (this != MATERIAL_YOU || ctx == null || android.os.Build.VERSION.SDK_INT < 31) return;
        if (dark) {
            boardBgColor = ctx.getColor(android.R.color.system_neutral1_900);
            keyBgColor = ctx.getColor(android.R.color.system_neutral1_800);
            int accent = ctx.getColor(android.R.color.system_accent1_200);
            defaultTrailColor = accent;
            barBgColor = boardBgColor;
            fnKeyBgColor = blend(ctx.getColor(android.R.color.system_neutral2_700), accent, 0.10f);
            keyTextColor = ctx.getColor(android.R.color.system_neutral1_50);
            hintTextColor = ctx.getColor(android.R.color.system_neutral2_200);
        } else {
            boardBgColor = ctx.getColor(android.R.color.system_neutral1_100);
            keyBgColor = ctx.getColor(android.R.color.system_neutral1_0);
            int accent = ctx.getColor(android.R.color.system_accent1_600);
            defaultTrailColor = accent;
            barBgColor = boardBgColor;
            fnKeyBgColor = blend(ctx.getColor(android.R.color.system_neutral2_200), accent, 0.08f);
            keyTextColor = ctx.getColor(android.R.color.system_neutral1_900);
            hintTextColor = ctx.getColor(android.R.color.system_neutral2_600);
        }
        onBoard();
    }

    /** Light keys: a theme for the day. */
    public boolean isLight() {
        return isLightColor(keyBgColor);
    }

    public static boolean isLightColor(int c) {
        double l = 0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c);
        return l > 150;
    }

    /** Black or white, whichever reads best on this colour. */
    public static int onColor(int fill) {
        int ink = 0xFF0D1117;
        return contrast(ink, fill) >= contrast(Color.WHITE, fill) ? ink : Color.WHITE;
    }

    /** This colour if it can be read on this background, the other one if not. */
    public static int readable(int color, int background, int otherwise) {
        return contrast(color, background) >= 3 ? color : otherwise;
    }

    /** WCAG contrast ratio, 1 to 21. */
    public static double contrast(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(int c) {
        return 0.2126 * linear(Color.red(c)) + 0.7152 * linear(Color.green(c)) + 0.0722 * linear(Color.blue(c));
    }

    private static double linear(int channel) {
        double v = channel / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    public static int blend(int a, int b, float t) {
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    public static KeyboardTheme fromName(String name) {
        if (name != null) {
            for (KeyboardTheme t : values()) {
                if (t.name().equalsIgnoreCase(name)) {
                    return t;
                }
            }
            if (name.equalsIgnoreCase("LIGHT_FROST")) return WHITE;  // removed, like the other first themes
        }
        return BLACK;
    }
}
