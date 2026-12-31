package io.github.dizi0.gliss.ime;

import java.text.BreakIterator;
import java.util.Locale;

/**
 * Pure text-manipulation helpers for casing, smart punctuation typography, and token lookup.
 */
public final class TextEditHelper {

    private TextEditHelper() {}

    public static boolean hasLetters(CharSequence s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) return true;
        }
        return false;
    }

    /** Cycles selected text through lowercase -> Title Case -> UPPERCASE -> lowercase. */
    public static String cycleCase(String s) {
        if (s == null || s.isEmpty()) return s;
        boolean anyLower = false;
        boolean anyUpper = false;
        boolean isTitle = true;
        boolean atWordStart = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                boolean up = Character.isUpperCase(c);
                if (up) anyUpper = true;
                else anyLower = true;
                if (atWordStart ? !up : up) isTitle = false;
                atWordStart = false;
            } else {
                atWordStart = true;
            }
        }
        if (!anyUpper || (!isTitle && anyLower)) {
            StringBuilder sb = new StringBuilder(s.length());
            boolean cap = true;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (Character.isLetter(c)) {
                    sb.append(cap ? Character.toUpperCase(c) : Character.toLowerCase(c));
                    cap = false;
                } else {
                    sb.append(c);
                    cap = true;
                }
            }
            return sb.toString();
        }
        if (isTitle && anyLower) {
            return s.toUpperCase(Locale.ROOT);
        }
        return s.toLowerCase(Locale.ROOT);
    }

    public static String trailingTokenBeforeCursor(CharSequence before) {
        if (before == null || before.length() == 0) return null;
        int end = before.length();
        int start = end;
        while (start > 0 && !Character.isWhitespace(before.charAt(start - 1))) {
            start--;
        }
        if (start == end) return null;
        return before.subSequence(start, end).toString();
    }

    /**
     * Where the last word of the first {@code end} characters starts, the spaces after it included.
     * One punctuation mark or one emoji counts as a word; l'adresse and aujourd'hui are one word.
     */
    public static int lastWordStart(CharSequence t, int end) {
        int i = end;
        while (i > 0 && Character.isWhitespace(t.charAt(i - 1))) i--;
        if (i == 0) return 0;
        if (!isErasedWithWord(t.charAt(i - 1))) {
            BreakIterator chars = BreakIterator.getCharacterInstance();  // an emoji is several chars
            chars.setText(t.toString());
            return Math.max(0, chars.preceding(i));
        }
        while (i > 0 && (isErasedWithWord(t.charAt(i - 1)) || WordText.isWordJoiner(t.charAt(i - 1)))) i--;
        return i;
    }

    private static boolean isErasedWithWord(char c) {
        return Character.isLetterOrDigit(c) || WordText.isWordChar(c);
    }

    public static boolean isHighFrenchPunct(char ch) {
        return "?!:;»".indexOf(ch) >= 0;
    }

    public static boolean shouldDropAutoSpace(boolean french, char ch) {
        if (french && isHighFrenchPunct(ch)) return false;
        return ".,!?;:)…\u060C\u061F\u061B»”".indexOf(ch) >= 0;
    }

    /**
     * Computes the closing punctuation for a double-space right after a word ("mot  "):
     * closes open French/curly/straight quotes or Spanish ¡ / ¿, or defaults to ". ".
     * Returns null when the text does not end with a word + single space.
     */
    public static String doubleSpaceClosing(CharSequence ctx) {
        if (ctx == null || ctx.length() < 2 || ctx.charAt(ctx.length() - 1) != ' ') return null;
        char c = ctx.charAt(ctx.length() - 2);
        if (!Character.isLetterOrDigit(c) && !WordText.isWordChar(c) && c != ')' && c != '"' && c != '»') return null;

        int openChev = 0, closeChev = 0, straightQuotes = 0, openCurly = 0, closeCurly = 0;
        int openExcl = 0, openQuest = 0;
        boolean spaceAfterOpenChev = false;
        for (int i = ctx.length() - 2; i >= 0; i--) {
            char ch = ctx.charAt(i);
            if (ch == '\n' || ch == '\r' || ch == '.' || ch == '!' || ch == '?' || ch == '\u061F') break;
            if (ch == '«') {
                openChev++;
                if (openChev > closeChev && i + 1 < ctx.length() && ctx.charAt(i + 1) == ' ') {
                    spaceAfterOpenChev = true;
                }
            } else if (ch == '»') {
                closeChev++;
            } else if (ch == '"') {
                straightQuotes++;
            } else if (ch == '“') {
                openCurly++;
            } else if (ch == '”') {
                closeCurly++;
            } else if (ch == '¡') {
                openExcl++;
            } else if (ch == '¿') {
                openQuest++;
            }
        }
        if (openChev > closeChev) {
            return spaceAfterOpenChev ? " » " : "» ";
        }
        if ((straightQuotes % 2) == 1) return "\" ";
        if (openCurly > closeCurly) return "” ";
        if (openQuest > 0) return "? ";
        if (openExcl > 0) return "! ";
        return ". ";
    }
}
