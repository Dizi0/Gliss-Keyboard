package io.github.dizi0.gliss.settings;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.Language;
import java.util.ArrayList;
import java.util.List;

/** One page of the app. Built anew each time it is shown. */
abstract class SettingsPage extends SettingsUi {

    final SettingsActivity activity;
    final KeyboardPreferences prefs;
    /** Run after each change: views that show the current choice. */
    final List<Runnable> selectionRefreshers = new ArrayList<>();

    SettingsPage(SettingsActivity activity) {
        super(activity, activity.palette());
        this.activity = activity;
        this.prefs = activity.prefs();
    }

    abstract void build(LinearLayout content);

    /** Back on screen: what may have changed outside the app. */
    void refresh() {}

    /** A gesture of the tour was made on the test keyboard for the first time. */
    void onGesture() {}

    /** The test keyboard was shown or hidden. */
    void onDockToggled() {}

    final void refreshSelections() {
        for (Runnable r : selectionRefreshers) {
            r.run();
        }
    }

    final void refreshLivePreviewAppearance() {
        activity.refreshLivePreviewAppearance();
    }

    /** Writes in French and English: suggests doing it without switching language. Asked once. */
    View bilingualOffer(SettingsActivity.Page here) {
        LinearLayout card = card();
        card.addView(text(getString(R.string.lang_both), 16, colors.text, true));
        card.addView(caption(getString(R.string.both_offer_text)));
        LinearLayout buttons = new LinearLayout(activity);
        buttons.setPadding(0, dp(8), 0, 0);
        TextView yes = pill(getString(R.string.both_offer_yes), colors.accent, colors.onAccent);
        yes.setOnClickListener(v -> answerBilingual(true, here));
        buttons.addView(yes);
        TextView no = pill(getString(R.string.both_offer_no), colors.surface2, colors.text);
        no.setOnClickListener(v -> answerBilingual(false, here));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.setMarginStart(dp(8));
        buttons.addView(no, nlp);
        card.addView(buttons);
        return card;
    }

    private void answerBilingual(boolean yes, SettingsActivity.Page here) {
        prefs.answerBilingualOffer(yes);
        if (yes) {
            activity.dock().reloadDictionary();
            refreshLivePreviewAppearance();
        }
        activity.reopenPage(here);
    }

    // Animated demos

    GestureDemoView.Demo languageMenuDemo() {
        List<KeyboardPreferences.LanguageChoice> menu = prefs.languageMenu();
        String[] ids = new String[menu.size()];
        String[] labels = new String[menu.size()];
        int cur = 0;
        String active = prefs.getActiveId();
        for (int i = 0; i < labels.length; i++) {
            ids[i] = menu.get(i).id;
            labels[i] = menu.get(i).label;
            if (menu.get(i).id.equals(active)) cur = i;
        }
        String from = ids[cur];
        QwertyLayoutModel.Mode toMode;
        String toLabel;
        if (labels.length < 2) {
            // One language only: the demo shows a second one anyway.
            Language other = prefs.getActiveLanguage().dictionary == KeyboardPreferences.Dictionary.EN
                    ? Language.FR_FR : Language.EN_US;
            labels = new String[] {labels[0], other.fullName()};
            toMode = other.layout;
            toLabel = other.name;
        } else {
            toMode = null;
            toLabel = null;
        }
        int pre = (cur + 1) % labels.length;
        int pick = labels.length > 2 ? (pre + 1) % labels.length : pre;
        if (toMode == null) {
            toMode = prefs.languageOf(ids[pick]).layout;
            toLabel = prefs.spaceLabelFor(ids[pick]);
        }
        return GestureDemoView.Demo.holdMenu(QwertyLayoutModel.KEYCODE_SPACE, labels, true, pre, pick,
                "", "→ " + labels[pick])
                .switchingKeyboard(prefs.languageOf(from).layout, prefs.spaceLabelFor(from), toMode, toLabel);
    }

    /** Sideways scroll to keep when the page is rebuilt in other colours. */
    int sideScroll() {
        return 0;
    }

    void restoreSideScroll(int x) {}

    View demo(GestureDemoView.Demo d) {
        // The tips show Latin words: an Arabic keyboard demonstrates them on QWERTY.
        QwertyLayoutModel.Mode mode = prefs.getDefaultLayout() == QwertyLayoutModel.Mode.ARABIC && !d.isArabic()
                ? QwertyLayoutModel.Mode.QWERTY : prefs.getDefaultLayout();
        GestureDemoView v = new GestureDemoView(activity, mode, prefs.getTheme(),
                prefs.getEffectiveTrailColor(), prefs.getSpaceLabel(), d, false);
        v.setClipToOutline(true);
        v.setBackground(rounded(prefs.getTheme().boardBgColor, prefs.getTheme().boardBgColor, dp(14)));
        return v;
    }

    /** The word the demos write, in the language in use. */
    GestureDemoView.Demo swipeDemo() {
        String word = switch (prefs.getActiveLanguage().dictionary) {
            case EN -> "hello";
            case AR -> "مرحبا";
            case ES -> "hola";
            case DE -> "danke";
            case IT -> "ciao";
            case PT -> "obrigado";
            case NL -> "bedankt";
            case FR -> "bonjour";
        };
        return GestureDemoView.Demo.swipe(word, "", word + " ");
    }

    LinearLayout.LayoutParams demoParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        return lp;
    }
}
