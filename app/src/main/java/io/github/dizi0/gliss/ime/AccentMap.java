package io.github.dizi0.gliss.ime;

/**
 * Pure-Java mapping of base keys to long-press accented/numeric variants.
 */
public final class AccentMap {
    private AccentMap() {
    }

    public static String variantsFor(char c, boolean shifted) {
        // Arabic-Indic digit held: the Western one.
        if (c >= 0x0660 && c <= 0x0669) return String.valueOf((char) ('0' + (c - 0x0660)));
        char lower = Character.toLowerCase(c);
        String base;
        switch (lower) {
            case 'a': base = "àâäæáã1"; break;
            case 'e': base = "éèêë€3"; break;
            case 'i': base = "îïíì8"; break;
            case 'o': base = "ôöœóòõ9"; break;
            case 'u': base = "ùûüú7"; break;
            case 'y': base = "ÿý6"; break;
            case 'c': base = "ç"; break;
            case 'n': base = "ñ"; break;
            case 's': base = "ß"; break;
            case 'q': base = "1"; break;
            case 'w': base = "2"; break;
            case 'z': base = "2"; break;
            case 'r': base = "4"; break;
            case 't': base = "5"; break;
            case 'p': base = "0"; break;
            case '.': base = ",?!:;…¿¡"; break;
            case ',': base = "'\"-«»"; break;
            case '?': base = "¿!¡"; break;
            case '"': base = "«»“”"; break;
            // Arabic: hamza seats (the harakat are on the punctuation key, QwertyLayoutModel.HARAKAT).
            case 'ا': base = "أإآٱ"; break;
            case 'ى': base = "ئ"; break;
            case 'ي': base = "ئ"; break;
            case 'ء': base = "ئأإؤ"; break;
            case 'و': base = "ؤ"; break;
            case 'ه': base = "ة"; break;
            case 'ك': base = "گ"; break;
            // Sounds Arabic has no letter for (v, p, tch, and the Maghreb's hard g).
            case 'ف': base = "ڤڨ"; break;
            case 'ب': base = "پ"; break;
            case 'ج': base = "چ"; break;
            case '\u061F': base = "?!\u060C"; break;
            case '\u060C': base = "\u061F\u061B!\"-"; break;  // Arabic comma: ? ; ! " -
            default: return null;
        }
        return shifted ? base.toUpperCase() : base;
    }

    /**
     * Computes discrete cursor step deltas from horizontal drag distance.
     */
    public static int computeScrubSteps(float deltaX, float stepPx) {
        if (stepPx <= 0f) return 0;
        return (int) (deltaX / stepPx);
    }
}
