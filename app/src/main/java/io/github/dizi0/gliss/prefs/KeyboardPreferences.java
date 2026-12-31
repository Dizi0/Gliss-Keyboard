package io.github.dizi0.gliss.prefs;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import java.util.Locale;

/**
 * Centralized preferences store for keyboard customization, writing language, appearance, and behavior.
 */
public final class KeyboardPreferences {

    public static final String PREFS_NAME = "gliss_prefs";

    private static final String KEY_THEME = "keyboard_theme";
    private static final String KEY_TRAIL_COLOR = "trail_color_override";
    private static final String KEY_HEIGHT_DP = "keyboard_height_dp";
    private static final String KEY_TRAIL_WIDTH_DP = "trail_width_dp";
    private static final String KEY_SHOW_TRAIL = "show_trail";
    private static final String KEY_NUMBER_ROW = "show_number_row";
    private static final String KEY_SHOW_HINTS = "show_key_hints";
    private static final String KEY_HAPTIC_ENABLED = "haptic_enabled";
    private static final String KEY_HAPTIC_MS = "haptic_ms";
    private static final String KEY_AUTO_SPACE = "auto_space";
    private static final String KEY_AUTO_CAP = "auto_cap";
    private static final String KEY_SWIPE_UNDO_BACKSPACE = "swipe_undo_backspace";
    private static final String KEY_GESTURE_LOG = "gesture_log";
    private static final String KEY_LANGUAGE = "writing_language";
    private static final String KEY_BILINGUAL_ALLOWED = "bilingual_allowed";
    private static final String KEY_BILINGUAL_ASKED = "bilingual_asked";
    private static final String KEY_LANGUAGES = "enabled_languages";
    private static final String KEY_LEFT_OF_SPACE = "key_left_of_space";
    private static final String KEY_RIGHT_OF_SPACE = "key_right_of_space";
    private static final String KEY_DOUBLE_SPACE = "double_space_period";
    private static final String KEY_AUTO_CORRECT = "auto_correct";
    private static final String KEY_AUTOFILL = "autofill_in_bar";
    private static final String KEY_ACTIVE = "active_language";
    private static final String KEY_VERSION = "prefs_change_seq";
    private static final String KEY_CUSTOM_COLORS = "custom_colors";
    private static final String KEY_BG_IMAGE = "background_image_seq";
    private static final String KEY_BG_DIM = "background_dim";
    private static final String KEY_HAND_MODE = "hand_mode";
    private static final String KEY_APP_LOOK = "app_look";
    private static final String KEY_KEY_SHAPE = "key_shape";
    private static final String KEY_AUTO_THEME = "auto_theme";
    private static final String KEY_THEME_DAY = "keyboard_theme_day";
    private static final String KEY_THEME_NIGHT = "keyboard_theme_night";
    private static final String KEY_TRAIL_DAY = "trail_color_day";
    private static final String KEY_TRAIL_NIGHT = "trail_color_night";
    private static final String KEY_SOUND = "key_sound";
    private static final String KEY_SOUND_VOLUME = "key_sound_volume";
    private static final String KEY_TUTORIAL_DONE = "tutorial_done";
    /** File (in the app's files dir) holding the keyboard background image. */
    public static final String BACKGROUND_FILE = "keyboard_background.jpg";

    /**
     * Writing language. Like the original Swype: one language at a time by default,
     * with an optional simultaneous bilingual mode (off by default).
     */
    /** A bundled dictionary asset and its language code (fr enables elisions in the decoder). */
    public enum Dictionary {
        FR("lexicon_fr.tsv", "fr"),
        EN("lexicon_en.tsv", "en"),
        AR("lexicon_ar.tsv", "ar"),
        ES("lexicon_es.tsv", "es"),
        DE("lexicon_de.tsv", "de"),
        IT("lexicon_it.tsv", "it"),
        PT("lexicon_pt.tsv", "pt"),
        NL("lexicon_nl.tsv", "nl");

        public final String asset;
        public final String code;

        Dictionary(String asset, String code) {
            this.asset = asset;
            this.code = code;
        }
    }

