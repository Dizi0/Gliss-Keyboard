package io.github.dizi0.gliss.ime;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Punctuation said out loud during dictation ("virgule", "point d'interrogation", "à la ligne"...)
 * turned into the sign itself, with French spacing rules left to the sign: no space before , and .,
 * the space before ? ! : dropped too (as typed on a phone). A plain "point" / "period" is only a full
 * stop at the end of what was said, so "à ce point-là" or "point de vue" stay words.
 */
final class SpokenPunctuation {

    private SpokenPunctuation() { }

    private static final String[][] FR = {
            {"points? de suspension", "…"},
            {"point d'interrogation", "?"},
            {"point d'exclamation", "!"},
            {"point[- ]virgule", ";"},
            {"deux[- ]points", ":"},
            {"virgule", ","},
            {"nouveau paragraphe", "\n\n"},
            {"(?:à|a) la ligne", "\n"},
            {"retour à la ligne", "\n"},
            {"nouvelle ligne", "\n"},
            {"point final", "."},
    };

    private static final String[][] EN = {
            {"question mark", "?"},
            {"exclamation (?:mark|point)", "!"},
            {"semicolon", ";"},
            {"colon", ":"},
            {"comma", ","},
            {"new paragraph", "\n\n"},
            {"new line", "\n"},
            {"full stop", "."},
    };

    // Longest first: "فاصلة منقوطة" (semicolon) before "فاصلة" (comma).
    private static final String[][] AR = {
            {"(?:ثلاث نقاط|نقاط الحذف)", "…"},
            {"علام[ةه] [اإ]ستفهام", "؟"},
            {"علام[ةه] تعجب", "!"},
            {"فاصل[ةه] منقوط[ةه]", "؛"},
            {"نقطت(?:ان|ين) ر[أا]سيت(?:ان|ين)", ":"},
            {"فاصل[ةه]", "،"},
            {"فقر[ةه] جديد[ةه]", "\n\n"},
            {"سطر جديد", "\n"},
    };

    private static final Pattern AR_END = Pattern.compile("\\s*(?<!\\p{L})نقط[ةه]\\s*$");
    private static final Pattern FR_END = Pattern.compile("(?i)\\s*\\bpoint\\s*$");
    private static final Pattern EN_END = Pattern.compile("(?i)\\s*\\b(?:period|full stop)\\s*$");
    private static final Pattern SPACE_BEFORE = Pattern.compile("[ \\u00a0]+([,.;:?!…،؛؟])");
    private static final Pattern SPACE_AROUND_NL = Pattern.compile("[ \\u00a0]*(\\n+)[ \\u00a0]*");
    private static final Pattern SENTENCE_START = Pattern.compile("([.?!…؟]\\s+|\\n)(\\p{Ll})");

    /**
     * {@code text} with the spoken punctuation replaced; {@code lang} is a tag such as "fr-FR";
     * {@code done} when the sentence is final (a last "point" is then a full stop).
     */
    static String apply(String text, String lang, boolean done) {
        if (text == null || text.isEmpty()) return text;
        boolean fr = lang == null || lang.toLowerCase(Locale.ROOT).startsWith("fr");
        boolean ar = !fr && lang.toLowerCase(Locale.ROOT).startsWith("ar");
        String[][] table = fr ? FR : ar ? AR : EN;
        String t = text;
        for (String[] r : table) {
            t = Pattern.compile("(?iu)(?<![\\p{L}'])" + r[0] + "(?![\\p{L}])").matcher(t)
                    .replaceAll(Matcher.quoteReplacement(r[1]));
        }
        if (done) {
            t = (fr ? FR_END : ar ? AR_END : EN_END).matcher(t).replaceAll(".");
        }
        t = SPACE_BEFORE.matcher(t).replaceAll("$1");
        t = SPACE_AROUND_NL.matcher(t).replaceAll("$1");
        // A sign followed directly by a word gets its space ("bonjour,ça va" -> "bonjour, ça va").
        t = t.replaceAll("([,;:?!…،؛؟])(\\p{L})", "$1 $2");
        // Capital after a full stop, ? ! or a new line.
        Matcher m = SENTENCE_START.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + m.group(2).toUpperCase(Locale.ROOT)));
        }
        m.appendTail(sb);
        // ".." when the recognizer already put a full stop.
        return sb.toString().replaceAll("([.?!؟])\\.", "$1");
    }

    /** Whether {@code t} starts with a sign that sticks to the previous word (no space before it). */
    static boolean startsWithSign(String t) {
        return !t.isEmpty() && ",.;:?!…،؛؟\n".indexOf(t.charAt(0)) >= 0;
    }

    /** Whether the text ends a sentence, so the next one starts with a capital. */
    static boolean endsSentence(String t) {
        String s = t.trim();
        return !s.isEmpty() && ".?!…؟".indexOf(s.charAt(s.length() - 1)) >= 0 || t.endsWith("\n");
    }
}
