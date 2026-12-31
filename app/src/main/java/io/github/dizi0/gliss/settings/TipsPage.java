package io.github.dizi0.gliss.settings;

import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import java.util.List;

/** Animated tips. */
final class TipsPage extends SettingsPage {

    TipsPage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        boolean english = prefs.getActiveLanguage().dictionary == KeyboardPreferences.Dictionary.EN;
        LinearLayout replay = new LinearLayout(activity);
        TextView again = pill(getString(R.string.tour_replay), colors.surface2, colors.text);
        again.setOnClickListener(v -> {
            activity.tour().clear();
            prefs.setTutorialDone(false);
            activity.showPage(SettingsActivity.Page.HOME);
        });
        replay.addView(again);
        content.addView(replay);
        content.addView(spacer(10));
        addTip(content, getString(R.string.tip_swipe),
                getString(R.string.tip_swipe_text),
                swipeDemo());
        addTip(content, getString(R.string.tip_hints),
                getString(R.string.tip_hints_text),
                GestureDemoView.Demo.slide('x', QwertyLayoutModel.KEYCODE_SPACE, english ? "Great" : "Super", "!"));
        addTip(content, getString(R.string.tip_lang),
                getString(R.string.tip_lang_text),
                languageMenuDemo());
        addTip(content, getString(R.string.tip_next_lang),
                getString(R.string.tip_next_lang_text),
                GestureDemoView.Demo.slide(QwertyLayoutModel.KEYCODE_GLISS, QwertyLayoutModel.KEYCODE_SPACE,
                        "", "→ " + nextLanguageLabel()));
        addTip(content, getString(R.string.tip_period),
                getString(R.string.tip_period_text),
                GestureDemoView.Demo.doubleTap(QwertyLayoutModel.KEYCODE_SPACE,
                        english ? "See you soon" : "À bientôt", ". "));
        addTip(content, getString(R.string.tip_accents),
                getString(R.string.tip_accents_text),
                GestureDemoView.Demo.holdMenu('e', new String[] {"é", "è", "ê", "ë"}, false, 0, 1,
                        english ? "Caf" : "Tr", "è"));
        addTip(content, getString(R.string.tip_copy),
                getString(R.string.tip_copy_text),
                GestureDemoView.Demo.slide(QwertyLayoutModel.KEYCODE_GLISS, 'c', "", getString(R.string.tip_copied)));

        LinearLayout more = card();
        String[][] tips = {
            {getString(R.string.tip_wrong), getString(R.string.tip_wrong_text)},
            {getString(R.string.tip_unknown), getString(R.string.tip_unknown_text)},
            {getString(R.string.tip_cursor), getString(R.string.tip_cursor_text)},
            {getString(R.string.tip_delete), getString(R.string.tip_delete_text)},
            {getString(R.string.tip_format), getString(R.string.tip_format_text)},
            {getString(R.string.tip_units), getString(R.string.tip_units_text)},
            {getString(R.string.tip_emoji), getString(R.string.tip_emoji_text)},
            {getString(R.string.tip_dictate), getString(R.string.tip_dictate_text)},
        };
        for (int i = 0; i < tips.length; i++) {
            if (i > 0) more.addView(divider());
            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(0, dp(10), 0, dp(10));
            col.addView(text(tips[i][0], 15, colors.text, true));
            col.addView(text(tips[i][1], 13, colors.text2, false));
            more.addView(col);
        }
        addSection(content, getString(R.string.tip_more), more);
    }

    private void addTip(LinearLayout content, String title, String body, GestureDemoView.Demo demo) {
        LinearLayout card = card();
        card.addView(text(title, 16, colors.text, true));
        card.addView(caption(body));
        card.addView(demo(demo), demoParams());
        content.addView(card, cardParams());
        content.addView(spacer(6));
    }

    private String nextLanguageLabel() {
        List<KeyboardPreferences.LanguageChoice> menu = prefs.languageMenu();
        String active = prefs.getActiveId();
        for (int i = 0; i < menu.size(); i++) {
            if (menu.get(i).id.equals(active)) return menu.get((i + 1) % menu.size()).label;
        }
        return menu.get(0).label;
    }
}
