package io.github.dizi0.gliss.ime;

import java.util.Locale;

/**
 * Pure-Java formatting & smart-spacing rules for Gliss word auto-commit (unit-testable on JVM).
 */
public final class SwipeCommitHelper {
    private SwipeCommitHelper() {
    }

    public static boolean shouldAutoCapitalize(CharSequence beforeCursor, boolean autoCapEnabled) {
        if (!autoCapEnabled) {
            return false;
        }
        if (beforeCursor == null || beforeCursor.length() == 0) {
            return true;
        }
        int i = beforeCursor.length() - 1;
        boolean sawSpace = false;
        while (i >= 0) {
            char c = beforeCursor.charAt(i);
            if (c == '\n' || c == '\r') {
                return true;
            }
            if (c == ' ' || c == '\t') {
                sawSpace = true;
                i--;
                continue;
            }
            if (sawSpace && (c == '.' || c == '!' || c == '?' || c == '…')) {
                return true;
            }
            // "Quoi?" + next word: ? ! … end the sentence even before the space is typed (a "."
            // right before the cursor may be inside "site.com", it waits for the space).
            if (!sawSpace && (c == '!' || c == '?' || c == '…' || c == '¿' || c == '¡')) {
                return true;
            }
            return false;
        }
        return true;
    }

    /**
     * Determines whether a leading space should be inserted before a newly swiped word.
     * Handles French elisions ("l'", "d'", "c'", "j'", "qu'", "n'", "s'", "m'", "t'") without adding space.
     */
    public static boolean needsLeadingSpace(CharSequence beforeCursor, boolean autoSpaceEnabled) {
        if (!autoSpaceEnabled || beforeCursor == null || beforeCursor.length() == 0) {
            return false;
        }
        char last = beforeCursor.charAt(beforeCursor.length() - 1);
        if (Character.isWhitespace(last)) {
            return false;
        }
        if (last == '\'' || last == '’' || last == '-' || last == '(' || last == '['
                || last == '{' || last == '/' || last == '@' || last == '#') {
            return false;
        }
        return Character.isLetterOrDigit(last)
                || last == '.' || last == ',' || last == '!' || last == '?'
                || last == ';' || last == ':' || last == ')' || last == ']' || last == '"';
    }

    /**
     * The word right before the cursor, lower-cased, for the context model; "" at the start of a
     * sentence (empty field, new line, after . ! ?). "j'ai " gives "j'ai", "Bonjour, " gives "bonjour".
     */
    public static String contextWord(CharSequence beforeCursor) {
        if (beforeCursor == null) {
            return "";
        }
        int i = beforeCursor.length() - 1;
        while (i >= 0 && (beforeCursor.charAt(i) == ' ' || beforeCursor.charAt(i) == ',')) {
            i--;
        }
        if (i < 0) {
            return "";
        }
        char c = beforeCursor.charAt(i);
        if (c == '.' || c == '!' || c == '?' || c == '\n' || c == '…' || c == '¿' || c == '¡') {
            return "";
        }
        int end = i + 1;
        while (i >= 0) {
            char ch = beforeCursor.charAt(i);
            if (Character.isLetter(ch) || ch == '\'' || ch == '’' || ch == '-') {
                i--;
            } else {
                break;
            }
        }
        if (i + 1 == end) {
            return "";
        }
        return beforeCursor.subSequence(i + 1, end).toString().replace('’', '\'').toLowerCase(Locale.ROOT);
    }

    public static String applyCasing(
            String word,
            boolean shifted,
            boolean capsLock,
            boolean autoCapEnabled,
            CharSequence beforeCursor) {
        if (word == null || word.isEmpty()) {
            return "";
        }
        if (capsLock) {
            return word.toUpperCase(Locale.ROOT);
        }
        // A swiped word after "mot." / "mot?" gets its space before it: judge as if it were there.
        CharSequence before = beforeCursor;
        if (before != null && before.length() > 0 && ".!?…".indexOf(before.charAt(before.length() - 1)) >= 0) {
            before = before + " ";
        }
        if (shifted || shouldAutoCapitalize(before, autoCapEnabled)) {
            return Character.toUpperCase(word.charAt(0)) + word.substring(1);
        }
        return word;
    }
}
