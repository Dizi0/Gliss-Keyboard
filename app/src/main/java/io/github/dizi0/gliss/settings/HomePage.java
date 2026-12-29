package io.github.dizi0.gliss.settings;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.Language;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;

/** Home menu: setup status, then one row per topic. */
final class HomePage extends SettingsPage {

    private LinearLayout setupCard;

    HomePage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        content.addView(text("Gliss", 28, TEXT, true));
        TextView sub = text(getString(R.string.home_tagline), 14, TEXT_2, false);
        sub.setPadding(0, dp(2), 0, dp(18));
        content.addView(sub);

        setupCard = new LinearLayout(activity);
        setupCard.setOrientation(LinearLayout.VERTICAL);
        content.addView(setupCard);
        refreshSetupCard();
        content.addView(spacer(10));

        LinearLayout menu = card();
        menu.setPadding(dp(6), dp(4), dp(6), dp(4));
        StringBuilder langs = new StringBuilder();
        for (Language l : prefs.getEnabledLanguages()) {
            if (langs.length() > 0) langs.append(", ");
            langs.append(l.fullName());
        }
        int words = new UserDictionaryStore(activity).getWords().size();
        Object[][] items = {
            {"🌐", getString(R.string.page_languages), langs.toString(), SettingsActivity.Page.LANGUAGES},
            {"⌨️", getString(R.string.page_keys), getString(R.string.home_keys_sub), SettingsActivity.Page.KEYS},
            {"🎨", getString(R.string.page_appearance), getString(R.string.home_appearance_sub, prefs.getTheme().label(activity)), SettingsActivity.Page.APPEARANCE},
            {"📖", getString(R.string.page_words), words == 0 ? getString(R.string.home_words_empty)
                    : getResources().getQuantityString(R.plurals.words_added, words, words), SettingsActivity.Page.DICTIONARY},
            {"💡", getString(R.string.page_tips), getString(R.string.home_tips_sub), SettingsActivity.Page.TIPS},
            {"⚙️", getString(R.string.page_advanced), getString(R.string.home_advanced_sub), SettingsActivity.Page.ADVANCED},
        };
        for (int i = 0; i < items.length; i++) {
            if (i > 0) menu.addView(divider());
            menu.addView(menuRow((String) items[i][0], (String) items[i][1], (String) items[i][2], (SettingsActivity.Page) items[i][3]));
        }
        content.addView(menu, cardParams());

        content.addView(spacer(12));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.CENTER_HORIZONTAL;
        content.addView(activity.newDockToggle(), tlp);
        content.addView(buildFooter());
    }

    private View menuRow(String icon, String title, String summary, SettingsActivity.Page page) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(14), dp(10), dp(14));
        TextView ic = text(icon, 20, TEXT, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(rounded(SURFACE_2, SURFACE_2, dp(12)));
        row.addView(ic, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(8), 0);
        col.addView(text(title, 16, TEXT, true));
        TextView s = text(summary, 12.5f, TEXT_2, false);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(s);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(text("›", 22, TEXT_2, false));
        row.setOnClickListener(v -> activity.showPage(page));
        return row;
    }

    private void refreshSetupCard() {
        if (setupCard == null) return;
        boolean enabled = isImeEnabled();
        boolean selected = isImeSelected();
        setupCard.removeAllViews();

        LinearLayout card = card();
        if (enabled && selected) {
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView ok = text("●", 14, SUCCESS, true);
            ok.setPadding(0, 0, dp(10), 0);
            row.addView(ok);
            row.addView(text(getString(R.string.setup_done), 15, TEXT, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView change = text(getString(R.string.setup_change), 14, ACCENT, true);
            change.setPadding(dp(8), dp(6), 0, dp(6));
            change.setOnClickListener(v -> showImePicker());
            row.addView(change);
            card.addView(row);
        } else {
            card.addView(text(getString(R.string.setup_title), 17, TEXT, true));
            TextView sub = text(getString(R.string.setup_sub), 13, TEXT_2, false);
            sub.setPadding(0, dp(2), 0, dp(12));
            card.addView(sub);
            card.addView(setupStep(1, getString(R.string.setup_enable), getString(R.string.setup_enable_sub), enabled,
                    v -> activity.startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))));
            card.addView(divider());
            card.addView(setupStep(2, getString(R.string.setup_select), getString(R.string.setup_select_sub), selected,
                    v -> showImePicker()));
        }
        setupCard.addView(card, cardParams());
    }

    @Override
    void refresh() {
        refreshSetupCard();
    }

    private View setupStep(int number, String title, String subtitle, boolean done, View.OnClickListener action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        TextView badge = text(done ? "✓" : String.valueOf(number), 14, done ? ON_ACCENT : TEXT, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(done ? SUCCESS : SURFACE_2, done ? SUCCESS : STROKE, dp(14)));
        row.addView(badge, new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), 0, dp(8), 0);
        col.addView(text(title, 15, TEXT, false));
        col.addView(text(subtitle, 12, TEXT_2, false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!done) {
            TextView go = pill(getString(R.string.setup_open), ACCENT, ON_ACCENT);
            go.setOnClickListener(action);
            row.addView(go);
        }
        return row;
    }

    private void showImePicker() {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showInputMethodPicker();
        }
    }

    private boolean isImeEnabled() {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return false;
        for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
            if (activity.getPackageName().equals(info.getPackageName())) {
                return true;
            }
        }
        return false;
    }

    private boolean isImeSelected() {
        String current = Settings.Secure.getString(activity.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return current != null && current.startsWith(activity.getPackageName() + "/");
    }

    private View buildFooter() {
        String version = "";
        try {
            PackageInfo pi = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            version = getString(R.string.version, pi.versionName);
        } catch (Exception ignored) {
        }
        TextView footer = text(version, 12, TEXT_2, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(8), 0, 0);
        return footer;
    }
}