    public enum LanguageMode {
        FR("Français", "FR", Dictionary.FR),
        EN("English", "EN", Dictionary.EN),
        FR_EN("Français + English", "FR · EN", Dictionary.FR, Dictionary.EN),
        AR("العربية", "AR", Dictionary.AR),
        AR_EG("العربية", "AR", Dictionary.AR),
        AR_LEVANT("العربية", "AR", Dictionary.AR),
        AR_MAGHREB("العربية", "AR", Dictionary.AR),
        ES("Español", "ES", Dictionary.ES),
        DE("Deutsch", "DE", Dictionary.DE),
        IT("Italiano", "IT", Dictionary.IT),
        PT("Português", "PT", Dictionary.PT),
        NL("Nederlands", "NL", Dictionary.NL);

        public final String label;
        public final String shortLabel;
        public final Dictionary[] dictionaries;

        LanguageMode(String label, String shortLabel, Dictionary... dictionaries) {
            this.label = label;
            this.shortLabel = shortLabel;
            this.dictionaries = dictionaries;
        }

        /** Asset with the everyday words of the region, weighted higher than in the dictionary; or null. */
        public String regionalWords() {
            return switch (this) {
                case AR -> "words_ar_gulf.tsv";
                case AR_EG -> "words_ar_eg.tsv";
                case AR_LEVANT -> "words_ar_lev.tsv";
                case AR_MAGHREB -> "words_ar_mgh.tsv";
                default -> null;
            };
        }

        public boolean isBilingual() {
            return this == FR_EN;
        }

