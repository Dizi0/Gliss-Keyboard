package io.github.dizi0.gliss.ime;

import java.util.Locale;

/**
 * Pure-Java formatting & smart-spacing rules for Gliss word auto-commit (unit-testable on JVM).
 */
public final class SwipeCommitHelper {
    private SwipeCommitHelper() {
    }

    // Arabic comma, semicolon and question mark.
    private static final char COMMA_AR = '\u060C';
    private static final char SEMICOLON_AR = '\u061B';
    private static final char QUESTION_AR = '\u061F';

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
            if (sawSpace && (c == '.' || c == '!' || c == '?' || c == '…' || c == QUESTION_AR)) {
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
     * Handles French elisions ("l'", "d'", "c'", "j'", "qu'", "n'", "s'", "m'", "t'") and
     * opening quotes/special characters without adding space.
     */
    public static boolean needsLeadingSpace(CharSequence beforeCursor, boolean autoSpaceEnabled) {
        if (!autoSpaceEnabled || beforeCursor == null || beforeCursor.length() == 0) {
            return false;
        }
        int len = beforeCursor.length();
        char last = beforeCursor.charAt(len - 1);
        if (Character.isWhitespace(last)) {
            return false;
        }
        if (last == '\'' || last == '’' || last == '-' || last == '+' || last == '*' || last == '='
                || last == '_' || last == '~' || last == '^' || last == '\\' || last == '<'
                || last == '(' || last == '[' || last == '{' || last == '/' || last == '@' || last == '#'
                || last == '«' || last == '“' || last == '‹') {
            return false;
        }
        if (last == '"') {
            // Opening quote (at start, after whitespace, or after opening bracket): no space after it.
            if (len < 2) {
                return false;
            }
            char prev = beforeCursor.charAt(len - 2);
            return Character.isLetterOrDigit(prev) || prev == '.' || prev == ',' || prev == '!'
                    || prev == '?' || prev == ';' || prev == ':' || prev == ')'
                    || prev == COMMA_AR || prev == SEMICOLON_AR || prev == QUESTION_AR || isMark(prev);
        }
        return Character.isLetterOrDigit(last)
                || last == '.' || last == ',' || last == '!' || last == '?'
                || last == ';' || last == ':' || last == ')' || last == ']'
                || last == '»' || last == '”' || last == '›'
                || last == COMMA_AR || last == SEMICOLON_AR || last == QUESTION_AR || isMark(last);
    }

    /** True when the text before the cursor ends with sentence-ending punctuation (ignoring spaces). */
    public static boolean endsWithSentencePunctuation(CharSequence beforeCursor) {
        if (beforeCursor == null) {
            return false;
        }
        int i = beforeCursor.length() - 1;
        while (i >= 0 && (beforeCursor.charAt(i) == ' ' || beforeCursor.charAt(i) == '\t')) {
            i--;
        }
        if (i < 0) {
            return false;
        }
        char c = beforeCursor.charAt(i);
        return c == '.' || c == '!' || c == '?' || c == '…' || c == '¿' || c == '¡' || c == QUESTION_AR;
    }

    /**
     * The word right before the cursor, lower-cased, for the context model; "" at the start of a
     * sentence (empty field, new line, after . ! ?). "j'ai " gives "j'ai", "Bonjour, " gives "bonjour".
     */
    public static String contextWord(CharSequence beforeCursor) {
        return contextPair(beforeCursor)[1];
    }

    /**
     * Returns {@code {prev2, prev1}} before the cursor, lower-cased, for the bigram/trigram context.
     * At sentence start, returns {@code {"", ""}}. After the first word of a sentence ("Hey "),
     * returns {@code {"<s>", "hey"}}. After two words ("Hey comment "), returns {@code {"hey", "comment"}}.
     */
    public static String[] contextPair(CharSequence beforeCursor) {
        int[] span1 = readWordBack(beforeCursor, beforeCursor != null ? beforeCursor.length() - 1 : -1);
        if (span1 == null) {
            return new String[]{"", ""};
        }
        String w1 = contextForm(beforeCursor.subSequence(span1[0], span1[1]));
        int[] span2 = readWordBack(beforeCursor, span1[0] - 1);
        if (span2 == null) {
            return new String[]{"<s>", w1};
        }
        String w2 = contextForm(beforeCursor.subSequence(span2[0], span2[1]));
        return new String[]{w2, w1};
    }

    /** Encodes {@link #contextPair} for the native engine ("prev2\tprev1", or "" at sentence start). */
    public static String contextSpec(CharSequence beforeCursor) {
        String[] pair = contextPair(beforeCursor);
        if (pair[1].isEmpty()) {
            return "";
        }
        return pair[0].isEmpty() ? pair[1] : (pair[0] + "\t" + pair[1]);
    }

    /** A word as the context pairs have it: lower case, without Arabic vowel marks. */
    private static String contextForm(CharSequence word) {
        return ArabicTashkeel.stripHarakat(word.toString().replace('’', '\'').toLowerCase(Locale.ROOT));
    }

    /** A vowel mark: part of the Arabic word it is written on. */
    private static boolean isMark(char c) {
        return Character.getType(c) == Character.NON_SPACING_MARK;
    }

    private static int[] readWordBack(CharSequence s, int fromIndex) {
        if (s == null || fromIndex < 0) {
            return null;
        }
        int i = fromIndex;
        while (i >= 0 && (s.charAt(i) == ' ' || s.charAt(i) == ',' || s.charAt(i) == COMMA_AR)) {
            i--;
        }
        if (i < 0) {
            return null;
        }
        char c = s.charAt(i);
        if (c == '.' || c == '!' || c == '?' || c == '\n' || c == '…' || c == '¿' || c == '¡'
                || c == QUESTION_AR) {
            return null;
        }
        int end = i + 1;
        while (i >= 0) {
            char ch = s.charAt(i);
            if (Character.isLetter(ch) || isMark(ch) || ch == '\'' || ch == '’' || ch == '-') {
                i--;
            } else {
                break;
            }
        }
        if (i + 1 == end) {
            return null;
        }
        return new int[]{i + 1, end};
    }

    /** How the word being written starts: "mot", "Mot" or "MOT". */
    public enum Casing {
        NONE, FIRST, ALL;

        /** Of letters already typed; one capital alone is an initial. */
        static Casing of(CharSequence typed) {
            if (typed == null || typed.length() == 0 || !Character.isUpperCase(typed.charAt(0))) return NONE;
            int letters = 0;
            for (int i = 0; i < typed.length(); i++) {
                char c = typed.charAt(i);
                if (Character.isLowerCase(c)) return FIRST;
                if (Character.isUpperCase(c)) letters++;
            }
            return letters >= 2 ? ALL : FIRST;
        }

        /** Capitals the word has of its own ("Paris", "I'm") are kept. */
        String apply(String word) {
            if (word == null || word.isEmpty()) return word;
            return switch (this) {
                case NONE -> word;
                case FIRST -> Character.toUpperCase(word.charAt(0)) + word.substring(1);
                case ALL -> word.toUpperCase(Locale.ROOT);
            };
        }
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
        return casingAt(shifted, capsLock, autoCapEnabled, beforeCursor).apply(word);
    }

    /** Capitals of a word swiped or picked at the cursor. */
    public static Casing casingAt(boolean shifted, boolean capsLock, boolean autoCapEnabled, CharSequence beforeCursor) {
        if (capsLock) {
            return Casing.ALL;
        }
        // A swiped word after "mot." / "mot?" gets its space before it: judge as if it were there.
        CharSequence before = beforeCursor;
        if (before != null && before.length() > 0 && ".!?…\u061F".indexOf(before.charAt(before.length() - 1)) >= 0) {
            before = before + " ";
        }
        if (shifted || shouldAutoCapitalize(before, autoCapEnabled)) {
            return Casing.FIRST;
        }
        return Casing.NONE;
    }
}
