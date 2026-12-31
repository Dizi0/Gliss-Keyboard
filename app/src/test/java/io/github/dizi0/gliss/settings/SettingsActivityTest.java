package io.github.dizi0.gliss.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.TypingStats;
import io.github.dizi0.gliss.ime.TypingController;
import io.github.dizi0.gliss.ime.GlissKeyboardView;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import io.github.dizi0.gliss.prefs.Language;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

/** The settings app from its menu: every page opens and its main controls act. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SettingsActivityTest {

    private SettingsActivity activity;

    @Before
    public void setUp() {
        activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    }

    private View root() {
        return activity.findViewById(android.R.id.content);
    }

    private static TextView find(View v, String text) {
        if (v instanceof TextView t && t.getText().toString().equals(text)) return t;
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView hit = find(g.getChildAt(i), text);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static <T extends View> T find(View v, Class<T> type) {
        if (type.isInstance(v)) return type.cast(v);
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                T hit = find(g.getChildAt(i), type);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static View find(View v, java.util.function.Predicate<View> wanted) {
        if (wanted.test(v)) return v;
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                View hit = find(g.getChildAt(i), wanted);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private void clickIcon(String description) {
        View v = find(root(), x -> description.equals(x.getContentDescription()));
        assertNotNull(description + " not on screen", v);
        v.performClick();
        ShadowLooper.idleMainLooper();
    }

    private void click(String text) {
        View v = find(root(), text);
        assertNotNull(text + " not on screen", v);
        while (!v.hasOnClickListeners()) v = (View) v.getParent();
        v.performClick();
        ShadowLooper.idleMainLooper();
    }

    private void click(int text) {
        click(activity.getString(text));
    }

    private boolean keyboardShown() {
        return find(root(), GlissKeyboardView.class).isShown();
    }

    @Test
    public void everyPageOpensAndBackReturnsHome() {
        int[][] pages = {
            {R.string.page_languages, R.string.lang_both}, {R.string.page_keys, R.string.keys_auto_space},
            {R.string.page_appearance, R.string.look_choose_image}, {R.string.page_words, R.string.words_none},
            {R.string.page_tips, R.string.tip_swipe}, {R.string.page_stats, R.string.stats_none},
            {R.string.page_advanced, R.string.adv_log_record},
        };
        for (int[] p : pages) {
            click(p[0]);
            assertNotNull(find(root(), activity.getString(p[1])));
            assertNull("home is gone", find(root(), activity.getString(R.string.home_tagline)));
            activity.onBackPressed();
            assertNotNull("back to home", find(root(), activity.getString(R.string.home_tagline)));
        }
    }

    @Test
    public void tourFollowsTheGesturesAndNeverHoldsTheUser() {
        assertNotNull(find(root(), activity.getString(R.string.tour_word_sub)));
        click(R.string.page_keys);  // everything else stays open
        activity.onBackPressed();
        click(R.string.dock_try);
        activity.onGesture(TypingController.Gesture.ERASE);  // any order
        assertNotNull("the first one is still next", find(root(), activity.getString(R.string.tour_word_sub)));
        activity.onGesture(TypingController.Gesture.WORD);
        assertNotNull(find(root(), activity.getString(R.string.tour_sign_sub)));
        activity.onGesture(TypingController.Gesture.SIGN);
        assertNotNull(find(root(), activity.getString(R.string.tour_done)));
        clickIcon(activity.getString(R.string.tour_close));
        assertNull(find(root(), activity.getString(R.string.tour_word)));
        click(R.string.page_tips);
        click(R.string.tour_replay);
        assertNotNull(find(root(), activity.getString(R.string.tour_word_sub)));
        clickIcon(activity.getString(R.string.tour_close));
        assertNull("closed at once", find(root(), activity.getString(R.string.tour_title)));
    }

    @Test
    public void nightThemeIsChosenDuringTheDay() {
        click(R.string.page_appearance);
        activity.prefs().setAutoTheme(true);
        activity.reopenPage(SettingsActivity.Page.APPEARANCE);
        ShadowLooper.idleMainLooper();
        click(R.string.look_night);  // rebuilds the page twice: once for the choice, once for the accent
        root().getViewTreeObserver().dispatchOnPreDraw();
        assertFalse("the screen is drawn again", root().getViewTreeObserver().dispatchOnPreDraw());
        click(KeyboardTheme.BOTTLE_DARK.label(activity));
        assertEquals(KeyboardTheme.BOTTLE_DARK, activity.prefs().getTheme());
        activity.onBackPressed();
        assertTrue("it is day", activity.prefs().getTheme() != KeyboardTheme.BOTTLE_DARK);
    }

    @Test
    public void statsShowWhatWasSwiped() {
        for (int i = 0; i < 3; i++) TypingStats.add(activity.prefs(), "bonjour", 100000f);
        click(R.string.page_stats);
        assertNotNull(find(root(), "300 m"));
        assertNotNull(find(root(), "bonjour"));
        click(R.string.stats_reset);
        assertNotNull(find(root(), activity.getString(R.string.stats_none)));
    }

    @Test
    public void testKeyboardFollowsThePageAndItsButton() {
        assertEquals(false, keyboardShown());
        click(R.string.dock_try);
        assertEquals(true, keyboardShown());
        click(R.string.dock_hide);
        assertEquals(false, keyboardShown());
        click(R.string.page_keys);
        assertEquals(true, keyboardShown());
    }

    @Test
    public void testAreaSpeaksTheAppLanguage() {
        assertNotNull(find(root(), "Search"));
        assertNull(find(root(), "Recherche"));
    }

    @Test
    @Config(sdk = 34, qualifiers = "fr")
    public void testAreaSpeaksFrenchToo() {
        assertNotNull(find(root(), "Recherche"));
        assertNotNull(find(root(), "Mot de passe"));
    }

    @Test
    public void switchesAndThemesAreSaved() {
        KeyboardPreferences prefs = new KeyboardPreferences(activity);
        click(R.string.page_keys);
        boolean before = prefs.isShowNumberRow();
        click(R.string.keys_number_row);
        assertEquals(!before, prefs.isShowNumberRow());
        activity.onBackPressed();
        click(R.string.page_appearance);
        KeyboardTheme other = prefs.getTheme() == KeyboardTheme.values()[0] ? KeyboardTheme.values()[1] : KeyboardTheme.values()[0];
        click(other.label(activity));
        assertEquals(other, prefs.getTheme());
    }

    @Test
    public void keyShapeIsChosenAndKeptWithAnotherTheme() {
        KeyboardPreferences prefs = new KeyboardPreferences(activity);
        assertEquals(KeyboardPreferences.KeyShape.ROUNDED, prefs.getKeyShape());
        click(R.string.page_appearance);
        click(R.string.look_shape_square);
        assertEquals(KeyboardPreferences.KeyShape.SQUARE, prefs.getKeyShape());
        click(KeyboardTheme.RETRO_DARK.label(activity));
        assertEquals(KeyboardPreferences.KeyShape.SQUARE, prefs.getKeyShape());
    }

    @Test
    public void theAppWearsTheAccentOfTheTheme() {
        int before = activity.palette().accent;
        click(R.string.page_appearance);
        click(KeyboardTheme.RETRO_DARK.label(activity));
        assertNotEquals(before, activity.palette().accent);
        assertNotNull("still on the page", find(root(), activity.getString(R.string.look_choose_image)));
        assertEquals(true, keyboardShown());
    }

    @Test
    public void everyAccentIsReadableInLightAndDark() {
        int[] accents = {0xFF000000, 0xFFFFFFFF, 0xFF00E5FF, 0xFFFFD54F, 0xFF1A237E, 0xFF5CA8FF, 0xFFFF5722, 0xFF808080};
        for (int accent : accents) {
            for (boolean dark : new boolean[] {false, true}) {
                Palette p = new Palette(dark, accent);
                String which = Integer.toHexString(accent) + (dark ? " dark" : " light");
                assertTrue(which, Palette.contrast(p.accent, p.surface) >= 4.5);
                assertTrue(which, Palette.contrast(p.accent, p.bg) >= 4.5);
                assertTrue(which, Palette.contrast(p.onAccent, p.accent) >= 4.5);
                assertTrue(which, Palette.contrast(p.text2, p.surface2) >= 4.5);
            }
        }
    }

    @Test
    public void languagesAreAddedAndRemoved() {
        KeyboardPreferences prefs = new KeyboardPreferences(activity);
        click(R.string.page_languages);
        assertEquals(false, prefs.isLanguageEnabled(Language.DE_DE));
        click(R.string.lang_add);
        click(Language.DE_DE.fullName());
        assertEquals(true, prefs.isLanguageEnabled(Language.DE_DE));
        assertEquals("used at once", Language.DE_DE, prefs.getActiveLanguage());
        clickIcon(activity.getString(R.string.lang_remove, Language.DE_DE.fullName()));
        assertEquals(false, prefs.isLanguageEnabled(Language.DE_DE));
    }

    @Test
    public void wordsAreAddedAndRemoved() {
        UserDictionaryStore words = new UserDictionaryStore(activity);
        click(R.string.page_words);
        assertTrue(find(root(), activity.getString(R.string.words_none)).isShown());
        ((TextView) find(root(), v -> v instanceof EditText e && e.isShown()
                && activity.getString(R.string.words_new).contentEquals(e.getHint()))).setText("Zorglub");
        click(R.string.add);
        assertTrue(words.getWords().contains("Zorglub"));
        assertTrue(find(root(), "Zorglub").isShown());
        clickIcon(activity.getString(R.string.delete_word_prompt, "Zorglub"));
        assertTrue(words.getWords().isEmpty());
        assertTrue(find(root(), activity.getString(R.string.words_none)).isShown());
    }

    @Test
    public void backClosesTheColourPickerBeforeThePage() {
        click(R.string.page_appearance);
        clickIcon(activity.getString(R.string.look_other_colour));
        assertNotNull(find(root(), activity.getString(R.string.look_hue)));
        activity.onBackPressed();
        assertNull(find(root(), activity.getString(R.string.look_hue)));
        assertNotNull("still on the page", find(root(), activity.getString(R.string.look_choose_image)));
    }

    @Test
    public void fileButtonsAskForTheRightFile() {
        click(R.string.page_advanced);
        click(R.string.action_import);
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, nextIntent().getAction());
        click(R.string.action_export);
        Intent export = nextIntent();
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, export.getAction());
        assertTrue(export.getStringExtra(Intent.EXTRA_TITLE).startsWith("gliss_profil_"));
    }

    private Intent nextIntent() {
        Intent i = Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
        assertNotNull(i);
        return i;
    }

    @Test
    public void bilingualModeIsOfferedOnceToThoseWhoWriteInBoth() {
        KeyboardPreferences prefs = new KeyboardPreferences(activity);
        prefs.setLanguageEnabled(Language.FR_FR, true);
        prefs.setLanguageEnabled(Language.EN_US, true);
        click(R.string.page_languages);
        click(R.string.both_offer_yes);
        assertTrue(prefs.isActiveBilingual());
        assertNull("asked once", find(root(), activity.getString(R.string.both_offer_yes)));
    }

    @Test
    public void refusingTheBilingualOfferChangesNothing() {
        KeyboardPreferences prefs = new KeyboardPreferences(activity);
        prefs.setLanguageEnabled(Language.FR_FR, true);
        prefs.setLanguageEnabled(Language.EN_US, true);
        click(R.string.page_languages);
        click(R.string.both_offer_no);
        assertFalse(prefs.isBilingualAllowed());
        assertFalse(prefs.shouldOfferBilingual());
    }

    @Test
    public void everyWritingLanguageUsesItsOwnDictionary() {
        KeyboardPreferences prefs = new KeyboardPreferences(activity);
        for (Language l : Language.values()) {
            prefs.setLanguageEnabled(l, true);
            prefs.setActiveId(l.tag);
            assertEquals(l.tag, l.dictionary, prefs.getLanguageMode().dictionaries[0]);
        }
    }

    @Test
    @Config(qualifiers = "ar-ldrtl")
    public void appSpeaksArabicFromTheRight() {
        assertEquals(View.LAYOUT_DIRECTION_RTL, root().getLayoutDirection());
        click("اللغات");
        assertNotNull(find(root(), "لغاتي"));
        assertEquals("keys keep their place", View.LAYOUT_DIRECTION_LTR,
                find(root(), GlissKeyboardView.class).getLayoutDirection());
    }

    @Test
    @Config(qualifiers = "ar-rMA-ldrtl")
    public void anArabicPhoneStartsWithTheArabicOfItsCountry() {
        KeyboardPreferences prefs = new KeyboardPreferences(activity);
        assertEquals(Language.AR_MAGHREB, prefs.getEnabledLanguages().get(0));
        assertEquals(Language.AR_MAGHREB, prefs.getActiveLanguage());
    }
}
