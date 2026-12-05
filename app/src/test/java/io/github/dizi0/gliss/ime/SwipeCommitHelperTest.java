package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SwipeCommitHelperTest {

    @Test
    public void smartLeadingSpaceHandlesFrenchElisionsAndPunctuation() {
        assertFalse(SwipeCommitHelper.needsLeadingSpace("", true));
        assertFalse(SwipeCommitHelper.needsLeadingSpace("Bonjour ", true));
        assertFalse(SwipeCommitHelper.needsLeadingSpace("l'", true));
        assertFalse(SwipeCommitHelper.needsLeadingSpace("c’", true));
        assertFalse(SwipeCommitHelper.needsLeadingSpace("(", true));

        assertTrue(SwipeCommitHelper.needsLeadingSpace("Bonjour", true));
        assertTrue(SwipeCommitHelper.needsLeadingSpace("Bonjour,", true));
        assertTrue(SwipeCommitHelper.needsLeadingSpace("Fin.", true));
        assertFalse(SwipeCommitHelper.needsLeadingSpace("Bonjour", false));
    }

    @Test
    public void autoCapitalizesSentenceStartsAndRespectsCapsLock() {
        assertEquals("Bonjour", SwipeCommitHelper.applyCasing("bonjour", false, false, true, ""));
        assertEquals("Monde", SwipeCommitHelper.applyCasing("monde", false, false, true, "Salut. "));
        assertEquals("monde", SwipeCommitHelper.applyCasing("monde", false, false, true, "Salut "));
        assertEquals("BONJOUR", SwipeCommitHelper.applyCasing("bonjour", false, true, true, "Salut "));
        assertEquals("Cómo", SwipeCommitHelper.applyCasing("cómo", false, false, true, "¿"));
        assertEquals("Hola", SwipeCommitHelper.applyCasing("hola", false, false, true, "¡"));
        assertEquals("", SwipeCommitHelper.contextWord("¿"));
        assertEquals("como", SwipeCommitHelper.contextWord("¿como "));
        assertEquals("I'm", SwipeCommitHelper.applyCasing("I'm", false, false, true, "Yes "));
        assertEquals("Haus", SwipeCommitHelper.applyCasing("Haus", false, false, true, "das "));
    }

    @Test
    public void numberRowAddsTenDigitKeys() {
        QwertyLayoutModel model = new QwertyLayoutModel();
        model.setMode(QwertyLayoutModel.Mode.AZERTY);
        model.setShowNumberRow(true);
        model.layout(1080, 800);
        // 10 digits + 35 AZERTY keys = 45
        assertEquals(45, model.getKeys().size());
        assertEquals('1', model.findKeyAt(50f, 50f).code);

    }
}
