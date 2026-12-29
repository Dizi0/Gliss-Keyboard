package io.github.dizi0.gliss.prefs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import org.junit.Test;

public class LanguageTest {

    @Test
    public void allBundledLanguagesHaveDictionariesAndExpectedLayouts() {
        for (Language lang : Language.values()) {
            assertTrue("Expected dictionary for " + lang.tag, lang.isAvailable());
        }
        assertEquals(QwertyLayoutModel.Mode.AZERTY, Language.FR_FR.layout);
        assertEquals(QwertyLayoutModel.Mode.QWERTZ, Language.DE_DE.layout);
        assertEquals(QwertyLayoutModel.Mode.QWERTY, Language.ES_ES.layout);
        assertEquals(QwertyLayoutModel.Mode.QWERTY, Language.IT_IT.layout);
        assertEquals(QwertyLayoutModel.Mode.QWERTY, Language.PT_PT.layout);
        assertEquals(QwertyLayoutModel.Mode.QWERTY, Language.NL_NL.layout);
        assertEquals(QwertyLayoutModel.Mode.ARABIC, Language.AR_SA.layout);
        assertEquals(QwertyLayoutModel.Mode.ARABIC, Language.AR_MAGHREB.layout);
        assertTrue(Language.AR_MAGHREB.usesWesternDigits());
        assertFalse(Language.AR_EG.usesWesternDigits());
    }
}
