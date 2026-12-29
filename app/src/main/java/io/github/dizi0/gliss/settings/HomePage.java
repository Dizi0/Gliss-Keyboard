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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.Language;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;

/** Home: the gesture shown at once, then one tile per topic. */
final class HomePage extends SettingsPage {

    private LinearLayout setupCard;
    private TextView activePill;

    HomePage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(dp(4), 0, 0, dp(16));
        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView name = text("Gliss", 30, colors.text, true);
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);  // on the right in Arabic
        titles.addView(name);
        titles.addView(text(getString(R.string.home_tagline), 14, colors.text2, false));
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        activePill = pill(getString(R.string.setup_active), colors.surface, colors.text);
        activePill.setTextSize(12.5f);
        leadingIcon(activePill, R.drawable.ic_check, colors.success);
        activePill.setOnClickListener(v -> showImePicker());
        header.addView(activePill);
        content.addView(header);

        setupCard = new LinearLayout(activity);
        setupCard.setOrientation(LinearLayout.VERTICAL);
        content.addView(setupCard);
        refreshSetupCard();
        if (prefs.shouldOfferBilingual()) content.addView(bilingualOffer(SettingsActivity.Page.HOME), cardParams());

        LinearLayout hero = card();
        hero.setPadding(dp(12), dp(12), dp(12), dp(12));
        hero.addView(demo(swipeDemo()));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        tlp.topMargin = dp(12);
        hero.addView(activity.newDockToggle(true), tlp);
        content.addView(hero, cardParams());

        StringBuilder langs = new StringBuilder();
        for (Language l : prefs.getEnabledLanguages()) {
            if (langs.length() > 0) langs.append(", ");
            langs.append(l.name);
        }
        int words = new UserDictionaryStore(activity).getWords().size();
        addTiles(content,
                tile(R.drawable.ic_languages, getString(R.string.page_languages), langs.toString(),
                        SettingsActivity.Page.LANGUAGES),
                tile(R.drawable.ic_look, getString(R.string.page_appearance), prefs.getTheme().label(activity),
                        SettingsActivity.Page.APPEARANCE));
        addTiles(content,
                tile(R.drawable.ic_keys, getString(R.string.page_keys), getString(R.string.home_keys_sub),
                        SettingsActivity.Page.KEYS),
                tile(R.drawable.ic_words, getString(R.string.page_words), words == 0 ? getString(R.string.home_words_empty)
                        : getResources().getQuantityString(R.plurals.words_added, words, words),
                        SettingsActivity.Page.DICTIONARY));

        LinearLayout more = card();
        more.setPadding(dp(8), dp(6), dp(8), dp(6));
        more.addView(menuRow(R.drawable.ic_tips, getString(R.string.page_tips), getString(R.string.home_tips_sub),
                SettingsActivity.Page.TIPS));
        more.addView(menuRow(R.drawable.ic_advanced, getString(R.string.page_advanced), getString(R.string.home_advanced_sub),
                SettingsActivity.Page.ADVANCED));
        LinearLayout.LayoutParams mlp = cardParams();
        mlp.topMargin = dp(10);
        content.addView(more, mlp);
        content.addView(buildFooter());
    }

    private void addTiles(LinearLayout content, View left, View right) {
        LinearLayout row = new LinearLayout(activity);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        llp.setMarginEnd(dp(5));
        row.addView(left, llp);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rlp.setMarginStart(dp(5));
        row.addView(right, rlp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        content.addView(row, lp);
    }

    private View tile(int icon, String title, String summary, SettingsActivity.Page page) {
        LinearLayout tile = card();
        tile.setPadding(dp(14), dp(14), dp(14), dp(14));
        tile.setBackground(touchable(rounded(colors.surface, colors.surface, dp(20)), dp(20)));
        tile.addView(badgeIcon(icon, 40));
        TextView name = text(title, 16, colors.text, true);
        name.setPadding(0, dp(12), 0, dp(1));
        tile.addView(name);
        TextView sub = text(summary, 12.5f, colors.text2, false);
        sub.setMaxLines(2);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(sub);
        tile.setOnClickListener(v -> activity.showPage(page));
        shrinkOnPress(tile);
        return tile;
    }

    private View menuRow(int icon, String title, String summary, SettingsActivity.Page page) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        rowTouch(row);
        row.setPadding(dp(8), dp(10), dp(8), dp(10));
        row.addView(badgeIcon(icon, 40));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPaddingRelative(dp(14), 0, dp(8), 0);
        col.addView(text(title, 16, colors.text, true));
        TextView s = text(summary, 12.5f, colors.text2, false);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(s);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(icon(R.drawable.ic_chevron, colors.text2, 20));
        row.setOnClickListener(v -> activity.showPage(page));
        return row;
    }

    /** Two steps until Gliss is the keyboard, then just a word in the header. */
    private void refreshSetupCard() {
        if (setupCard == null) return;
        boolean enabled = isImeEnabled();
        boolean selected = isImeSelected();
        boolean ready = enabled && selected;
        activePill.setVisibility(ready ? View.VISIBLE : View.GONE);
        setupCard.setVisibility(ready ? View.GONE : View.VISIBLE);
        setupCard.removeAllViews();
        if (ready) return;

        LinearLayout card = card();
        card.addView(text(getString(R.string.setup_title), 17, colors.text, true));
        TextView sub = text(getString(R.string.setup_sub), 13, colors.text2, false);
        sub.setPadding(0, dp(2), 0, dp(12));
        card.addView(sub);
        card.addView(setupStep(1, getString(R.string.setup_enable), getString(R.string.setup_enable_sub), enabled,
                v -> activity.startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))));
        card.addView(divider());
        card.addView(setupStep(2, getString(R.string.setup_select), getString(R.string.setup_select_sub), selected,
                v -> showImePicker()));
        LinearLayout.LayoutParams lp = cardParams();
        lp.bottomMargin = dp(10);
        setupCard.addView(card, lp);
    }

    @Override
    void refresh() {
        refreshSetupCard();
    }

    private View setupStep(int number, String title, String subtitle, boolean done, View.OnClickListener action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        if (done) {
            ImageView ok = icon(R.drawable.ic_check, colors.surface, 18);
            ok.setBackground(rounded(colors.success, colors.success, dp(15)));
            row.addView(ok, new LinearLayout.LayoutParams(dp(30), dp(30)));
        } else {
            TextView badge = text(String.valueOf(number), 14, colors.accent, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(rounded(colors.accentSoft, colors.accentSoft, dp(15)));
            row.addView(badge, new LinearLayout.LayoutParams(dp(30), dp(30)));
        }

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPaddingRelative(dp(12), 0, dp(8), 0);
        col.addView(text(title, 15, colors.text, false));
        col.addView(text(subtitle, 12, colors.text2, false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!done) {
            TextView go = pill(getString(R.string.setup_open), colors.accent, colors.onAccent);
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
        TextView footer = text(version, 12, colors.text2, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(8), 0, 0);
        return footer;
    }
}
