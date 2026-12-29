package io.github.dizi0.gliss.settings;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.AppLocale;
import io.github.dizi0.gliss.prefs.Language;
import java.util.ArrayList;
import java.util.List;

/** Writing languages, bilingual mode, and the language of the app itself. */
final class LanguagesPage extends SettingsPage {

    LanguagesPage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        content.addView(intro(getString(R.string.lang_intro)));

        boolean offerBoth = prefs.shouldOfferBilingual();
        if (offerBoth) {
            content.addView(bilingualOffer(SettingsActivity.Page.LANGUAGES), cardParams());
        }

        LinearLayout mine = card();
        List<Language> others = new ArrayList<>();
        for (Language l : Language.values()) {
            if (!l.isAvailable()) continue;
            if (!prefs.isLanguageEnabled(l)) {
                others.add(l);
                continue;
            }
            if (mine.getChildCount() > 0) mine.addView(divider());
            addMyLanguage(mine, l);
        }
        addSection(content, getString(R.string.lang_mine), mine);
        if (!others.isEmpty()) addOtherLanguages(content, others);

        // Offered at the top of the page the first time; then a setting like any other.
        LinearLayout both = card();
        addSwitchRow(both, getString(R.string.lang_both),
                getString(R.string.lang_both_sub),
                prefs.isBilingualAllowed(), checked -> {
                    prefs.setBilingualAllowed(checked);
                    onLanguagesChanged();
                    activity.reopenPage(SettingsActivity.Page.LANGUAGES);
                });
        if (!offerBoth) {
            content.addView(spacer(8));
            content.addView(both, cardParams());
        }

        LinearLayout how = card();
        how.addView(text(getString(R.string.lang_switch_title), 15, colors.text, true));
        how.addView(caption(getString(R.string.lang_switch_text)));
        how.addView(demo(languageMenuDemo()), demoParams());
        content.addView(spacer(8));
        content.addView(how, cardParams());

        LinearLayout appLang = card();
        appLang.addView(caption(getString(R.string.app_lang_sub)));
        appLang.addView(spacer(8));
        appLang.addView(appLanguageChooser());
        addSection(content, getString(R.string.app_lang_title), appLang);
    }

    /** One of the user's languages: a tap writes in it, the cross removes it. */
    private void addMyLanguage(LinearLayout parent, Language l) {
        boolean active = !prefs.isActiveBilingual() && prefs.getActiveLanguage() == l;
        LinearLayout row = languageRow(l, active ? getString(R.string.layout_current, l.layoutName()) : l.layoutName(), active);
        row.setOnClickListener(v -> {
            if (active) return;
            prefs.setActiveId(l.tag);
            onLanguagesChanged();
            activity.reopenPage(SettingsActivity.Page.LANGUAGES);
        });
        if (prefs.getEnabledLanguages().size() > 1) {
            row.addView(iconButton(R.drawable.ic_close, colors.text2, getString(R.string.lang_remove, l.fullName()), v -> {
                prefs.setLanguageEnabled(l, false);
                onLanguagesChanged();
                activity.reopenPage(SettingsActivity.Page.LANGUAGES);
            }), new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        parent.addView(row);
    }

    /** The others, folded under one button. */
    private void addOtherLanguages(LinearLayout content, List<Language> others) {
        LinearLayout list = card();
        list.setVisibility(View.GONE);
        for (Language l : others) {
            if (list.getChildCount() > 0) list.addView(divider());
            LinearLayout row = languageRow(l, l.layoutName(), false);
            row.addView(icon(R.drawable.ic_plus, colors.accent, 20), new LinearLayout.LayoutParams(dp(44), dp(44)));
            row.setOnClickListener(v -> {
                prefs.setLanguageEnabled(l, true);
                prefs.setActiveId(l.tag);  // a language just added: try it at once
                onLanguagesChanged();
                activity.reopenPage(SettingsActivity.Page.LANGUAGES);
            });
            list.addView(row);
        }
        TextView add = pill(getString(R.string.lang_add), colors.accentSoft, colors.accent);
        leadingIcon(add, R.drawable.ic_plus, colors.accent);
        add.setOnClickListener(v -> {
            add.setVisibility(View.GONE);
            list.setVisibility(View.VISIBLE);
            list.setAlpha(0f);
            list.setTranslationY(-dp(12));
            list.animate().alpha(1f).translationY(0f).setDuration(200).start();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(6);
        content.addView(add, lp);
        content.addView(list, cardParams());
    }

    private LinearLayout languageRow(Language l, String detail, boolean active) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        rowTouch(row);
        row.setMinimumHeight(dp(60));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(l.fullName(), 15, colors.text, active);
        TextView layout = text(detail, 12.5f, active ? colors.accent : colors.text2, false);
        // Arabic names stay aligned with the others instead of flowing to the button.
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        layout.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        col.addView(name);
        col.addView(layout);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void onLanguagesChanged() {
        activity.dock().reloadDictionary();
        refreshLivePreviewAppearance();
    }

    /** Language of the app's own text: the phone's, or one of the shipped translations. */
    private View appLanguageChooser() {
        LinearLayout row = new LinearLayout(activity);
        String cur = AppLocale.get(activity);
        for (String tag : AppLocale.CHOICES) {
            boolean on = tag.equals(cur);
            TextView chip = choiceChip(
                    tag.isEmpty() ? getString(R.string.app_lang_system) : AppLocale.nativeName(tag), 14);
            paintChoice(chip, on);
            chip.setOnClickListener(v -> {
                if (tag.equals(AppLocale.get(activity))) return;
                AppLocale.set(activity, tag);
                activity.recreate();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            if (row.getChildCount() > 0) lp.setMarginStart(dp(6));
            row.addView(chip, lp);
        }
        return row;
    }
}
