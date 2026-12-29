package io.github.dizi0.gliss.ime;

import android.view.inputmethod.InputConnection;
import java.text.Normalizer;
import java.util.Locale;

/** Where words start and end around the cursor, and what counts as a word. No state. */
final class WordText {

    private WordText() {}

    /** Letters, and the marks typed on them (Arabic harakat): part of the word being typed. */
    static boolean isWordChar(char c) {
        return Character.isLetter(c) || Character.getType(c) == Character.NON_SPACING_MARK;
    }

    static boolean isWordJoiner(char c) {
        return c == '\'' || c == '’' || c == '-';
    }

    static String wordBeforeCursor(InputConnection ic) {
        return wordBeforeCursor(ic, false);
    }

    static String wordBeforeCursor(InputConnection ic, boolean allowJoiners) {
        CharSequence t = ic.getTextBeforeCursor(48, 0);
        if (t == null) return "";
        int i = wordStartIn(t, t.length(), allowJoiners);
        return t.subSequence(i, t.length()).toString();
    }

    static String wordAfterCursor(InputConnection ic) {
        return wordAfterCursor(ic, false);
    }

    static String wordAfterCursor(InputConnection ic, boolean allowJoiners) {
        CharSequence t = ic.getTextAfterCursor(48, 0);
        if (t == null) return "";
        int i = wordEndIn(t, 0, allowJoiners);
        return t.subSequence(0, i).toString();
    }

    static int wordStartIn(CharSequence t, int end, boolean allowJoiners) {
        int i = end;
        while (i > 0) {
            char c = t.charAt(i - 1);
            if (isWordChar(c)) {
                i--;
            } else if (allowJoiners && isWordJoiner(c) && i < end && i >= 2 && isWordChar(t.charAt(i - 2))) {
                i--;
            } else {
                break;
            }
        }
        return i;
    }

    static int wordEndIn(CharSequence t, int start, boolean allowJoiners) {
        int i = start;
        int len = t.length();
        while (i < len) {
            char c = t.charAt(i);
            if (isWordChar(c)) {
                i++;
            } else if (allowJoiners && isWordJoiner(c) && i > start && i + 1 < len && isWordChar(t.charAt(i + 1))) {
                i++;
            } else {
                break;
            }
        }
        return i;
    }

    static boolean isFieldEmpty(InputConnection ic) {
        if (ic == null) return false;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        CharSequence after = ic.getTextAfterCursor(1, 0);
        return (before == null || before.length() == 0) && (after == null || after.length() == 0);
    }

    /** After a sentence end or two spaces: nothing to suggest, the bar goes back to its toolbar. */
    static boolean isIdleContext(CharSequence before) {
        if (SwipeCommitHelper.endsWithSentencePunctuation(before)) return true;
        return before != null && before.toString().endsWith("  ");
    }

    /** Letters, hyphens and apostrophes only. */
    static boolean isPlainWord(String w) {
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!Character.isLetter(c) && c != '-' && c != '\'' && c != '’') return false;
        }
        return true;
    }

    static boolean isSingleEmojiCandidate(String s) {
        if (s == null || s.isEmpty() || s.length() > 8) return false;
        int cp = s.codePointAt(0);
        return cp >= 0x2600;
    }

    /** Letters without accents, lower case: "Déjà" → "deja". */
    static String fold(String s) {
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) sb.append(c);
        }
        return sb.toString().replace("œ", "oe").replace("æ", "ae");
    }
}
