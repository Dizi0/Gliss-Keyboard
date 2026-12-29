package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SpokenPunctuationTest {

    @Test
    public void convertsFrenchSpokenPunctuation() {
        assertEquals("bonjour, ça va?", SpokenPunctuation.apply("bonjour virgule ça va point d'interrogation", "fr-FR", true));
        assertEquals("super!", SpokenPunctuation.apply("super point d'exclamation", "fr-FR", true));
        assertEquals("À ce point-là.", SpokenPunctuation.apply("À ce point-là point", "fr-FR", true));
        assertEquals("ligne 1\nLigne 2", SpokenPunctuation.apply("ligne 1 à la ligne ligne 2", "fr-FR", false));
    }

    @Test
    public void convertsEnglishSpokenPunctuation() {
        assertEquals("hello, world.", SpokenPunctuation.apply("hello comma world period", "en-US", true));
        assertEquals("really? Yes!", SpokenPunctuation.apply("really question mark yes exclamation mark", "en-US", true));
    }

    @Test
    public void detectsSignsAndSentenceEndings() {
        assertTrue(SpokenPunctuation.startsWithSign(", salut"));
        assertTrue(SpokenPunctuation.startsWithSign("?"));
        assertFalse(SpokenPunctuation.startsWithSign("salut"));
        assertTrue(SpokenPunctuation.endsSentence("Bonjour."));
        assertTrue(SpokenPunctuation.endsSentence("Quoi?"));
        assertFalse(SpokenPunctuation.endsSentence("Bonjour,"));
    }

    @Test
    public void convertsArabicSpokenPunctuation() {
        assertEquals("مرحبا، كيف حالك؟", SpokenPunctuation.apply("مرحبا فاصلة كيف حالك علامة استفهام", "ar-SA", true));
        assertEquals("شكرا؛ إلى اللقاء.", SpokenPunctuation.apply("شكرا فاصلة منقوطة إلى اللقاء نقطة", "ar-MA", true));
        assertEquals("نعم\nلا", SpokenPunctuation.apply("نعم سطر جديد لا", "ar-EG", false));
        assertEquals("inside the sentence, the word stays", "نقطة مهمة جدا", SpokenPunctuation.apply("نقطة مهمة جدا", "ar-SA", true));
        assertTrue(SpokenPunctuation.startsWithSign("، نعم"));
        assertTrue(SpokenPunctuation.endsSentence("كيف حالك؟"));
    }
}
