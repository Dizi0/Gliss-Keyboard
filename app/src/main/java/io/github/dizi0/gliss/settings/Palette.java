package io.github.dizi0.gliss.settings;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;

/** Colours of the settings app: light or dark, with the keyboard's own accent. */
final class Palette {

    final boolean dark;
    final int bg;
    final int surface;
    final int surface2;
    final int stroke;
    final int text;
    final int text2;
    final int accent;
    final int onAccent;
    final int accentSoft;  // behind an icon, a selected row
    final int success;

    static Palette of(Context context, KeyboardPreferences prefs) {
        return new Palette(isDark(context, prefs), prefs.getEffectiveTrailColor());
    }

    static boolean isDark(Context context, KeyboardPreferences prefs) {
        return switch (prefs.getAppLook()) {
            case LIGHT -> false;
            case DARK -> true;
            case PHONE -> (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
        };
    }

    Palette(boolean dark, int keyboardAccent) {
        this.dark = dark;
        bg = Color.parseColor(dark ? "#0E1117" : "#F1F3F8");
        surface = Color.parseColor(dark ? "#171C24" : "#FFFFFF");
        surface2 = Color.parseColor(dark ? "#232A35" : "#E6EAF1");
        stroke = Color.parseColor(dark ? "#2A323E" : "#DCE2EA");
        text = Color.parseColor(dark ? "#E9EDF3" : "#161B22");
        text2 = Color.parseColor(dark ? "#93A0B2" : "#566273");
        success = Color.parseColor(dark ? "#3DD68C" : "#187A4B");
        // Any colour can be picked for the trail: kept readable as text on both backgrounds.
        int a = keyboardAccent | 0xFF000000;
        for (int i = 0; i < 20 && Math.min(contrast(a, surface), contrast(a, bg)) < 4.5; i++) {
            a = KeyboardTheme.blend(a, dark ? Color.WHITE : Color.BLACK, 0.1f);
        }
        accent = a;
        onAccent = contrast(a, Color.WHITE) >= 4.5 ? Color.WHITE : Color.parseColor("#0B1018");
        accentSoft = KeyboardTheme.blend(surface, a, dark ? 0.16f : 0.10f);
    }

    boolean sameAs(Palette o) {
        return dark == o.dark && accent == o.accent;
    }

    /** WCAG contrast ratio, 1 to 21. */
    static double contrast(int a, int b) {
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
}
