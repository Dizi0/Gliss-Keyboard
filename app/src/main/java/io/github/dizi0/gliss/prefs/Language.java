package io.github.dizi0.gliss.prefs;

import io.github.dizi0.gliss.ime.QwertyLayoutModel;

/**
 * Languages the keyboard knows about. Each one brings its own dictionary and its own key layout
 * (a French keyboard in France is AZERTY, in Canada QWERTY, in Switzerland QWERTZ): the user picks
 * languages, never a layout. Languages without a dictionary yet are listed as "coming soon".
 * Adding one = a lexicon asset + a {@link KeyboardPreferences.Dictionary} + a line here.
 */
public enum Language {
    FR_FR("fr-FR", "Français", "France", QwertyLayoutModel.Mode.AZERTY, KeyboardPreferences.Dictionary.FR),
    FR_BE("fr-BE", "Français", "Belgique", QwertyLayoutModel.Mode.AZERTY, KeyboardPreferences.Dictionary.FR),
    FR_CA("fr-CA", "Français", "Canada", QwertyLayoutModel.Mode.QWERTY, KeyboardPreferences.Dictionary.FR),
    FR_CH("fr-CH", "Français", "Suisse", QwertyLayoutModel.Mode.QWERTZ, KeyboardPreferences.Dictionary.FR),
    EN_US("en-US", "English", "US", QwertyLayoutModel.Mode.QWERTY, KeyboardPreferences.Dictionary.EN),
    EN_GB("en-GB", "English", "UK", QwertyLayoutModel.Mode.QWERTY, KeyboardPreferences.Dictionary.EN),
    AR_SA("ar-SA", "العربية", "السعودية", QwertyLayoutModel.Mode.ARABIC, KeyboardPreferences.Dictionary.AR),
    AR_EG("ar-EG", "العربية", "مصر", QwertyLayoutModel.Mode.ARABIC, KeyboardPreferences.Dictionary.AR),
    /** Lebanon, Syria, Jordan, Palestine. */
    AR_LEVANT("ar-LB", "العربية", "بلاد الشام", QwertyLayoutModel.Mode.ARABIC, KeyboardPreferences.Dictionary.AR),
    /** Morocco, Algeria, Tunisia. */
    AR_MAGHREB("ar-MA", "العربية", "المغرب العربي", QwertyLayoutModel.Mode.ARABIC, KeyboardPreferences.Dictionary.AR),
    AR_TASHKEEL("ar-SA-tashkeel", "العربية", "Tashkeel", QwertyLayoutModel.Mode.ARABIC, KeyboardPreferences.Dictionary.AR),
    ES_ES("es-ES", "Español", "España", QwertyLayoutModel.Mode.QWERTY, KeyboardPreferences.Dictionary.ES),
    DE_DE("de-DE", "Deutsch", "Deutschland", QwertyLayoutModel.Mode.QWERTZ, KeyboardPreferences.Dictionary.DE),
    IT_IT("it-IT", "Italiano", "Italia", QwertyLayoutModel.Mode.QWERTY, KeyboardPreferences.Dictionary.IT),
    PT_PT("pt-PT", "Português", "Portugal", QwertyLayoutModel.Mode.QWERTY, KeyboardPreferences.Dictionary.PT),
    NL_NL("nl-NL", "Nederlands", "Nederland", QwertyLayoutModel.Mode.QWERTY, KeyboardPreferences.Dictionary.NL);

    /** BCP 47 tag, also given to speech recognition. */
    public final String tag;
    public final String name;
    public final String region;
    public final QwertyLayoutModel.Mode layout;
    /** Null while the language has no dictionary. */
    public final KeyboardPreferences.Dictionary dictionary;

    Language(String tag, String name, String region, QwertyLayoutModel.Mode layout,
             KeyboardPreferences.Dictionary dictionary) {
        this.tag = tag;
        this.name = name;
        this.region = region;
        this.layout = layout;
        this.dictionary = dictionary;
    }

    public boolean isAvailable() {
        return dictionary != null;
    }

    /** "Français (Canada)". */
    public String fullName() {
        return name + " (" + region + ")";
    }

    /** The Arabic written in the phone's country, or null for a phone in another language. */
    static Language arabicOf(java.util.Locale phone) {
        if (!"ar".equals(phone.getLanguage())) return null;
        return switch (phone.getCountry()) {
            case "MA", "DZ", "TN", "LY", "MR" -> AR_MAGHREB;
            case "EG", "SD" -> AR_EG;
            case "LB", "SY", "JO", "PS" -> AR_LEVANT;
            default -> AR_SA;
        };
    }

    /** Written with 1 2 3 rather than ١ ٢ ٣ (everywhere but in the Arab East). */
    public boolean usesWesternDigits() {
        return layout != QwertyLayoutModel.Mode.ARABIC || this == AR_MAGHREB;
    }

    public String layoutName() {
        return switch (layout) {
            case AZERTY -> "AZERTY";
            case QWERTZ -> "QWERTZ";
            case ARABIC -> "عربي";
            default -> "QWERTY";
        };
    }

    public static Language fromTag(String tag) {
        if (tag != null) {
            for (Language l : values()) {
                if (l.tag.equalsIgnoreCase(tag)) return l;
            }
        }
        return null;
    }
}
