package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TextEditHelperTest {

    @Test
    public void cycleCaseCyclesLowerTitleUpper() {
        assertEquals("Bonjour", TextEditHelper.cycleCase("bonjour"));
        assertEquals("BONJOUR", TextEditHelper.cycleCase("Bonjour"));
        assertEquals("bonjour", TextEditHelper.cycleCase("BONJOUR"));
        assertEquals("Bonjour Tout Le Monde", TextEditHelper.cycleCase("bonjour tout le monde"));
        assertEquals("BONJOUR TOUT LE MONDE", TextEditHelper.cycleCase("Bonjour Tout Le Monde"));
        assertEquals("Bonjour", TextEditHelper.cycleCase("bOnJoUr"));
    }

    @Test
    public void hasLettersDetectsLettersOnly() {
        assertTrue(TextEditHelper.hasLetters("abc"));
        assertTrue(TextEditHelper.hasLetters("12a"));
        assertFalse(TextEditHelper.hasLetters("1234!?"));
        assertFalse(TextEditHelper.hasLetters(""));
        assertFalse(TextEditHelper.hasLetters(null));
    }

    @Test
    public void doubleSpaceClosingHandlesQuotesAndSpanish() {
        assertEquals(". ", TextEditHelper.doubleSpaceClosing("bonjour "));
        assertEquals("» ", TextEditHelper.doubleSpaceClosing("il dit «salut "));
        assertEquals(" » ", TextEditHelper.doubleSpaceClosing("il dit « salut "));
        assertEquals("\" ", TextEditHelper.doubleSpaceClosing("il dit \"salut "));
        assertEquals("” ", TextEditHelper.doubleSpaceClosing("il dit “salut "));
        assertEquals("? ", TextEditHelper.doubleSpaceClosing("¿Qué tal "));
        assertEquals("! ", TextEditHelper.doubleSpaceClosing("¡Hola "));
        assertNull(TextEditHelper.doubleSpaceClosing("bonjour"));
        assertNull(TextEditHelper.doubleSpaceClosing("bonjour  "));
    }

    @Test
    public void frenchVsEnglishPunctuationDropRules() {
        // French keeps space before high punctuation (?!:;») and drops before ,.)
        assertFalse(TextEditHelper.shouldDropAutoSpace(true, '?'));
        assertFalse(TextEditHelper.shouldDropAutoSpace(true, '!'));
        assertFalse(TextEditHelper.shouldDropAutoSpace(true, ':'));
        assertFalse(TextEditHelper.shouldDropAutoSpace(true, ';'));
        assertTrue(TextEditHelper.shouldDropAutoSpace(true, ','));
        assertTrue(TextEditHelper.shouldDropAutoSpace(true, '.'));

        // English drops space before all punctuation
        assertTrue(TextEditHelper.shouldDropAutoSpace(false, '?'));
        assertTrue(TextEditHelper.shouldDropAutoSpace(false, '!'));
        assertTrue(TextEditHelper.shouldDropAutoSpace(false, ','));
        assertTrue(TextEditHelper.shouldDropAutoSpace(false, '.'));
    }

    @Test
    public void trailingTokenExtractsSymbolTriggers() {
        assertEquals("@@", TextEditHelper.trailingTokenBeforeCursor("mail @@"));
        assertEquals("tel", TextEditHelper.trailingTokenBeforeCursor("tel"));
        assertNull(TextEditHelper.trailingTokenBeforeCursor("hello "));
        assertNull(TextEditHelper.trailingTokenBeforeCursor(""));
    }

    @Test
    public void lastWordStartTakesWordsPunctuationAndWholeEmoji() {
        org.junit.Assert.assertEquals(3, TextEditHelper.lastWordStart("un deux ", 8));
        org.junit.Assert.assertEquals(7, TextEditHelper.lastWordStart("un deux!", 8));
        org.junit.Assert.assertEquals(3, TextEditHelper.lastWordStart("ok \uD83D\uDE00", 5));
        org.junit.Assert.assertEquals(0, TextEditHelper.lastWordStart("peut-être", 9));
        org.junit.Assert.assertEquals(0, TextEditHelper.lastWordStart("  ", 2));
        org.junit.Assert.assertEquals(2, TextEditHelper.lastWordStart("a l'eau", 7));
    }
}
