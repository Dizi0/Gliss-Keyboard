package io.github.dizi0.gliss.settings;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.AppLocale;
import io.github.dizi0.gliss.prefs.Language;

/** Writing languages, bilingual mode, and the language of the app itself. */
final class LanguagesPage extends SettingsPage {

    LanguagesPage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        content.addView(intro(getString(R.string.lang_intro)));

        LinearLayout mine = card();
        boolean first = true;
        for (Language l : Language.values()) {
            if (!l.isAvailable()) continue;
            if (!first) mine.addView(divider());
            first = false;
            addLanguageRow(mine, l);
        }
        addSection(content, getString(R.string.lang_mine), mine);

        LinearLayout both = card();
        addSwitchRow(both, getString(R.string.lang_both),
                getString(R.string.lang_both_sub),
                prefs.isBilingualAllowed(), checked -> {
                    prefs.setBilingualAllowed(checked);
                    onLanguagesChanged();
                    activity.reopenPage(SettingsActivity.Page.LANGUAGES);
                });
        content.addView(spacer(8));
        content.addView(both, cardParams());

        LinearLayout how = card();
        how.addView(text(getString(R.string.lang_switch_title), 15, TEXT, true));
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

    private void addLanguageRow(LinearLayout parent, Language l) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(l.fullName(), 15, TEXT, false);
        boolean active = !prefs.isActiveBilingual() && prefs.getActiveLanguage() == l;
        TextView layout = text(active ? getString(R.string.layout_current, l.layoutName()) : l.layoutName(),
                12.5f, active ? ACCENT : TEXT_2, false);
        // Arabic names stay aligned with the others instead of flowing to the switch.
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        layout.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        col.addView(name);
        col.addView(layout);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(activity);
        sw.setChecked(prefs.isLanguageEnabled(l));
        sw.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && prefs.getEnabledLanguages().size() <= 1) {
                btn.setChecked(true);
                Toast.makeText(activity, getString(R.string.lang_keep_one), Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.setLanguageEnabled(l, checked);
            if (checked) prefs.setActiveId(l.tag);  // a language just added: try it at once
            onLanguagesChanged();
            activity.reopenPage(SettingsActivity.Page.LANGUAGES);
        });
        row.setOnClickListener(v -> sw.toggle());
        row.addView(sw);
        parent.addView(row);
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
            TextView chip = text(tag.isEmpty() ? getString(R.string.app_lang_system) : AppLocale.nativeName(tag),
                    14, on ? ON_ACCENT : TEXT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(rounded(on ? ACCENT : BG, on ? ACCENT : STROKE, dp(10)));
            chip.setOnClickListener(v -> {
                if (tag.equals(AppLocale.get(activity))) return;
                AppLocale.set(activity, tag);
                activity.recreate();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lp.rightMargin = dp(5);
            row.addView(chip, lp);
        }
        return row;
    }
}
