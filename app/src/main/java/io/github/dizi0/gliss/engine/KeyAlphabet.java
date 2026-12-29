package io.github.dizi0.gliss.engine;

/**
 * The keys a word is traced on, numbered like the native decoder (DtwDecoder::keyOf and
 * appendFoldedCodepoint): a-z are 0..25, the Arabic keyboard letters 26..57.
 *
 * Layout snapshots are {@code x[n], y[n], key width} (length 2n+1): n = 26 for a Latin layout,
 * {@link #SIZE} once a layout has keys past z.
 */
public final class KeyAlphabet {
    public static final int LATIN = 26;
    public static final int SIZE = 58;

    private static final String ARABIC = "ابتثجحخدذرزسشصضطظعغفقكلمنهويةىءؤ";

    private KeyAlphabet() {
    }

    /** Index of the key typing {@code code}, or -1 (digits, punctuation, harakat...). */
    public static int index(int code) {
        if (code >= 'a' && code <= 'z') return code - 'a';
        if (code >= 'A' && code <= 'Z') return code - 'A';
        switch (code) {
            case 0x0623: case 0x0625: case 0x0622: case 0x0671: return LATIN;  // hamza seats on alif
            case 0x06A9: case 0x06AF: return index(0x0643);  // ک گ
            case 0x067E: return index(0x0628);  // پ
            case 0x0686: return index(0x062C);  // چ
            case 0x06A4: case 0x06A8: return index(0x0641);  // ڤ ڨ
            case 0x06CC: return index(0x064A);  // ی
            case 0x0626: return index(0x0649);  // ئ (typed from ى)
            default: break;
        }
        int i = ARABIC.indexOf(code);
        return i >= 0 ? LATIN + i : -1;
    }

    /** Number of keys in a snapshot ({@code x[n], y[n], width}), or 0 when malformed. */
    public static int snapshotKeys(float[] snap) {
        if (snap == null || snap.length < 2 * LATIN + 1 || snap.length % 2 == 0) return 0;
        return (snap.length - 1) / 2;
    }
}