        public static LanguageMode fromName(String name, LanguageMode def) {
            if (name != null) {
                for (LanguageMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) {
                        return m;
                    }
                }
            }
            return def;
        }
    }

    private final SharedPreferences prefs;
    private final Context appContext;

    public KeyboardPreferences(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public SharedPreferences raw() {
        return prefs;
    }

    private void bumpSeq(SharedPreferences.Editor ed) {
        ed.putInt(KEY_VERSION, prefs.getInt(KEY_VERSION, 0) + 1);
    }

    public int getChangeSeq() {
        return prefs.getInt(KEY_VERSION, 0);
    }

    /** The letters layout: the active language's (not a separate choice). */
    public QwertyLayoutModel.Mode getDefaultLayout() {
        return getActiveLanguage().layout;
    }

    /** Look of the settings app: like the phone, or always light or dark. */
    public enum AppLook { PHONE, LIGHT, DARK }

    public AppLook getAppLook() {
        try {
            return AppLook.valueOf(prefs.getString(KEY_APP_LOOK, AppLook.PHONE.name()));
        } catch (IllegalArgumentException e) {
            return AppLook.PHONE;
        }
    }

    public void setAppLook(AppLook look) {
        prefs.edit().putString(KEY_APP_LOOK, look.name()).apply();  // the keyboard does not care
    }

    /** How round the corners of the keys are, whatever the theme. */
    public enum KeyShape {
        SQUARE(2f), ROUNDED(7.5f), ROUND(16f);

        public final float radiusDp;

        KeyShape(float radiusDp) {
            this.radiusDp = radiusDp;
        }
    }

    public KeyShape getKeyShape() {
        try {
            return KeyShape.valueOf(prefs.getString(KEY_KEY_SHAPE, KeyShape.ROUNDED.name()));
        } catch (IllegalArgumentException e) {
            return KeyShape.ROUNDED;
        }
    }

    public void setKeyShape(KeyShape shape) {
        SharedPreferences.Editor ed = prefs.edit().putString(KEY_KEY_SHAPE, shape.name());
        bumpSeq(ed);
        ed.apply();
    }

    // One theme for the day and one for the night, or the same all the time.

    /** The half being chosen in the settings (true: night), null outside: the phone's own. */
    private Boolean shownNight;

    public void showThemeOf(Boolean night) {
        shownNight = night;
    }

    public boolean isNight() {
        if (shownNight != null) return shownNight;
        return (appContext.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Until a theme is chosen, the keyboard follows the phone: white by day, black at night. */
    public boolean isAutoTheme() {
        return prefs.getBoolean(KEY_AUTO_THEME, !prefs.contains(KEY_THEME) && !prefs.contains(KEY_TRAIL_COLOR));
    }

    private KeyboardTheme storedTheme() {
        KeyboardTheme untouched = isAutoTheme() && !isNight() ? KeyboardTheme.WHITE : KeyboardTheme.BLACK;
        return KeyboardTheme.fromName(prefs.getString(themeKey(), untouched.name()));
    }

    /** The theme in use keeps its half of the day; the other one gets a theme that suits it. */
    public void setAutoTheme(boolean auto) {
        if (auto == isAutoTheme()) return;
        KeyboardTheme now = getTheme();
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_AUTO_THEME, auto);
        if (!auto) {
            ed.putString(KEY_THEME, now.name());
            copyTrail(ed, trailKey(), KEY_TRAIL_COLOR);
        } else if (!prefs.contains(KEY_THEME_DAY)) {
            boolean both = now == KeyboardTheme.MATERIAL_YOU;  // follows the phone by itself
            boolean light = now.isLight();
            KeyboardTheme other = now.otherHalf();
            if (other == null) other = light ? KeyboardTheme.BLACK : KeyboardTheme.WHITE;
            ed.putString(KEY_THEME_DAY, (light || both ? now : other).name());
            ed.putString(KEY_THEME_NIGHT, (!light || both ? now : other).name());
            copyTrail(ed, KEY_TRAIL_COLOR, light ? KEY_TRAIL_DAY : KEY_TRAIL_NIGHT);
        }
        bumpSeq(ed);
        ed.apply();
    }

    private void copyTrail(SharedPreferences.Editor ed, String from, String to) {
        if (prefs.contains(from)) ed.putInt(to, prefs.getInt(from, 0));
        else ed.remove(to);
    }

    private String themeKey() {
        return !isAutoTheme() ? KEY_THEME : isNight() ? KEY_THEME_NIGHT : KEY_THEME_DAY;
    }

    private String trailKey() {
        return !isAutoTheme() ? KEY_TRAIL_COLOR : isNight() ? KEY_TRAIL_NIGHT : KEY_TRAIL_DAY;
    }

    public boolean isKeySound() {
        return prefs.getBoolean(KEY_SOUND, false);
    }

    public void setKeySound(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_SOUND, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    /** In percent. */
    public int getKeySoundVolume() {
        return Math.max(5, Math.min(100, prefs.getInt(KEY_SOUND_VOLUME, 30)));
    }

    public void setKeySoundVolume(int percent) {
        SharedPreferences.Editor ed = prefs.edit().putInt(KEY_SOUND_VOLUME, percent);
        bumpSeq(ed);
        ed.apply();
    }

    /** Someone who had Gliss before the tour existed knows it already. */
    private boolean isUpdated() {
        try {
            PackageInfo p = appContext.getPackageManager().getPackageInfo(appContext.getPackageName(), 0);
            return p.lastUpdateTime != p.firstInstallTime;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public boolean isTutorialDone() {
        return prefs.getBoolean(KEY_TUTORIAL_DONE, isUpdated());
    }

    public void setTutorialDone(boolean done) {
        prefs.edit().putBoolean(KEY_TUTORIAL_DONE, done).apply();
    }

    public KeyboardTheme getTheme() {
        KeyboardTheme t = storedTheme();
        if (t == KeyboardTheme.CUSTOM) {
            int[] c = getCustomColors();
            t.setCustomColors(c[0], c[1], c[2], c[3]);
        } else if (t == KeyboardTheme.MATERIAL_YOU) {
            t.resolveSystemColors(appContext, isNight());
        }
        return t;
    }

    public boolean hasCustomColors() {
        return prefs.contains(KEY_CUSTOM_COLORS);
    }

    /** Board, keys, letters, accent. Until the user picks, those of the theme in use. */
    public int[] getCustomColors() {
        String s = prefs.getString(KEY_CUSTOM_COLORS, null);
        if (s != null) {
            String[] parts = s.split(",");
            if (parts.length == 4) {
                try {
                    int[] c = new int[4];
                    for (int i = 0; i < 4; i++) c[i] = (int) Long.parseLong(parts[i].trim(), 16);
                    return c;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        KeyboardTheme base = storedTheme();
        if (base == KeyboardTheme.CUSTOM) base = KeyboardTheme.BLACK;
        return new int[] {base.boardBgColor, base.keyBgColor, base.keyTextColor,
                prefs.getInt(trailKey(), base.defaultTrailColor)};
    }

    public void setCustomColors(int[] c) {
        String s = Integer.toHexString(c[0]) + "," + Integer.toHexString(c[1]) + ","
                + Integer.toHexString(c[2]) + "," + Integer.toHexString(c[3]);
        SharedPreferences.Editor ed = prefs.edit()
                .putString(KEY_CUSTOM_COLORS, s)
                .putString(themeKey(), KeyboardTheme.CUSTOM.name())
                .remove(trailKey());
        bumpSeq(ed);
        ed.apply();
    }

    /** 0 = no background image; otherwise changes each time a new image is chosen. */
    public int getBackgroundImageSeq() {
        return prefs.getInt(KEY_BG_IMAGE, 0);
    }

    public void setBackgroundImageSeq(int seq) {
        SharedPreferences.Editor ed = prefs.edit().putInt(KEY_BG_IMAGE, seq);
        bumpSeq(ed);
        ed.apply();
    }

    /** How much the board colour veils the image, in percent. */
    public int getBackgroundDim() {
        return Math.max(0, Math.min(90, prefs.getInt(KEY_BG_DIM, 40)));
    }

    public void setBackgroundDim(int percent) {
        SharedPreferences.Editor ed = prefs.edit().putInt(KEY_BG_DIM, percent);
        bumpSeq(ed);
        ed.apply();
    }

    public void setTheme(KeyboardTheme theme) {
        SharedPreferences.Editor ed = prefs.edit()
                .putString(themeKey(), theme.name())
                .remove(trailKey());
        // First choice while following the phone: the other half of the day gets the same look.
        String otherKey = isNight() ? KEY_THEME_DAY : KEY_THEME_NIGHT;
        if (isAutoTheme() && !prefs.contains(otherKey) && theme.otherHalf() != null && theme.isLight() != isNight()) {
            ed.putString(otherKey, theme.otherHalf().name());
        }
        bumpSeq(ed);
        ed.apply();
    }

    public int getEffectiveTrailColor() {
        KeyboardTheme theme = getTheme();
        return prefs.getInt(trailKey(), theme.defaultTrailColor);
    }

    public void setTrailColorOverride(int color) {
        SharedPreferences.Editor ed = prefs.edit().putInt(trailKey(), color);
        bumpSeq(ed);
        ed.apply();
    }

    public int getKeyboardHeightDp() {
        return Math.max(180, Math.min(320, prefs.getInt(KEY_HEIGHT_DP, 240)));
    }

    public void setKeyboardHeightDp(int dp) {
        SharedPreferences.Editor ed = prefs.edit().putInt(KEY_HEIGHT_DP, Math.max(180, Math.min(320, dp)));
        bumpSeq(ed);
        ed.apply();
    }

    public int getTrailWidthDp() {
        return Math.max(2, Math.min(14, prefs.getInt(KEY_TRAIL_WIDTH_DP, 6)));
    }

    public void setTrailWidthDp(int dp) {
        SharedPreferences.Editor ed = prefs.edit().putInt(KEY_TRAIL_WIDTH_DP, Math.max(2, Math.min(14, dp)));
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isShowTrail() {
        return prefs.getBoolean(KEY_SHOW_TRAIL, true);
    }

    public void setShowTrail(boolean show) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_SHOW_TRAIL, show);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isShowNumberRow() {
        return prefs.getBoolean(KEY_NUMBER_ROW, false);
    }

    public void setShowNumberRow(boolean show) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_NUMBER_ROW, show);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isShowKeyHints() {
        return prefs.getBoolean(KEY_SHOW_HINTS, true);
    }

    public void setShowKeyHints(boolean show) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_SHOW_HINTS, show);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isHapticEnabled() {
        return prefs.getBoolean(KEY_HAPTIC_ENABLED, true);
    }

    public void setHapticEnabled(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_HAPTIC_ENABLED, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    public int getHapticDurationMs() {
        return Math.max(4, Math.min(50, prefs.getInt(KEY_HAPTIC_MS, 14)));
    }

    public void setHapticDurationMs(int ms) {
        SharedPreferences.Editor ed = prefs.edit().putInt(KEY_HAPTIC_MS, Math.max(4, Math.min(50, ms)));
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isAutoSpace() {
        return prefs.getBoolean(KEY_AUTO_SPACE, true);
    }

    public void setAutoSpace(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_AUTO_SPACE, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    /** Characters a key beside the space bar can type. */
    public static final char[] SIDE_KEY_CHOICES = {',', '.', '?', '!', (char) 39, ';', ':', '-'};

    public char getLeftOfSpace() {
        return sideKey(KEY_LEFT_OF_SPACE, ',');
    }

    public char getRightOfSpace() {
        return sideKey(KEY_RIGHT_OF_SPACE, '.');
    }

    private char sideKey(String key, char def) {
        String s = prefs.getString(key, null);
        return s != null && s.length() == 1 ? s.charAt(0) : def;
    }

    public void setSideKeys(char left, char right) {
        SharedPreferences.Editor ed = prefs.edit()
                .putString(KEY_LEFT_OF_SPACE, String.valueOf(left))
                .putString(KEY_RIGHT_OF_SPACE, String.valueOf(right));
        bumpSeq(ed);
        ed.apply();
    }

    /** Two quick spaces after a word type ". " (as on Swype). */
    /** Space after an unknown typed word replaces it by the clear correction ("znsemble" -> ensemble). */
    /** The password manager's logins in the bar (Android 11 and later). */
    public boolean isAutofillInBar() {
        return prefs.getBoolean(KEY_AUTOFILL, true);
    }

    public void setAutofillInBar(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_AUTOFILL, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isAutoCorrect() {
        return prefs.getBoolean(KEY_AUTO_CORRECT, true);
    }

    public void setAutoCorrect(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_AUTO_CORRECT, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isDoubleSpacePeriod() {
        return prefs.getBoolean(KEY_DOUBLE_SPACE, true);
    }

    public void setDoubleSpacePeriod(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_DOUBLE_SPACE, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isAutoCap() {
        return prefs.getBoolean(KEY_AUTO_CAP, true);
    }

    public void setAutoCap(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_AUTO_CAP, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isSwipeUndoBackspace() {
        return prefs.getBoolean(KEY_SWIPE_UNDO_BACKSPACE, true);
    }

    public void setSwipeUndoBackspace(boolean enabled) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_SWIPE_UNDO_BACKSPACE, enabled);
        bumpSeq(ed);
        ed.apply();
    }

    /** Opt-in journal of the user's real gestures (see GestureLog). Off by default. */
    public boolean isGestureLog() {
        return prefs.getBoolean(KEY_GESTURE_LOG, false);
    }

    public void setGestureLog(boolean enabled) {
        prefs.edit().putBoolean(KEY_GESTURE_LOG, enabled).apply();
    }

    // ------------------------------------------------------------------------------------------
    // Languages: the user enables languages (each with its own layout), the keyboard writes in one
    // of them at a time ("active"), or in French + English at once when that is allowed.
    // ------------------------------------------------------------------------------------------

    /** An entry of the keyboard's language menu: a language tag, or "fr-FR+en-US" for both. */
    public static final class LanguageChoice {
        public final String id;
        public final String label;

        LanguageChoice(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    private static boolean systemIsFrench() {
        return "fr".equalsIgnoreCase(Locale.getDefault().getLanguage());
    }

    /** Enabled languages, in the user's order (at least one, all with a dictionary). */
    public java.util.List<Language> getEnabledLanguages() {
        java.util.List<Language> out = new java.util.ArrayList<>();
        String saved = prefs.getString(KEY_LANGUAGES, null);
        if (saved != null) {
            for (String tag : saved.split(",")) {
                Language l = Language.fromTag(tag.trim());
                if (l != null && l.isAvailable() && !out.contains(l)) out.add(l);
            }
        }
        if (out.isEmpty()) {
            Language arabic = Language.arabicOf(java.util.Locale.getDefault());
            if (arabic != null) out.add(arabic);
            if (systemIsFrench()) {
                out.add(Language.FR_FR);
                out.add(Language.EN_US);
            } else {
                out.add(Language.EN_US);
                out.add(Language.FR_FR);
            }
        }
        return out;
    }

    public boolean isLanguageEnabled(Language l) {
        return getEnabledLanguages().contains(l);
    }

    /** Adds or removes a language; the last one cannot be removed. */
    public void setLanguageEnabled(Language l, boolean enabled) {
        java.util.List<Language> list = getEnabledLanguages();
        if (enabled && !l.isAvailable()) return;
        if (enabled && !list.contains(l)) list.add(l);
        if (!enabled) {
            if (list.size() <= 1) return;
            list.remove(l);
        }
        StringBuilder sb = new StringBuilder();
        for (Language x : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(x.tag);
        }
        SharedPreferences.Editor ed = prefs.edit().putString(KEY_LANGUAGES, sb.toString());
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isBilingualAllowed() {
        return prefs.getBoolean(KEY_BILINGUAL_ALLOWED, false);
    }

    /** Offer "Français + English" (both dictionaries at once) in the language menu. */
    public void setBilingualAllowed(boolean allowed) {
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_BILINGUAL_ALLOWED, allowed)
                .putBoolean(KEY_BILINGUAL_ASKED, true);
        if (!allowed && isActiveBilingual()) {
            ed.putString(KEY_ACTIVE, getActiveLanguage().tag);
        }
        bumpSeq(ed);
        ed.apply();
    }

    /** Writes in French and English but was never told about doing both at once: worth offering. */
    public boolean shouldOfferBilingual() {
        if (isBilingualAllowed() || prefs.getBoolean(KEY_BILINGUAL_ASKED, false)) return false;
        java.util.List<Language> enabled = getEnabledLanguages();
        return firstEnabled(Dictionary.FR, enabled) != null && firstEnabled(Dictionary.EN, enabled) != null;
    }

    /** Answers {@link #shouldOfferBilingual()}; yes: writes in both from now on. */
    public void answerBilingualOffer(boolean yes) {
        prefs.edit().putBoolean(KEY_BILINGUAL_ASKED, true).apply();
        if (!yes) return;
        setBilingualAllowed(true);
        setActiveId(bilingualId(getEnabledLanguages()));
    }

    private Language firstEnabled(KeyboardPreferences.Dictionary dict, java.util.List<Language> enabled) {
        for (Language l : enabled) {
            if (l.dictionary == dict) return l;
        }
        return null;
    }

    /** French + English entry id, or null when not offered. */
    private String bilingualId(java.util.List<Language> enabled) {
        if (!isBilingualAllowed()) return null;
        Language fr = firstEnabled(Dictionary.FR, enabled);
        Language en = firstEnabled(Dictionary.EN, enabled);
        return fr != null && en != null ? fr.tag + "+" + en.tag : null;
    }

    /** What the keyboard's language menu offers, in order. */
    public java.util.List<LanguageChoice> languageMenu() {
        java.util.List<Language> enabled = getEnabledLanguages();
        java.util.List<LanguageChoice> out = new java.util.ArrayList<>();
        for (Language l : enabled) {
            out.add(new LanguageChoice(l.tag, l.fullName()));
        }
        String both = bilingualId(enabled);
        if (both != null) out.add(new LanguageChoice(both, "Français + English"));
        return out;
    }

    /** The language the keyboard writes in now (menu id). */
    public String getActiveId() {
        java.util.List<LanguageChoice> menu = languageMenu();
        String id = prefs.getString(KEY_ACTIVE, null);
        if (id == null) {
            // From the old FR / EN / FR_EN setting.
            String legacy = prefs.getString(KEY_LANGUAGE, null);
            java.util.List<Language> enabled = getEnabledLanguages();
            if ("FR_EN".equals(legacy)) {
                id = bilingualId(enabled);
            } else if ("EN".equals(legacy)) {
                Language en = firstEnabled(Dictionary.EN, enabled);
                id = en != null ? en.tag : null;
            } else if ("FR".equals(legacy)) {
                Language fr = firstEnabled(Dictionary.FR, enabled);
                id = fr != null ? fr.tag : null;
            }
        }
        for (LanguageChoice c : menu) {
            if (c.id.equals(id)) return id;
        }
        return menu.get(0).id;
    }

    public void setActiveId(String id) {
        if (id == null) return;
        SharedPreferences.Editor ed = prefs.edit().putString(KEY_ACTIVE, id);
        bumpSeq(ed);
        ed.apply();
    }

    public boolean isActiveBilingual() {
        return getActiveId().contains("+");
    }

    /** The active language (the first of the pair when writing in two). */
    public Language getActiveLanguage() {
        return languageOf(getActiveId());
    }

    /** The language behind a menu id (the first of the pair for "fr-FR+en-US"). */
    public Language languageOf(String id) {
        int plus = id.indexOf('+');
        Language l = Language.fromTag(plus >= 0 ? id.substring(0, plus) : id);
        return l != null ? l : getEnabledLanguages().get(0);
    }

    /** Label of the active entry, as in the menu. */
    public String getActiveLabel() {
        String id = getActiveId();
        for (LanguageChoice c : languageMenu()) {
            if (c.id.equals(id)) return c.label;
        }
        return getActiveLanguage().fullName();
    }

    /** Short name for the space bar: "Français", or "Français (Canada)" when several French are on. */
    public String getSpaceLabel() {
        return spaceLabelFor(getActiveId());
    }

    /** Space bar name for a menu id, as {@link #getSpaceLabel()} gives it once that entry is active. */
    public String spaceLabelFor(String id) {
        if (id.contains("+")) return "FR · EN";
        Language a = languageOf(id);
        int same = 0;
        for (Language l : getEnabledLanguages()) {
            if (l.name.equals(a.name)) same++;
        }
        if (a == Language.AR_TASHKEEL) return a.fullName();
        return same > 1 ? a.fullName() : a.name;
    }

    /** Dictionaries to load for the active language. */
    public LanguageMode getLanguageMode() {
        if (isActiveBilingual()) return LanguageMode.FR_EN;
        Language active = getActiveLanguage();
        return switch (active.dictionary) {
            case EN -> LanguageMode.EN;
            case AR -> switch (active) {
                case AR_EG -> LanguageMode.AR_EG;
                case AR_LEVANT -> LanguageMode.AR_LEVANT;
                case AR_MAGHREB -> LanguageMode.AR_MAGHREB;
                default -> LanguageMode.AR;
            };
            case ES -> LanguageMode.ES;
            case DE -> LanguageMode.DE;
            case IT -> LanguageMode.IT;
            case PT -> LanguageMode.PT;
            case NL -> LanguageMode.NL;
            case FR -> LanguageMode.FR;
        };
    }

    /** Speech recognition language. */
    public String speechTag() {
        Language active = getActiveLanguage();
        return active == Language.AR_TASHKEEL ? "ar-SA" : active.tag;
    }

    public boolean isArabicTashkeel() {
        return getActiveLanguage() == Language.AR_TASHKEEL;
    }

    /** Next entry of the language menu (quick switch); returns its label. */
    public String cycleLanguage() {
        java.util.List<LanguageChoice> menu = languageMenu();
        String id = getActiveId();
        int i = 0;
        for (int k = 0; k < menu.size(); k++) {
            if (menu.get(k).id.equals(id)) i = k;
        }
        LanguageChoice next = menu.get((i + 1) % menu.size());
        setActiveId(next.id);
        return next.label;
    }

    public QwertyLayoutModel.HandMode getHandMode() {
        String raw = prefs.getString(KEY_HAND_MODE, QwertyLayoutModel.HandMode.NORMAL.name());
        try {
            return QwertyLayoutModel.HandMode.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return QwertyLayoutModel.HandMode.NORMAL;
        }
    }

    public void setHandMode(QwertyLayoutModel.HandMode mode) {
        prefs.edit().putString(KEY_HAND_MODE, (mode != null ? mode : QwertyLayoutModel.HandMode.NORMAL).name()).apply();
    }
}
