package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;

import io.github.dizi0.gliss.prefs.KeyboardPreferences.Dictionary;
import org.junit.Test;

public class TextWrapTest {

    @Test
    public void marksGoAroundAndComeOff() {
        for (TextWrap w : TextWrap.values()) {
            String once = w.apply("deux mots", Dictionary.FR);
            assertEquals("deux mots", w.apply(once, Dictionary.FR));
        }
        assertEquals("«\u00A0mot\u00A0»", TextWrap.QUOTES.apply("mot", Dictionary.FR));
        assertEquals("“word”", TextWrap.QUOTES.apply("word", Dictionary.EN));
    }

    @Test
    public void spacesStayOutsideAndEachLineIsBold() {
        assertEquals(" *mot* ", TextWrap.BOLD.apply(" mot ", Dictionary.FR));
        assertEquals("*un*\n\n*deux*", TextWrap.BOLD.apply("un\n\ndeux", Dictionary.FR));
        assertEquals("(un\ndeux)", TextWrap.BRACKETS.apply("un\ndeux", Dictionary.FR));
        assertEquals("  ", TextWrap.BOLD.apply("  ", Dictionary.FR));
    }
}
