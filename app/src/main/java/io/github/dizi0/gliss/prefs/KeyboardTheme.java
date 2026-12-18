package io.github.dizi0.gliss.prefs;

import android.content.Context;
import android.graphics.Color;

import io.github.dizi0.gliss.R;

/**
 * Built-in visual themes for the keyboard surface, keys, and swipe trail.
 */
public enum KeyboardTheme {
    OBSIDIAN_BLUE(
            "Obsidian Blue",
            Color.parseColor("#121418"),
            Color.parseColor("#1B1D22"),
            Color.parseColor("#2B2F38"),
            Color.parseColor("#3D4350"),
            Color.parseColor("#F1F3F5"),
            Color.parseColor("#8A92A0"),
            Color.parseColor("#5CA8FF")),
    DRAGON_CLASSIC(
            "Dragon Classic",
            Color.parseColor("#161618"),
            Color.parseColor("#1F2024"),
            Color.parseColor("#2E3036"),
            Color.parseColor("#444750"),
            Color.parseColor("#F5F5F7"),
            Color.parseColor("#9DA2AE"),
            Color.parseColor("#FF5722")),
    AMOLED_BLACK(
            "AMOLED Pure Black",
            Color.parseColor("#000000"),
            Color.parseColor("#0A0A0C"),
            Color.parseColor("#16181D"),
            Color.parseColor("#282C34"),
            Color.parseColor("#FFFFFF"),
            Color.parseColor("#7C8494"),
            Color.parseColor("#00E5FF")),
    MATERIAL_SLATE(
            "Material Slate",
            Color.parseColor("#1E222A"),
            Color.parseColor("#252A34"),
            Color.parseColor("#323946"),
            Color.parseColor("#465062"),
            Color.parseColor("#ECEFF4"),
            Color.parseColor("#9AA5B8"),
            Color.parseColor("#B48EAD")),
    LIGHT_FROST(
            "Light Frost",
            Color.parseColor("#DCE1E8"),
            Color.parseColor("#E7EBF0"),
            Color.parseColor("#FFFFFF"),
            Color.parseColor("#C6CFDC"),
            Color.parseColor("#1B1F26"),
            Color.parseColor("#687282"),
            Color.parseColor("#1A73E8")),
    /** Android 12+ dynamic wallpaper palette (falls back to Obsidian Blue on older Android). */
    MATERIAL_YOU(
            "Material You",
            Color.parseColor("#121418"),
            Color.parseColor("#1B1D22"),
            Color.parseColor("#2B2F38"),
            Color.parseColor("#3D4350"),
            Color.parseColor("#F1F3F5"),
            Color.parseColor("#8A92A0"),
            Color.parseColor("#5CA8FF")),
    /** The user's own colours: filled in from the preferences by {@link KeyboardPreferences#getTheme()}. */
    CUSTOM(
            "Personnalisé",
            Color.parseColor("#121418"),
            Color.parseColor("#1B1D22"),
            Color.parseColor("#2B2F38"),
            Color.parseColor("#3D4350"),
            Color.parseColor("#F1F3F5"),
            Color.parseColor("#8A92A0"),
            Color.parseColor("#5CA8FF"));

    public final String displayName;

    /** Name shown to the user: the built-in themes keep their own names, "custom" is translated. */
    public String label(Context context) {
        return this == CUSTOM ? context.getString(R.string.theme_custom) : displayName;
    }

    public int boardBgColor;
    public int barBgColor;
    public int keyBgColor;
    public int fnKeyBgColor;
    public int keyTextColor;
    public int hintTextColor;
    public int defaultTrailColor;

    KeyboardTheme(
            String displayName,
            int boardBgColor,
            int barBgColor,
            int keyBgColor,
            int fnKeyBgColor,
            int keyTextColor,
            int hintTextColor,
            int defaultTrailColor) {
        this.displayName = displayName;
        this.boardBgColor = boardBgColor;
        this.barBgColor = barBgColor;
        this.keyBgColor = keyBgColor;
        this.fnKeyBgColor = fnKeyBgColor;
        this.keyTextColor = keyTextColor;
        this.hintTextColor = hintTextColor;
        this.defaultTrailColor = defaultTrailColor;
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
        barBgColor = blend(board, key, 0.35f);
        int lifted = blend(key, isLightColor(key) ? Color.BLACK : Color.WHITE, 0.16f);
        fnKeyBgColor = blend(lifted, accent, 0.08f);
        hintTextColor = blend(text, key, 0.45f);
    }

    /** Populates {@link #MATERIAL_YOU} from Android 12+ system wallpaper colours. */
    public void resolveSystemColors(Context ctx) {
        if (this != MATERIAL_YOU || ctx == null || android.os.Build.VERSION.SDK_INT < 31) return;
        int nightMask = ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        boolean dark = nightMask == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            boardBgColor = ctx.getColor(android.R.color.system_neutral1_900);
            keyBgColor = ctx.getColor(android.R.color.system_neutral1_800);
            int accent = ctx.getColor(android.R.color.system_accent1_200);
            defaultTrailColor = accent;
            barBgColor = blend(boardBgColor, keyBgColor, 0.40f);
            fnKeyBgColor = blend(ctx.getColor(android.R.color.system_neutral2_700), accent, 0.10f);
            keyTextColor = ctx.getColor(android.R.color.system_neutral1_50);
            hintTextColor = ctx.getColor(android.R.color.system_neutral2_200);
        } else {
            boardBgColor = ctx.getColor(android.R.color.system_neutral1_100);
            keyBgColor = ctx.getColor(android.R.color.system_neutral1_0);
            int accent = ctx.getColor(android.R.color.system_accent1_600);
            defaultTrailColor = accent;
            barBgColor = blend(boardBgColor, keyBgColor, 0.45f);
            fnKeyBgColor = blend(ctx.getColor(android.R.color.system_neutral2_200), accent, 0.08f);
            keyTextColor = ctx.getColor(android.R.color.system_neutral1_900);
            hintTextColor = ctx.getColor(android.R.color.system_neutral2_600);
        }
    }

    /** Light board: softer shadows and brighter key rims. */
    public boolean isLight() {
        return isLightColor(boardBgColor);
    }

    public static boolean isLightColor(int c) {
        double l = 0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c);
        return l > 150;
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
        }
        return OBSIDIAN_BLUE;
    }
}
