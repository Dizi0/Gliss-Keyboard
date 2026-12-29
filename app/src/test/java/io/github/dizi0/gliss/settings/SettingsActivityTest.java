package io.github.dizi0.gliss.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.ime.GlissKeyboardView;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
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
            {R.string.page_appearance, R.string.look_choose_image}, {R.string.page_words, R.string.words_card},
            {R.string.page_tips, R.string.tip_swipe}, {R.string.page_advanced, R.string.adv_log_record},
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
    public void backClosesTheColourPickerBeforeThePage() {
        click(R.string.page_appearance);
        click("+");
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
}
