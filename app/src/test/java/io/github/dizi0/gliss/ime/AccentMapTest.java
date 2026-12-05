package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AccentMapTest {

    @Test
    public void returnsExpectedFrenchAndNumericVariants() {
        String eVars = AccentMap.variantsFor('e', false);
        assertTrue(eVars != null && eVars.contains("é") && eVars.contains("è") && eVars.contains("3"));

        String cUpper = AccentMap.variantsFor('c', true);
        assertEquals("Ç", cUpper);

        assertNull(AccentMap.variantsFor('x', false));
    }

    @Test
    public void computesDiscreteCursorScrubSteps() {
        assertEquals(0, AccentMap.computeScrubSteps(10f, 14f));
        assertEquals(2, AccentMap.computeScrubSteps(30f, 14f));
        assertEquals(-3, AccentMap.computeScrubSteps(-45f, 14f));
    }
}
