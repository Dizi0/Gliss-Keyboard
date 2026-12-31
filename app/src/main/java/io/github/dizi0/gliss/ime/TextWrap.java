package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.prefs.KeyboardPreferences.Dictionary;

/** What can be put around selected text: quotes, brackets, and the marks messaging apps turn into bold... */
enum TextWrap {
    QUOTES("", ""),  // the language's own
    BRACKETS("(", ")"),
    BOLD("*", "*"),
    ITALIC("_", "_"),
    STRIKE("~", "~");

    private final String open;
    private final String close;

    TextWrap(String open, String close) {
        this.open = open;
        this.close = close;
    }

    private String[] marks(Dictionary language) {
        if (this != QUOTES) return new String[] {open, close};
        return switch (language) {
            case FR -> new String[] {"«\u00A0", "\u00A0»"};
            case AR, ES, IT, PT -> new String[] {"«", "»"};
            case DE -> new String[] {"„", "“"};
            default -> new String[] {"“", "”"};
        };
    }

    /** On its chip. */
    String label(Dictionary language, String word) {
        String[] m = marks(language);
        return m[0] + word + m[1];
    }

    /**
     * The text with the marks around it, or without them if it had them. Spaces at both ends stay
     * outside; the marks of bold and the like go around each line, they do not work across lines.
     */
    String apply(String text, Dictionary language) {
        String[] m = marks(language);
        if (this == QUOTES || this == BRACKETS || text.indexOf('\n') < 0) return wrap(text, m[0], m[1]);
        StringBuilder out = new StringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) out.append('\n');
            out.append(wrap(lines[i], m[0], m[1]));
        }
        return out.toString();
    }

    private static String wrap(String s, String open, String close) {
        int a = 0;
        int b = s.length();
        while (a < b && Character.isWhitespace(s.charAt(a))) a++;
        while (b > a && Character.isWhitespace(s.charAt(b - 1))) b--;
        if (a == b) return s;
        String core = s.substring(a, b);
        String done = core.length() > open.length() + close.length() && core.startsWith(open) && core.endsWith(close)
                ? core.substring(open.length(), core.length() - close.length())
                : open + core + close;
        return s.substring(0, a) + done + s.substring(b);
    }
}
