package io.github.dizi0.gliss.prefs;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import java.util.Locale;

/**
 * Language of the app's own text (settings, keyboard menus and messages), separate from the
 * writing languages. "" follows the phone; otherwise a language tag from {@link #CHOICES}.
 */
public final class AppLocale {
    public static final String KEY = "app_language";

    /** Selectable app languages: "" (phone language), then each translation shipped in res/values-*. */
    public static final String[] CHOICES = {"", "en", "fr", "ar"};

    private AppLocale() {
    }

    public static String get(Context context) {
        return context.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY, "");
    }

    public static void set(Context context, String tag) {
        context.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY, tag == null ? "" : tag).apply();
    }

    /** Native name of a choice, for the picker ("" is labelled by the caller). */
    public static String nativeName(String tag) {
        Locale l = Locale.forLanguageTag(tag);
        String n = l.getDisplayLanguage(l);
        return n.isEmpty() ? tag : Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    /** Activities: wrap the base context in attachBaseContext. */
    public static Context wrap(Context base) {
        String tag = get(base);
        if (tag.isEmpty()) return base;
        return base.createConfigurationContext(configFor(base, tag));
    }

    /**
     * Views of a long-lived component (the keyboard service): same context, resources in the app
     * language. Called again when the setting changes, since a service keeps its base context.
     */
    public static Context localized(Context base) {
        String tag = get(base);
        if (tag.isEmpty()) return base;
        Resources res = base.createConfigurationContext(configFor(base, tag)).getResources();
        return new ContextWrapper(base) {
            @Override
            public Resources getResources() {
                return res;
            }
        };
    }

    private static Configuration configFor(Context base, String tag) {
        Locale locale = Locale.forLanguageTag(tag);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(new LocaleList(locale));
        } else {
            config.setLocale(locale);
        }
        return config;
    }
}
