package io.github.dizi0.gliss.prefs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TypingStatsTest {

    private KeyboardPreferences prefs;

    @Before
    public void setUp() {
        prefs = new KeyboardPreferences(RuntimeEnvironment.getApplication());
    }

    @Test
    public void monthStartsAgainAndTheTotalStays() {
        TypingStats.add(prefs, "anticonstitutionnellement", 250f, 202001);
        TypingStats.add(prefs, "mot", 50f);
        TypingStats s = TypingStats.read(prefs);
        assertEquals(2, s.words);
        assertEquals(1, s.monthWords);
        assertEquals(0.3, s.metres, 1e-9);
        assertEquals(0.05, s.monthMetres, 1e-9);
        assertEquals("anticonstitutionnellement", s.longest);
        TypingStats.clear(prefs);
        assertEquals(0, TypingStats.read(prefs).words);
    }

    @Test
    public void lastMonthsNumbersAreNotShownAsThisMonths() {
        TypingStats.add(prefs, "mot", 50f, 202001);
        assertEquals(0, TypingStats.read(prefs).monthWords);
    }

    @Test
    public void dayAndNightEachHaveTheirThemeAndTrail() {
        prefs.setAutoTheme(false);
        prefs.setTheme(KeyboardTheme.BOTTLE_DARK);
        prefs.setTrailColorOverride(0xFF00FF00);
        prefs.setAutoTheme(true);
        prefs.showThemeOf(true);
        assertEquals(KeyboardTheme.BOTTLE_DARK, prefs.getTheme());
        assertEquals(0xFF00FF00, prefs.getEffectiveTrailColor());
        prefs.showThemeOf(false);
        assertTrue(prefs.getTheme().isLight());
        prefs.setTheme(KeyboardTheme.RETRO_DARK);
        prefs.showThemeOf(true);
        assertEquals("the night is untouched", KeyboardTheme.BOTTLE_DARK, prefs.getTheme());
        prefs.showThemeOf(null);
        assertFalse(prefs.isNight());
        prefs.setAutoTheme(false);
        assertEquals("keeps what is on screen", KeyboardTheme.RETRO_DARK, prefs.getTheme());
    }

    @Test
    public void aNewKeyboardFollowsThePhoneInBlackAndWhite() {
        assertTrue(prefs.isAutoTheme());
        prefs.showThemeOf(false);
        assertEquals(KeyboardTheme.WHITE, prefs.getTheme());
        prefs.showThemeOf(true);
        assertEquals(KeyboardTheme.BLACK, prefs.getTheme());
        prefs.setTheme(KeyboardTheme.RETRO_DARK);
        prefs.showThemeOf(false);
        assertEquals("its light half comes along", KeyboardTheme.RETRO_LIGHT, prefs.getTheme());
        prefs.showThemeOf(null);
    }

    /** Widest gap between two colours, over red, green and blue. */
    private static int distance(int a, int b) {
        int most = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            most = Math.max(most, Math.abs((a >> shift & 0xFF) - (b >> shift & 0xFF)));
        }
        return most;
    }

    @Test
    public void everyNewThemeCanBeRead() {
        for (KeyboardTheme t : KeyboardTheme.values()) {
            if (t.otherHalf() == null) continue;
            assertEquals(t.name(), t, t.otherHalf().otherHalf());
            assertTrue(t.name(), t.isLight() != t.otherHalf().isLight());
            int enter = t.enterColor(t.defaultTrailColor);
            double[][] pairs = {
                {KeyboardTheme.contrast(t.keyTextColor, t.keyBgColor), 7},
                {KeyboardTheme.contrast(t.keyTextColor, t.fnKeyBgColor), 4.5},
                {KeyboardTheme.contrast(t.keyTextColor, t.trailOnKeys(t.defaultTrailColor)), 4.5},
                {KeyboardTheme.contrast(t.hintTextColor, t.keyBgColor), 4.5},
                {KeyboardTheme.contrast(t.boardTextColor, t.boardBgColor), 4.5},
                {KeyboardTheme.contrast(t.boardHintColor, t.boardBgColor), 3},
                {KeyboardTheme.contrast(KeyboardTheme.onColor(enter), enter), 4.5},
            };
            // The trail stands out by its light or by its colour, on the keys and between them.
            int trail = t.trailOnKeys(t.defaultTrailColor);
            assertTrue(t.name(), distance(trail, t.keyBgColor) >= 50 && distance(trail, t.boardBgColor) >= 50);
            for (int i = 0; i < pairs.length; i++) {
                assertTrue(t.name() + " pair " + i + ": " + pairs[i][0], pairs[i][0] >= pairs[i][1]);
            }
        }
    }

    @Test
    public void aRemovedThemeBecomesBlackOrWhite() {
        assertEquals(KeyboardTheme.BLACK, KeyboardTheme.fromName("OBSIDIAN_BLUE"));
        assertEquals(KeyboardTheme.WHITE, KeyboardTheme.fromName("LIGHT_FROST"));
    }
}
