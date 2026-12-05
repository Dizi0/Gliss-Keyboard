package io.github.dizi0.gliss.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KeyAlphabetTest {

    @Test
    public void mapsLatinAndArabicLettersConsistently() {
        assertEquals(0, KeyAlphabet.index('a'));
        assertEquals(25, KeyAlphabet.index('z'));
        assertEquals(0, KeyAlphabet.index('A'));
        assertEquals(25, KeyAlphabet.index('Z'));

        // Arabic base alif and hamza variants map to index 26 (LATIN)
        assertEquals(KeyAlphabet.LATIN, KeyAlphabet.index('\u0627')); // ا
        assertEquals(KeyAlphabet.LATIN, KeyAlphabet.index('\u0623')); // أ
        assertEquals(KeyAlphabet.LATIN, KeyAlphabet.index('\u0625')); // إ
        assertEquals(KeyAlphabet.LATIN, KeyAlphabet.index('\u0622')); // آ

        // Persian/Urdu variants and ى/ئ folding
        assertEquals(KeyAlphabet.index('\u0643'), KeyAlphabet.index('\u06A9')); // ك == ک
        assertEquals(KeyAlphabet.index('\u064A'), KeyAlphabet.index('\u06CC')); // ي == ی
        assertEquals(KeyAlphabet.index('\u0649'), KeyAlphabet.index('\u0626')); // ى == ئ

        // Digits and harakat are not key indices
        assertEquals(-1, KeyAlphabet.index('1'));
        assertEquals(-1, KeyAlphabet.index('\u064E')); // fatha
        assertTrue(KeyAlphabet.SIZE >= 58);
    }

    @Test
    public void parsesSnapshotKeyCounts() {
        assertEquals(26, KeyAlphabet.snapshotKeys(new float[2 * 26 + 1]));
        assertEquals(58, KeyAlphabet.snapshotKeys(new float[2 * 58 + 1]));
        assertEquals(0, KeyAlphabet.snapshotKeys(null));
        assertEquals(0, KeyAlphabet.snapshotKeys(new float[10]));
        assertEquals(0, KeyAlphabet.snapshotKeys(new float[52]));
    }
}
