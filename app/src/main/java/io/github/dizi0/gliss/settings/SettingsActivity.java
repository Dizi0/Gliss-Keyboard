package io.github.dizi0.gliss.settings;

import io.github.dizi0.gliss.R;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import io.github.dizi0.gliss.engine.NativeSwipeEngine;
import io.github.dizi0.gliss.ime.CandidatesBarView;
import io.github.dizi0.gliss.ime.EmojiPanelView;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.ime.GlissKeyboardView;
import io.github.dizi0.gliss.ime.TypingController;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.prefs.AppLocale;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.UserHistory;
import io.github.dizi0.gliss.input.AsyncCandidatesDispatcher;
import io.github.dizi0.gliss.input.FastTouchDispatcher;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import io.github.dizi0.gliss.prefs.Language;
import io.github.dizi0.gliss.prefs.ProfileBackup;
import io.github.dizi0.gliss.prefs.TextShortcutsStore;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Companion app: a home menu leading to languages, typing and keys, appearance, personal words,
 * animated tips and advanced settings, with the real keyboard docked at the bottom to try changes.
 */
public final class SettingsActivity extends Activity {

    private static final int BG = Color.parseColor("#0E1117");
    private static final int SURFACE = Color.parseColor("#161B22");
    private static final int SURFACE_2 = Color.parseColor("#1F2630");
    private static final int STROKE = Color.parseColor("#262D38");
    private static final int TEXT = Color.parseColor("#E9EDF3");
    private static final int TEXT_2 = Color.parseColor("#93A0B2");
    private static final int ACCENT = Color.parseColor("#5CA8FF");
    private static final int ON_ACCENT = Color.parseColor("#0B1018");
    private static final int SUCCESS = Color.parseColor("#3DD68C");
    private static final int WARN = Color.parseColor("#FFB020");

    private static final int[] TRAIL_SWATCHES = {
        Color.parseColor("#5CA8FF"), Color.parseColor("#FF5722"), Color.parseColor("#00E5FF"),
        Color.parseColor("#2ECC71"), Color.parseColor("#BB86FC"), Color.parseColor("#FFD54F"),
        Color.parseColor("#FFFFFF"),
    };

    private final ExecutorService previewExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GlissPreviewInit");
        t.setDaemon(true);
        return t;
    });

    private KeyboardPreferences prefs;
    private UserDictionaryStore userDict;

    private LinearLayout setupCard;
    private LinearLayout userWordsContainer;
    private final List<Runnable> selectionRefreshers = new ArrayList<>();

    // Docked live keyboard preview
    private LinearLayout previewDock;
    private EditText testInput;
    private android.view.inputmethod.InputConnection testConnection;
    private TypingController previewTyping;
    private CandidatesBarView previewBar;
    private GlissKeyboardView previewKeyboard;
    private EmojiPanelView previewEmoji;
    private volatile NativeSwipeEngine previewEngine;
    private AsyncCandidatesDispatcher previewDispatcher;
    private TextView previewToggle;
    private boolean previewWanted = true;

    /** The pages of the app: a home menu, then one page per topic. */
    private enum Page { HOME, LANGUAGES, KEYS, APPEARANCE, DICTIONARY, TIPS, ADVANCED }

    private FrameLayout pageHost;
    private Page currentPage = Page.HOME;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new KeyboardPreferences(this);
        userDict = new UserDictionaryStore(this);
        previewDispatcher = AsyncCandidatesDispatcher.forSwipeEngine();
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            requestMicPermission();
        }
        // The docked test keyboard is the keyboard of this screen: never pop the system one over it.
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(BG);
        screen.setFitsSystemWindows(true);
        pageHost = new FrameLayout(this);
        screen.addView(pageHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        screen.addView(buildLiveKeyboardDock());
        setContentView(screen);

        Page start = Page.HOME;
        if (savedInstanceState != null) {
            try {
                start = Page.valueOf(savedInstanceState.getString(STATE_PAGE, Page.HOME.name()));
            } catch (IllegalArgumentException ignored) {
                // Unknown page name: home.
            }
        }
        showPage(start);
        initPreviewEngineAsync();
    }

    private static final String STATE_PAGE = "page";

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_PAGE, currentPage.name());
    }

    @Override
    public void onBackPressed() {
        if (colorPanelCancel != null) {
            colorPanelCancel.run();
        } else if (currentPage != Page.HOME) {
            showPage(Page.HOME);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        if (previewTyping != null) previewTyping.flushLog();
        if (previewTyping != null) previewTyping.stopDictation();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSetupCard();
        refreshGestureLogStatus();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            refreshSetupCard();
        }
    }

    @Override
    protected void onDestroy() {
        if (previewDispatcher != null) {
            previewDispatcher.shutdown();
        }
        NativeSwipeEngine eng = previewEngine;
        if (eng != null) {
            previewExec.execute(eng::shutdown);
        }
        previewExec.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------------------------------------
    // Navigation
    // ------------------------------------------------------------------------------------------

    private void showPage(Page page) {
        currentPage = page;
        colorPanelCancel = null;
        selectionRefreshers.clear();
        setupCard = null;
        userWordsContainer = null;
        gestureLogStatus = null;
        previewToggle = null;
        pageHost.removeAllViews();
        // The test keyboard shows where it matters (appearance, keys); elsewhere on demand.
        previewWanted = page == Page.APPEARANCE || page == Page.KEYS;
        if (previewDock != null) {
            if (previewEmoji != null && previewEmoji.getVisibility() == View.VISIBLE) showPreviewEmoji(false);
            previewDock.setVisibility(previewWanted ? View.VISIBLE : View.GONE);
        }

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        if (page != Page.HOME) column.addView(buildTopBar(pageTitle(page)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), page == Page.HOME ? dp(24) : dp(4), dp(16), dp(24));
        scroll.addView(content);
        column.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        switch (page) {
            case HOME -> buildHome(content);
            case LANGUAGES -> buildLanguagesPage(content);
            case KEYS -> buildKeysPage(content);
            case APPEARANCE -> buildAppearancePage(content);
            case DICTIONARY -> buildDictionaryPage(content);
            case TIPS -> buildTipsPage(content);
            case ADVANCED -> buildAdvancedPage(content);
        }
        pageHost.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        refreshDockToggle();
    }

    private String pageTitle(Page page) {
        return switch (page) {
            case LANGUAGES -> getString(R.string.page_languages);
            case KEYS -> getString(R.string.page_keys);
            case APPEARANCE -> getString(R.string.page_appearance);
            case DICTIONARY -> getString(R.string.page_words);
            case TIPS -> getString(R.string.page_tips);
            case ADVANCED -> getString(R.string.page_advanced);
            default -> "Gliss";
        };
    }

    /** Back arrow, page title, and the button that shows or hides the test keyboard. */
    private View buildTopBar(String title) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(8), dp(12), dp(8));
        TextView back = text("←", 22, TEXT, false);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> showPage(Page.HOME));
        bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        bar.addView(text(title, 20, TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        previewToggle = pill("", SURFACE_2, TEXT);
        previewToggle.setOnClickListener(v -> toggleDock());
        bar.addView(previewToggle);
        return bar;
    }

    private void toggleDock() {
        previewWanted = !previewWanted;
        previewDock.setVisibility(previewWanted ? View.VISIBLE : View.GONE);
        refreshDockToggle();
    }

    private void refreshDockToggle() {
        if (previewToggle != null) {
            previewToggle.setText(previewWanted ? getString(R.string.dock_hide) : getString(R.string.dock_try));
        }
    }

    // ------------------------------------------------------------------------------------------
    // Home
    // ------------------------------------------------------------------------------------------

    private void buildHome(LinearLayout content) {
        content.addView(text("Gliss", 28, TEXT, true));
        TextView sub = text(getString(R.string.home_tagline), 14, TEXT_2, false);
        sub.setPadding(0, dp(2), 0, dp(18));
        content.addView(sub);

        setupCard = new LinearLayout(this);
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
        int words = userDict.getWords().size();
        Object[][] items = {
            {"🌐", getString(R.string.page_languages), langs.toString(), Page.LANGUAGES},
            {"⌨️", getString(R.string.page_keys), getString(R.string.home_keys_sub), Page.KEYS},
            {"🎨", getString(R.string.page_appearance), getString(R.string.home_appearance_sub, prefs.getTheme().label(this)), Page.APPEARANCE},
            {"📖", getString(R.string.page_words), words == 0 ? getString(R.string.home_words_empty)
                    : getResources().getQuantityString(R.plurals.words_added, words, words), Page.DICTIONARY},
            {"💡", getString(R.string.page_tips), getString(R.string.home_tips_sub), Page.TIPS},
            {"⚙️", getString(R.string.page_advanced), getString(R.string.home_advanced_sub), Page.ADVANCED},
        };
        for (int i = 0; i < items.length; i++) {
            if (i > 0) menu.addView(divider());
            menu.addView(menuRow((String) items[i][0], (String) items[i][1], (String) items[i][2], (Page) items[i][3]));
        }
        content.addView(menu, cardParams());

        content.addView(spacer(12));
        previewToggle = pill("", SURFACE_2, TEXT);
        previewToggle.setOnClickListener(v -> toggleDock());
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.CENTER_HORIZONTAL;
        content.addView(previewToggle, tlp);
        content.addView(buildFooter());
    }

    private View menuRow(String icon, String title, String summary, Page page) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(14), dp(10), dp(14));
        TextView ic = text(icon, 20, TEXT, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(rounded(SURFACE_2, SURFACE_2, dp(12)));
        row.addView(ic, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(8), 0);
        col.addView(text(title, 16, TEXT, true));
        TextView s = text(summary, 12.5f, TEXT_2, false);
        s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(s);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(text("›", 22, TEXT_2, false));
        row.setOnClickListener(v -> showPage(page));
        return row;
    }

    private void refreshSetupCard() {
        if (setupCard == null) return;
        boolean enabled = isImeEnabled();
        boolean selected = isImeSelected();
        setupCard.removeAllViews();

        LinearLayout card = card();
        if (enabled && selected) {
            LinearLayout row = new LinearLayout(this);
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
                    v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))));
            card.addView(divider());
            card.addView(setupStep(2, getString(R.string.setup_select), getString(R.string.setup_select_sub), selected,
                    v -> showImePicker()));
        }
        setupCard.addView(card, cardParams());
    }

    // ------------------------------------------------------------------------------------------
    // Languages
    // ------------------------------------------------------------------------------------------

    private void buildLanguagesPage(LinearLayout content) {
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
                    pageHost.post(() -> showPage(Page.LANGUAGES));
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
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(this);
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
        Switch sw = new Switch(this);
        sw.setChecked(prefs.isLanguageEnabled(l));
        sw.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && prefs.getEnabledLanguages().size() <= 1) {
                btn.setChecked(true);
                Toast.makeText(this, getString(R.string.lang_keep_one), Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.setLanguageEnabled(l, checked);
            if (checked) prefs.setActiveId(l.tag);  // a language just added: try it at once
            onLanguagesChanged();
            pageHost.post(() -> showPage(Page.LANGUAGES));
        });
        row.setOnClickListener(v -> sw.toggle());
        row.addView(sw);
        parent.addView(row);
    }

    private void onLanguagesChanged() {
        reloadPreviewDictionary();
        refreshLivePreviewAppearance();
    }

    // ------------------------------------------------------------------------------------------
    // Typing and keys
    // ------------------------------------------------------------------------------------------

    private void buildKeysPage(LinearLayout content) {
        LinearLayout keys = card();
        addSwitchRow(keys, getString(R.string.keys_number_row), getString(R.string.keys_number_row_sub),
                prefs.isShowNumberRow(), checked -> {
                    prefs.setShowNumberRow(checked);
                    refreshLivePreviewAppearance();
                });
        keys.addView(divider());
        addSwitchRow(keys, getString(R.string.keys_hints), getString(R.string.keys_hints_sub),
                prefs.isShowKeyHints(), checked -> {
                    prefs.setShowKeyHints(checked);
                    refreshLivePreviewAppearance();
                });
        addSection(content, getString(R.string.keys_keyboard), keys);

        LinearLayout side = card();
        side.addView(caption(getString(R.string.keys_side_intro)));
        side.addView(label(getString(R.string.keys_left_space)));
        side.addView(sideKeyChooser(true));
        side.addView(label(getString(R.string.keys_right_space)));
        side.addView(sideKeyChooser(false));
        addSection(content, getString(R.string.keys_side_title), side);

        LinearLayout writing = card();
        addSwitchRow(writing, getString(R.string.keys_auto_space), getString(R.string.keys_auto_space_sub),
                prefs.isAutoSpace(), prefs::setAutoSpace);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_auto_cap), getString(R.string.keys_auto_cap_sub),
                prefs.isAutoCap(), prefs::setAutoCap);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_autocorrect),
                getString(R.string.keys_autocorrect_sub),
                prefs.isAutoCorrect(), prefs::setAutoCorrect);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_double_space), getString(R.string.keys_double_space_sub),
                prefs.isDoubleSpacePeriod(), prefs::setDoubleSpacePeriod);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_swipe_undo), getString(R.string.keys_swipe_undo_sub),
                prefs.isSwipeUndoBackspace(), prefs::setSwipeUndoBackspace);
        addSection(content, getString(R.string.keys_writing), writing);

        LinearLayout haptic = card();
        addSwitchRow(haptic, getString(R.string.keys_vibration), getString(R.string.keys_vibration_sub),
                prefs.isHapticEnabled(), checked -> {
                    prefs.setHapticEnabled(checked);
                    refreshLivePreviewAppearance();
                });
        addSlider(haptic, getString(R.string.keys_strength), " ms", 4, 50, prefs.getHapticDurationMs(), val -> {
            prefs.setHapticDurationMs(val);
            refreshLivePreviewAppearance();
        });
        addSection(content, getString(R.string.keys_vibration), haptic);
    }

    /** Language of the app's own text: the phone's, or one of the shipped translations. */
    private View appLanguageChooser() {
        LinearLayout row = new LinearLayout(this);
        String cur = AppLocale.get(this);
        for (String tag : AppLocale.CHOICES) {
            boolean on = tag.equals(cur);
            TextView chip = text(tag.isEmpty() ? getString(R.string.app_lang_system) : AppLocale.nativeName(tag),
                    14, on ? ON_ACCENT : TEXT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(rounded(on ? ACCENT : BG, on ? ACCENT : STROKE, dp(10)));
            chip.setOnClickListener(v -> {
                if (tag.equals(AppLocale.get(this))) return;
                AppLocale.set(this, tag);
                recreate();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lp.rightMargin = dp(5);
            row.addView(chip, lp);
        }
        return row;
    }

    /** A row of the characters a key beside the space bar can type; the current one highlighted. */
    private View sideKeyChooser(boolean left) {
        LinearLayout row = new LinearLayout(this);
        List<TextView> chips = new ArrayList<>();
        Runnable refresh = () -> {
            char cur = left ? prefs.getLeftOfSpace() : prefs.getRightOfSpace();
            for (int i = 0; i < chips.size(); i++) {
                boolean on = KeyboardPreferences.SIDE_KEY_CHOICES[i] == cur;
                chips.get(i).setTextColor(on ? ON_ACCENT : TEXT);
                chips.get(i).setBackground(rounded(on ? ACCENT : BG, on ? ACCENT : STROKE, dp(10)));
            }
        };
        for (char ch : KeyboardPreferences.SIDE_KEY_CHOICES) {
            TextView chip = text(String.valueOf(ch), 18, TEXT, true);
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(v -> {
                if (left) prefs.setSideKeys(ch, prefs.getRightOfSpace());
                else prefs.setSideKeys(prefs.getLeftOfSpace(), ch);
                refreshLivePreviewAppearance();
            });
            chips.add(chip);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lp.rightMargin = dp(5);
            row.addView(chip, lp);
        }
        selectionRefreshers.add(refresh);
        refresh.run();
        return row;
    }

    // ------------------------------------------------------------------------------------------
    // Appearance
    // ------------------------------------------------------------------------------------------

    private void buildAppearancePage(LinearLayout content) {
        content.addView(intro(getString(R.string.look_intro)));
        // The custom tile shows the user's colours even while another theme is in use.
        int[] custom = prefs.getCustomColors();
        KeyboardTheme.CUSTOM.setCustomColors(custom[0], custom[1], custom[2], custom[3]);

        LinearLayout themes = card();
        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(3);
        for (KeyboardTheme t : KeyboardTheme.values()) {
            android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams(
                    android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                    android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            grid.addView(themeTile(t), lp);
        }
        themes.addView(grid);

        // "Personnalisé": four colours to choose, shown while that theme is selected.
        LinearLayout mine = new LinearLayout(this);
        mine.setOrientation(LinearLayout.VERTICAL);
        mine.setPadding(0, dp(10), 0, 0);
        mine.addView(divider());
        String[] names = {getString(R.string.look_bg), getString(R.string.look_keys), getString(R.string.look_letters), getString(R.string.look_accent)};
        String[] subs = {getString(R.string.look_bg_sub), getString(R.string.look_keys_sub), getString(R.string.look_letters_sub),
                getString(R.string.look_accent_sub)};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            mine.addView(colorRow(names[i], subs[i], () -> prefs.getCustomColors()[idx], col -> {
                int[] c = prefs.getCustomColors();
                c[idx] = col;
                prefs.setCustomColors(c);
                refreshLivePreviewAppearance();
            }));
        }
        Runnable mineRefresh = () -> mine.setVisibility(
                prefs.getTheme() == KeyboardTheme.CUSTOM ? View.VISIBLE : View.GONE);
        selectionRefreshers.add(mineRefresh);
        mineRefresh.run();
        themes.addView(mine);
        addSection(content, getString(R.string.look_theme), themes);

        LinearLayout trail = card();
        trail.addView(label(getString(R.string.look_colour)));
        LinearLayout colorRow = new LinearLayout(this);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int col : TRAIL_SWATCHES) {
            View swatch = new View(this);
            Runnable refresh = () -> swatch.setBackground(swatchDrawable(col, prefs.getEffectiveTrailColor() == col));
            selectionRefreshers.add(refresh);
            refresh.run();
            swatch.setOnClickListener(v -> {
                prefs.setTrailColorOverride(col);
                refreshLivePreviewAppearance();
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(34), dp(34));
            slp.rightMargin = dp(8);
            colorRow.addView(swatch, slp);
        }
        // Any other colour: the picker.
        TextView more = text("+", 18, TEXT, true);
        more.setGravity(Gravity.CENTER);
        Runnable moreRefresh = () -> {
            int cur = prefs.getEffectiveTrailColor();
            boolean other = true;
            for (int c : TRAIL_SWATCHES) if (c == cur) other = false;
            more.setBackground(other ? swatchDrawable(cur, true) : rounded(SURFACE_2, STROKE, dp(17)));
            more.setTextColor(other ? (KeyboardTheme.isLightColor(cur) ? Color.BLACK : Color.WHITE) : TEXT);
        };
        selectionRefreshers.add(moreRefresh);
        moreRefresh.run();
        more.setOnClickListener(v -> pickColor(getString(R.string.look_trail_colour), prefs.getEffectiveTrailColor(), col -> {
            prefs.setTrailColorOverride(col);
            refreshLivePreviewAppearance();
        }));
        colorRow.addView(more, new LinearLayout.LayoutParams(dp(34), dp(34)));
        HorizontalScrollView colorScroll = new HorizontalScrollView(this);
        colorScroll.setHorizontalScrollBarEnabled(false);
        colorScroll.addView(colorRow);
        trail.addView(colorScroll);
        addSlider(trail, getString(R.string.look_thickness), "", 2, 14, prefs.getTrailWidthDp(), val -> {
            prefs.setTrailWidthDp(val);
            refreshLivePreviewAppearance();
        });
        addSwitchRow(trail, getString(R.string.look_show_trail), getString(R.string.look_show_trail_sub),
                prefs.isShowTrail(), checked -> {
                    prefs.setShowTrail(checked);
                    refreshLivePreviewAppearance();
                });
        addSection(content, getString(R.string.look_trail), trail);

        addSection(content, getString(R.string.look_bg_image), buildBackgroundCard());

        LinearLayout size = card();
        addSlider(size, getString(R.string.look_height), "", 180, 320, prefs.getKeyboardHeightDp(), val -> {
            prefs.setKeyboardHeightDp(val);
            refreshLivePreviewAppearance();
        });
        addSection(content, getString(R.string.look_size), size);
    }

    private GradientDrawable swatchDrawable(int col, boolean selected) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(col);
        gd.setStroke(selected ? dp(3) : dp(1), selected ? TEXT : STROKE);
        return gd;
    }

    private interface ColorSupplier {
        int get();
    }

    /** A labelled colour: tapping it opens the picker. */
    private View colorRow(String title, String subtitle, ColorSupplier current, IntConsumer onPick) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 15, TEXT, false));
        col.addView(text(subtitle, 12.5f, TEXT_2, false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View swatch = new View(this);
        Runnable refresh = () -> swatch.setBackground(rounded(current.get(), STROKE, dp(10)));
        selectionRefreshers.add(refresh);
        refresh.run();
        row.addView(swatch, new LinearLayout.LayoutParams(dp(48), dp(34)));
        row.setOnClickListener(v -> pickColor(title, current.get(), onPick));
        return row;
    }

    private static final int[] PICKER_PRESETS = {
        Color.parseColor("#000000"), Color.parseColor("#121418"), Color.parseColor("#2B2F38"),
        Color.parseColor("#5B6170"), Color.parseColor("#C6CFDC"), Color.parseColor("#FFFFFF"),
        Color.parseColor("#FF5722"), Color.parseColor("#FF4081"), Color.parseColor("#BB86FC"),
        Color.parseColor("#5CA8FF"), Color.parseColor("#00E5FF"), Color.parseColor("#2ECC71"),
        Color.parseColor("#FFD54F"), Color.parseColor("#8D6E63"), Color.parseColor("#1A237E"),
        Color.parseColor("#004D40"), Color.parseColor("#4A148C"), Color.parseColor("#3E2723"),
    };

    /**
     * Colour picker: ready-made colours plus hue / intensity / brightness sliders. The keyboard
     * follows each move; "Annuler" puts the previous colour back.
     */
    private void pickColor(String title, int initial, IntConsumer onPick) {
        float[] hsv = new float[3];
        Color.colorToHSV(initial, hsv);
        int[] chosen = {initial};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        View preview = new View(this);
        TextView hex = text("", 13, TEXT_2, false);
        hex.setGravity(Gravity.CENTER);
        box.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        box.addView(hex);

        SeekBar[] bars = new SeekBar[3];
        Runnable[] paintBars = new Runnable[1];
        Runnable show = () -> {
            preview.setBackground(rounded(chosen[0], STROKE, dp(12)));
            hex.setText(String.format("#%06X", chosen[0] & 0xFFFFFF));
            paintBars[0].run();
            onPick.accept(chosen[0]);
        };

        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(6);
        grid.setPadding(0, dp(10), 0, dp(6));
        for (int c : PICKER_PRESETS) {
            View sw = new View(this);
            sw.setBackground(swatchDrawable(c, false));
            sw.setOnClickListener(v -> {
                Color.colorToHSV(c, hsv);
                chosen[0] = c;
                bars[0].setProgress(Math.round(hsv[0]));
                bars[1].setProgress(Math.round(hsv[1] * 100));
                bars[2].setProgress(Math.round(hsv[2] * 100));
                show.run();
            });
            android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
            lp.width = dp(34);
            lp.height = dp(34);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            grid.addView(sw, lp);
        }
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(grid, glp);

        String[] labels = {getString(R.string.look_hue), getString(R.string.look_saturation), getString(R.string.look_brightness)};
        int[] max = {359, 100, 100};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            box.addView(label(labels[i]));
            SeekBar bar = new SeekBar(this);
            bar.setMax(max[i]);
            bar.setProgressDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            bar.setProgress(i == 0 ? Math.round(hsv[0]) : Math.round(hsv[i] * 100));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    if (!fromUser) return;
                    hsv[idx] = idx == 0 ? p : p / 100f;
                    chosen[0] = Color.HSVToColor(hsv);
                    show.run();
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                }
            });
            bars[i] = bar;
            box.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
        }
        // Each slider's track shows the colours it reaches from the current choice.
        paintBars[0] = () -> {
            int[] hues = new int[7];
            for (int k = 0; k < 7; k++) hues[k] = Color.HSVToColor(new float[] {k * 60f, 1f, 1f});
            bars[0].setBackground(track(hues));
            bars[1].setBackground(track(new int[] {
                Color.HSVToColor(new float[] {hsv[0], 0f, hsv[2]}),
                Color.HSVToColor(new float[] {hsv[0], 1f, hsv[2]})}));
            bars[2].setBackground(track(new int[] {
                Color.BLACK, Color.HSVToColor(new float[] {hsv[0], hsv[1], 1f})}));
        };
        preview.setBackground(rounded(initial, STROKE, dp(12)));
        hex.setText(String.format("#%06X", initial & 0xFFFFFF));
        paintBars[0].run();

        // Shown over the page, above the test keyboard, so the change is visible live.
        TextView heading = text(title, 18, TEXT, true);
        heading.setPadding(dp(20), dp(18), dp(20), dp(4));
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(rounded(SURFACE, STROKE, dp(20)));
        panel.setClickable(true);
        panel.addView(heading);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.setPadding(dp(16), dp(8), dp(16), dp(16));
        TextView cancel = pill(getString(R.string.cancel), SURFACE_2, TEXT);
        TextView ok = pill("OK", ACCENT, ON_ACCENT);
        actions.addView(cancel);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.leftMargin = dp(10);
        actions.addView(ok, olp);
        panel.addView(actions);

        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(Color.argb(150, 0, 0, 0));
        scrim.setPadding(dp(16), dp(16), dp(16), dp(16));
        scrim.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        Runnable close = () -> {
            pageHost.removeView(scrim);
            colorPanelCancel = null;
        };
        Runnable cancelAction = () -> {
            onPick.accept(initial);
            close.run();
        };
        cancel.setOnClickListener(v -> cancelAction.run());
        scrim.setOnClickListener(v -> cancelAction.run());
        ok.setOnClickListener(v -> close.run());
        colorPanelCancel = cancelAction;
        pageHost.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Closes the open colour panel as "Annuler" (back button); null when none is open. */
    private Runnable colorPanelCancel;

    /**
     * A slim colour bar centred in the slider (36 dp tall), under its thumb. Painted into a small
     * bitmap rather than a gradient shader, which some GPUs (the emulator's) render badly.
     */
    private android.graphics.drawable.Drawable track(int[] colors) {
        int w = 96;
        int[] px = new int[w];
        for (int x = 0; x < w; x++) {
            float pos = x / (float) (w - 1) * (colors.length - 1);
            int i = Math.min(colors.length - 2, (int) pos);
            px[x] = KeyboardTheme.blend(colors[i], colors[i + 1], pos - i);
        }
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(px, w, 1, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.drawable.BitmapDrawable bd = new android.graphics.drawable.BitmapDrawable(getResources(), bmp);
        bd.setFilterBitmap(true);
        return new android.graphics.drawable.InsetDrawable(bd, dp(16), dp(13), dp(16), dp(13));
    }

    // ------------------------------------------------------------------------------------------
    // Background image
    // ------------------------------------------------------------------------------------------

    private static final int REQ_PICK_BACKGROUND = 43;

    private View buildBackgroundCard() {
        LinearLayout card = card();
        card.addView(caption(getString(R.string.look_image_intro)));
        LinearLayout buttons = new LinearLayout(this);
        buttons.setPadding(0, dp(8), 0, dp(4));
        TextView choose = pill(getString(R.string.look_choose_image), ACCENT, ON_ACCENT);
        choose.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            try {
                startActivityForResult(intent, REQ_PICK_BACKGROUND);
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, getString(R.string.look_no_gallery), Toast.LENGTH_SHORT).show();
            }
        });
        buttons.addView(choose);
        TextView remove = pill(getString(R.string.remove), SURFACE_2, TEXT);
        remove.setOnClickListener(v -> {
            prefs.setBackgroundImageSeq(0);
            new java.io.File(getFilesDir(), KeyboardPreferences.BACKGROUND_FILE).delete();
            refreshLivePreviewAppearance();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(10);
        buttons.addView(remove, rlp);
        card.addView(buttons);

        LinearLayout dim = new LinearLayout(this);
        dim.setOrientation(LinearLayout.VERTICAL);
        addSlider(dim, getString(R.string.look_shade), " %", 0, 90, prefs.getBackgroundDim(), val -> {
            prefs.setBackgroundDim(val);
            refreshLivePreviewAppearance();
        });
        card.addView(dim);
        Runnable refresh = () -> {
            boolean has = prefs.getBackgroundImageSeq() != 0;
            remove.setVisibility(has ? View.VISIBLE : View.GONE);
            dim.setVisibility(has ? View.VISIBLE : View.GONE);
        };
        selectionRefreshers.add(refresh);
        refresh.run();
        return card;
    }

    private void runOnUiIfAlive(Runnable action) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                action.run();
            }
        });
    }

    /** Copies the chosen picture into the app (at most 1600 px wide) so the keyboard can read it. */
    private void onBackgroundPicked(android.net.Uri uri) {
        Toast.makeText(this, getString(R.string.look_adding_image), Toast.LENGTH_SHORT).show();
        previewExec.execute(() -> {
            boolean ok = false;
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    android.graphics.BitmapFactory.decodeStream(in, null, o);
                }
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / sample > 1600) sample *= 2;
                android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
                o2.inSampleSize = sample;
                android.graphics.Bitmap bmp;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    bmp = android.graphics.BitmapFactory.decodeStream(in, null, o2);
                }
                if (bmp != null) {
                    try {
                        java.io.File f = new java.io.File(getFilesDir(), KeyboardPreferences.BACKGROUND_FILE);
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                            ok = bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out);
                        }
                    } finally {
                        bmp.recycle();
                    }
                }
            } catch (Exception | OutOfMemoryError e) {
                ok = false;
            }
            final boolean done = ok;
            runOnUiIfAlive(() -> {
                if (done) {
                    int seq = (int) (System.currentTimeMillis() / 1000L) & 0x7FFFFFFF;
                    prefs.setBackgroundImageSeq(seq == 0 ? 1 : seq);
                    refreshLivePreviewAppearance();
                } else {
                    Toast.makeText(this, getString(R.string.look_bad_image), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private View themeTile(KeyboardTheme t) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(6), dp(6), dp(6), dp(6));

        // Mini keyboard: board background, three rows of keys, a trail stroke.
        FrameLayout mini = new FrameLayout(this);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(5), dp(6), dp(5), dp(6));
        List<View> keyViews = new ArrayList<>();
        List<Boolean> fnFlags = new ArrayList<>();
        for (int r = 0; r < 3; r++) {
            LinearLayout keys = new LinearLayout(this);
            int n = r == 2 ? 3 : 5;
            for (int k = 0; k < n; k++) {
                View key = new View(this);
                keyViews.add(key);
                fnFlags.add(r == 2 && k != 1);
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, dp(10), r == 2 && k == 1 ? 3f : 1f);
                klp.setMargins(dp(1), dp(1), dp(1), dp(1));
                keys.addView(key, klp);
            }
            rows.addView(keys, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        mini.addView(rows);
        View trail = new View(this);
        trail.setRotation(-14f);
        mini.addView(trail, new FrameLayout.LayoutParams(dp(44), dp(3), Gravity.CENTER));
        tile.addView(mini, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView name = text(t.label(this), 11.5f, TEXT_2, false);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, dp(6), 0, 0);
        tile.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        Runnable refresh = () -> {
            boolean sel = prefs.getTheme() == t;  // also refreshes the custom theme's colours
            mini.setBackground(rounded(t.boardBgColor, t.boardBgColor, dp(10)));
            for (int i = 0; i < keyViews.size(); i++) {
                int c = fnFlags.get(i) ? t.fnKeyBgColor : t.keyBgColor;
                keyViews.get(i).setBackground(rounded(c, c, dp(3)));
            }
            trail.setBackground(rounded(t.defaultTrailColor, t.defaultTrailColor, dp(2)));
            tile.setBackground(rounded(sel ? SURFACE_2 : SURFACE, sel ? ACCENT : SURFACE, dp(12)));
            name.setTextColor(sel ? TEXT : TEXT_2);
        };
        selectionRefreshers.add(refresh);
        refresh.run();
        tile.setOnClickListener(v -> {
            if (t == KeyboardTheme.CUSTOM) {
                prefs.setCustomColors(prefs.getCustomColors());
            } else {
                prefs.setTheme(t);
            }
            refreshLivePreviewAppearance();
        });
        return tile;
    }

    // ------------------------------------------------------------------------------------------
    // Personal words
    // ------------------------------------------------------------------------------------------

    private void buildDictionaryPage(LinearLayout content) {
        content.addView(intro(getString(R.string.words_intro)));
        content.addView(buildUserDictionaryCard(), cardParams());
        addSection(content, getString(R.string.shortcuts_title), buildTextShortcutsCard());
    }

    // ------------------------------------------------------------------------------------------
    // Tips
    // ------------------------------------------------------------------------------------------

    private void buildTipsPage(LinearLayout content) {
        boolean english = prefs.getActiveLanguage().dictionary == KeyboardPreferences.Dictionary.EN;
        String word = english ? "hello" : "bonjour";
        addTip(content, getString(R.string.tip_swipe),
                getString(R.string.tip_swipe_text),
                GestureDemoView.Demo.swipe(word, "", word + " "));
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
            {getString(R.string.tip_emoji), getString(R.string.tip_emoji_text)},
            {getString(R.string.tip_dictate), getString(R.string.tip_dictate_text)},
        };
        for (int i = 0; i < tips.length; i++) {
            if (i > 0) more.addView(divider());
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(0, dp(10), 0, dp(10));
            col.addView(text(tips[i][0], 15, TEXT, true));
            col.addView(text(tips[i][1], 13, TEXT_2, false));
            more.addView(col);
        }
        addSection(content, getString(R.string.tip_more), more);
    }

    private void addTip(LinearLayout content, String title, String body, GestureDemoView.Demo demo) {
        LinearLayout card = card();
        card.addView(text(title, 16, TEXT, true));
        card.addView(caption(body));
        card.addView(demo(demo), demoParams());
        content.addView(card, cardParams());
        content.addView(spacer(6));
    }

    private GestureDemoView.Demo languageMenuDemo() {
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

    private String nextLanguageLabel() {
        List<KeyboardPreferences.LanguageChoice> menu = prefs.languageMenu();
        String active = prefs.getActiveId();
        for (int i = 0; i < menu.size(); i++) {
            if (menu.get(i).id.equals(active)) return menu.get((i + 1) % menu.size()).label;
        }
        return menu.get(0).label;
    }

    private View demo(GestureDemoView.Demo d) {
        // The tips show Latin words: an Arabic keyboard demonstrates them on QWERTY.
        QwertyLayoutModel.Mode mode = prefs.getDefaultLayout() == QwertyLayoutModel.Mode.ARABIC
                ? QwertyLayoutModel.Mode.QWERTY : prefs.getDefaultLayout();
        GestureDemoView v = new GestureDemoView(this, mode, prefs.getTheme(),
                prefs.getEffectiveTrailColor(), prefs.getSpaceLabel(), d);
        v.setClipToOutline(true);
        v.setBackground(rounded(prefs.getTheme().boardBgColor, STROKE, dp(12)));
        return v;
    }

    private LinearLayout.LayoutParams demoParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        return lp;
    }

    // ------------------------------------------------------------------------------------------
    // Advanced
    // ------------------------------------------------------------------------------------------

    private void buildAdvancedPage(LinearLayout content) {
        LinearLayout learn = card();
        learn.addView(buildLearningRow());
        addSection(content, getString(R.string.adv_learned), learn);
        addSection(content, getString(R.string.adv_backup), buildProfileBackupCard());
        addSection(content, getString(R.string.adv_log), buildGestureLogCard());
    }

    private TextView intro(String s) {
        TextView tv = text(s, 13.5f, TEXT_2, false);
        tv.setPadding(dp(4), dp(4), dp(4), dp(6));
        return tv;
    }

    private TextView caption(String s) {
        TextView tv = text(s, 13, TEXT_2, false);
        tv.setPadding(0, dp(4), 0, dp(4));
        return tv;
    }

    private View setupStep(int number, String title, String subtitle, boolean done, View.OnClickListener action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        TextView badge = text(done ? "✓" : String.valueOf(number), 14, done ? ON_ACCENT : TEXT, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(done ? SUCCESS : SURFACE_2, done ? SUCCESS : STROKE, dp(14)));
        row.addView(badge, new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout col = new LinearLayout(this);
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
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showInputMethodPicker();
        }
    }

    private boolean isImeEnabled() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return false;
        for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
            if (getPackageName().equals(info.getPackageName())) {
                return true;
            }
        }
        return false;
    }

    private boolean isImeSelected() {
        String current = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return current != null && current.startsWith(getPackageName() + "/");
    }

    /** What the keyboard learned from the user's corrections (local only), with a reset. */
    private View buildLearningRow() {
        UserHistory history = UserHistory.get(this);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(getString(R.string.adv_habits), 15, TEXT, true));
        TextView sub = text(learningSummary(history.size()), 12.5f, TEXT_2, false);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView reset = pill(getString(R.string.adv_forget), SURFACE_2, TEXT);
        reset.setOnClickListener(v -> {
            history.clear();
            sub.setText(learningSummary(0));
            Toast.makeText(this, getString(R.string.adv_forgotten), Toast.LENGTH_SHORT).show();
        });
        row.addView(reset);
        return row;
    }

    private String learningSummary(int words) {
        String base = getString(R.string.adv_learn_summary);
        return words == 0 ? base : base + " " + getResources().getQuantityString(R.plurals.words_learned, words, words);
    }

    private static final int REQ_EXPORT_LOG = 44;
    private static final int REQ_EXPORT_PROFILE = 45;
    private static final int REQ_IMPORT_PROFILE = 46;
    private TextView gestureLogStatus;

    private View buildProfileBackupCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.adv_backup_sub), 12.5f, TEXT_2, false);
        sub.setPadding(0, 0, 0, dp(10));
        card.addView(sub);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView imp = pill(getString(R.string.action_import), SURFACE_2, TEXT);
        imp.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            try {
                startActivityForResult(intent, REQ_IMPORT_PROFILE);
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, getString(R.string.no_file_manager), Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.rightMargin = dp(8);
        row.addView(imp, ilp);

        TextView exp = pill(getString(R.string.action_export), ACCENT, ON_ACCENT);
        exp.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            String day = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new java.util.Date());
            intent.putExtra(Intent.EXTRA_TITLE, "gliss_profil_" + day + ".zip");
            try {
                startActivityForResult(intent, REQ_EXPORT_PROFILE);
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, getString(R.string.no_file_manager), Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(exp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row);
        return card;
    }

    /**
     * Opt-in journal of real swipes and what happened to them (kept, corrected, erased), exported
     * as a file to tune the engine on the user's own gestures (tools/native_harness/replay.cpp).
     */
    private View buildGestureLogCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.adv_log_sub), 12.5f, TEXT_2, false);
        sub.setPadding(0, 0, 0, dp(4));
        card.addView(sub);
        addSwitchRow(card, getString(R.string.adv_log_record), null, prefs.isGestureLog(), checked -> {
            prefs.setGestureLog(checked);
            refreshGestureLogStatus();
        });
        card.addView(divider());

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(4));
        gestureLogStatus = text("", 13.5f, TEXT_2, false);
        row.addView(gestureLogStatus, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = pill(getString(R.string.clear), SURFACE_2, TEXT);
        clear.setOnClickListener(v -> {
            GestureLog.get(this).clear();
            gestureLogStatus.postDelayed(this::refreshGestureLogStatus, 300);
            Toast.makeText(this, getString(R.string.adv_log_cleared), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.rightMargin = dp(8);
        row.addView(clear, clp);
        TextView export = pill(getString(R.string.action_export), ACCENT, ON_ACCENT);
        export.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/tab-separated-values");
            String day = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new java.util.Date());
            intent.putExtra(Intent.EXTRA_TITLE, "gliss_gestes_" + day + ".tsv");
            try {
                startActivityForResult(intent, REQ_EXPORT_LOG);
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, getString(R.string.no_file_manager), Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(export);
        card.addView(row);
        refreshGestureLogStatus();
        return card;
    }

    private void refreshGestureLogStatus() {
        if (gestureLogStatus == null) return;
        int n = GestureLog.get(this).count();
        String state = prefs.isGestureLog() ? getString(R.string.action_on) : getString(R.string.action_off);
        gestureLogStatus.setText(n < 0 ? state : state + " · " + getResources().getQuantityString(R.plurals.gestures, n, n));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VOICE) {
            onVoiceResult(resultCode, data);
            return;
        }
        if (requestCode == REQ_PICK_BACKGROUND) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) onBackgroundPicked(data.getData());
            return;
        }
        if (requestCode == REQ_EXPORT_PROFILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri uri = data.getData();
            previewExec.execute(() -> {
                String msg;
                try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new java.io.IOException("no stream");
                    ProfileBackup.exportTo(this, out);
                    msg = getString(R.string.profile_exported);
                } catch (Exception e) {
                    msg = getString(R.string.export_failed);
                }
                final String m = msg;
                runOnUiIfAlive(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show());
            });
            return;
        }
        if (requestCode == REQ_IMPORT_PROFILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri uri = data.getData();
            previewExec.execute(() -> {
                String msg;
                boolean ok = false;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("no stream");
                    ProfileBackup.importFrom(this, in);
                    ok = true;
                    msg = getString(R.string.profile_restored);
                } catch (Exception e) {
                    msg = getString(R.string.profile_invalid);
                }
                final String m = msg;
                final boolean imported = ok;
                runOnUiIfAlive(() -> {
                    Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
                    if (imported) recreate();
                });
            });
            return;
        }
        if (requestCode != REQ_EXPORT_LOG || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        android.net.Uri uri = data.getData();
        previewExec.execute(() -> {
            String msg;
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("no stream");
                GestureLog.get(this).exportTo(out);
                msg = getString(R.string.log_exported);
            } catch (Exception e) {
                msg = getString(R.string.export_failed);
            }
            final String m = msg;
            runOnUiIfAlive(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show());
        });
    }

    private View buildTextShortcutsCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.shortcuts_sub), 12.5f, TEXT_2, false);
        sub.setPadding(0, 0, 0, dp(10));
        card.addView(sub);

        TextShortcutsStore store = TextShortcutsStore.get(this);
        EditText trigInput = new EditText(this);
        trigInput.setHint(getString(R.string.shortcuts_trigger_hint));
        trigInput.setHintTextColor(TEXT_2);
        trigInput.setTextColor(TEXT);
        trigInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        trigInput.setSingleLine(true);
        trigInput.setBackground(rounded(BG, STROKE, dp(10)));
        trigInput.setPadding(dp(12), dp(8), dp(12), dp(8));

        EditText expInput = new EditText(this);
        expInput.setHint(getString(R.string.shortcuts_expansion_hint));
        expInput.setHintTextColor(TEXT_2);
        expInput.setTextColor(TEXT);
        expInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        expInput.setSingleLine(true);
        expInput.setBackground(rounded(BG, STROKE, dp(10)));
        expInput.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dp(8);
        card.addView(trigInput, ilp);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        elp.rightMargin = dp(8);
        row.addView(expInput, elp);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, 0);

        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            list.removeAllViews();
            List<TextShortcutsStore.Shortcut> all = store.getAll();
            if (all.isEmpty()) {
                list.addView(text(getString(R.string.shortcuts_empty), 12.5f, TEXT_2, false));
                return;
            }
            for (TextShortcutsStore.Shortcut s : all) {
                LinearLayout item = new LinearLayout(this);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(0, dp(4), 0, dp(4));
                TextView tv = text(s.trigger + "  →  " + s.expansion, 13.5f, TEXT, false);
                item.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView del = text("✕", 14, TEXT_2, true);
                del.setPadding(dp(10), dp(4), dp(4), dp(4));
                del.setOnClickListener(v -> {
                    store.remove(s.trigger);
                    refresh[0].run();
                });
                item.addView(del);
                list.addView(item);
            }
        };

        TextView addBtn = pill(getString(R.string.add), ACCENT, ON_ACCENT);
        addBtn.setOnClickListener(v -> {
            String t = trigInput.getText().toString().trim();
            String e = expInput.getText().toString().trim();
            if (store.add(t, e)) {
                trigInput.setText("");
                expInput.setText("");
                refresh[0].run();
                Toast.makeText(this, getString(R.string.shortcuts_added, t), Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(addBtn);
        card.addView(row);
        card.addView(list);
        refresh[0].run();
        return card;
    }

    private View buildUserDictionaryCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.words_card),
                12.5f, TEXT_2, false);
        sub.setPadding(0, 0, 0, dp(10));
        card.addView(sub);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText wordInput = new EditText(this);
        wordInput.setHint(getString(R.string.words_new));
        wordInput.setHintTextColor(TEXT_2);
        wordInput.setTextColor(TEXT);
        wordInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        wordInput.setSingleLine(true);
        wordInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        wordInput.setBackground(rounded(BG, STROKE, dp(10)));
        wordInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        // This field uses the system keyboard: hide the docked one meanwhile (never two keyboards).
        wordInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (previewDock == null) return;
            if (hasFocus) {
                previewDock.setVisibility(View.GONE);
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
            } else {
                hideSystemKeyboard(v);
                previewDock.setVisibility(previewWanted ? View.VISIBLE : View.GONE);
            }
        });
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.rightMargin = dp(8);
        addRow.addView(wordInput, wlp);

        TextView addBtn = pill(getString(R.string.add), ACCENT, ON_ACCENT);
        Runnable add = () -> {
            String w = wordInput.getText().toString().trim();
            if (userDict.addWord(w)) {
                wordInput.setText("");
                prefs.setAutoSpace(prefs.isAutoSpace());  // bumps the change counter for the IME
                refreshUserWordsList();
                reloadPreviewDictionary();
                Toast.makeText(this, getString(R.string.word_added, w), Toast.LENGTH_SHORT).show();
            } else if (w.length() < 2) {
                Toast.makeText(this, getString(R.string.words_min), Toast.LENGTH_SHORT).show();
            }
        };
        addBtn.setOnClickListener(v -> add.run());
        wordInput.setOnEditorActionListener((v, actionId, event) -> {
            add.run();
            return true;
        });
        addRow.addView(addBtn);
        card.addView(addRow);

        userWordsContainer = new LinearLayout(this);
        userWordsContainer.setOrientation(LinearLayout.VERTICAL);
        userWordsContainer.setPadding(0, dp(8), 0, 0);
        card.addView(userWordsContainer);
        refreshUserWordsList();
        return card;
    }

    private void refreshUserWordsList() {
        if (userWordsContainer == null) return;
        userWordsContainer.removeAllViews();
        List<String> words = userDict.getWords();
        if (words.isEmpty()) {
            TextView empty = text(getString(R.string.words_none), 13, TEXT_2, false);
            empty.setPadding(0, dp(6), 0, 0);
            userWordsContainer.addView(empty);
            return;
        }
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            if (i > 0) userWordsContainer.addView(divider());
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            row.addView(text(w, 15, TEXT, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView del = text(getString(R.string.remove), 13, WARN, true);
            del.setPadding(dp(10), dp(4), 0, dp(4));
            del.setOnClickListener(v -> {
                userDict.removeWord(w);
                prefs.setAutoSpace(prefs.isAutoSpace());
                refreshUserWordsList();
                reloadPreviewDictionary();
            });
            row.addView(del);
            userWordsContainer.addView(row);
        }
    }

    private View buildFooter() {
        String version = "";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = getString(R.string.version, pi.versionName);
        } catch (Exception ignored) {
        }
        TextView footer = text(version, 12, TEXT_2, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(8), 0, 0);
        return footer;
    }

    // ------------------------------------------------------------------------------------------
    // Docked live keyboard
    // ------------------------------------------------------------------------------------------

    private View buildLiveKeyboardDock() {
        previewDock = new LinearLayout(this);
        previewDock.setOrientation(LinearLayout.VERTICAL);

        testInput = new EditText(this) {
            @Override
            protected void onSelectionChanged(int selStart, int selEnd) {
                super.onSelectionChanged(selStart, selEnd);
                if (previewTyping != null) previewTyping.onSelectionChanged(selStart, selEnd);
            }
        };
        testInput.setHint(getString(R.string.test_area));
        testInput.setHintTextColor(TEXT_2);
        testInput.setTextColor(TEXT);
        testInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        testInput.setMaxLines(3);
        testInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        testInput.setShowSoftInputOnFocus(false);  // the docked keyboard is the only keyboard here
        testInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) hideSystemKeyboard(v);
        });
        testInput.setOnClickListener(this::hideSystemKeyboard);
        testInput.setOnEditorActionListener((v, actionId, event) -> {
            Toast.makeText(this, "Action IME : " + actionId, Toast.LENGTH_SHORT).show();
            return true;
        });
        testInput.setBackground(rounded(SURFACE, STROKE, dp(12)));
        testInput.setPadding(dp(14), dp(10), dp(14), dp(10));

        // Quick field-type switcher to test Send, Search, Email, Numpad, Password directly
        HorizontalScrollView fieldScroll = new HorizontalScrollView(this);
        fieldScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout fieldRow = new LinearLayout(this);
        fieldRow.setOrientation(LinearLayout.HORIZONTAL);
        fieldRow.setPadding(dp(12), dp(8), dp(12), 0);
        Object[][] fieldModes = {
            {"Texte", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE},
            {"SMS / Envoi", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND},
            {"Recherche", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH},
            {"Email", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, EditorInfo.IME_ACTION_NEXT},
            {"Numéro", InputType.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_DONE},
            {"Mot de passe", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE},
        };
        List<TextView> fieldChips = new ArrayList<>();
        for (int i = 0; i < fieldModes.length; i++) {
            final int idx = i;
            TextView chip = pill((String) fieldModes[i][0], i == 0 ? ACCENT : SURFACE_2, i == 0 ? ON_ACCENT : TEXT);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(6);
            chip.setOnClickListener(v -> {
                int it = (int) fieldModes[idx][1];
                int ime = (int) fieldModes[idx][2];
                testInput.setInputType(it);
                testInput.setImeOptions(ime);
                EditorInfo ei = new EditorInfo();
                ei.inputType = it;
                ei.imeOptions = ime;
                previewTyping.setEditorInfo(ei);
                for (int j = 0; j < fieldChips.size(); j++) {
                    GradientDrawable bg = (GradientDrawable) fieldChips.get(j).getBackground();
                    bg.setColor(j == idx ? ACCENT : SURFACE_2);
                    fieldChips.get(j).setTextColor(j == idx ? ON_ACCENT : TEXT);
                }
            });
            fieldChips.add(chip);
            fieldRow.addView(chip, clp);
        }
        fieldScroll.addView(fieldRow);
        previewDock.addView(fieldScroll);

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(dp(12), dp(8), dp(12), dp(8));
        previewDock.addView(testInput, ilp);

        previewBar = new CandidatesBarView(this);
        previewBar.setOnSettingsClickListener(() -> { });

        previewBar.setOnEmojiClickListener(() -> showPreviewEmoji(previewEmoji.getVisibility() != View.VISIBLE));
        previewBar.setOnMicClickListener(() -> previewTyping.toggleDictation());
        previewDock.addView(previewBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        previewKeyboard = new GlissKeyboardView(this);
        previewKeyboard.setLayoutMode(prefs.getDefaultLayout());
        previewTyping = new TypingController(new PreviewHost(), previewKeyboard, previewBar, previewDispatcher,
                prefs, UserHistory.get(this), GestureLog.get(this));
        previewTyping.setLogSource("preview");
        previewKeyboard.setKeyActionListener(previewTyping);
        previewBar.setOnCandidateSelectedListener(previewTyping);
        previewBar.setOnShortcutActionListener(previewTyping);
        FrameLayout keysArea = new FrameLayout(this);
        keysArea.addView(previewKeyboard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        previewEmoji = new EmojiPanelView(this);
        previewEmoji.setVisibility(View.GONE);
        previewEmoji.setListener(new EmojiPanelView.Listener() {
            @Override
            public void onEmoji(String emoji) {
                previewTyping.commitRaw(emoji);
            }

            @Override
            public void onEmojiBackspace() {
                previewTyping.deleteOneCharacter();
            }

            @Override
            public void onEmojiSpace() {
                previewTyping.commitRaw(" ");
            }

            @Override
            public void onEmojiClose() {
                showPreviewEmoji(false);
            }
        });
        keysArea.addView(previewEmoji, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        previewDock.addView(keysArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(prefs.getKeyboardHeightDp())));

        refreshLivePreviewAppearance();
        return previewDock;
    }

    private static final int REQUEST_VOICE = 41;
    private static final int REQUEST_MIC_PERMISSION = 42;
    /** Opened by the keyboard's microphone button without the permission: ask for it. */
    public static final String EXTRA_REQUEST_MIC = "request_mic";

    private void requestMicPermission() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, REQUEST_MIC_PERMISSION);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_MIC_PERMISSION) {
            boolean ok = grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            Toast.makeText(this, ok ? getString(R.string.mic_ok)
                    : getString(R.string.mic_denied), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            requestMicPermission();
        }
    }

    /** Microphone of the test area: Google's dictation dialog (an app cannot switch keyboards). */
    private void startPreviewVoice() {
        Intent intent = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE,
                prefs.speechTag());
        try {
            startActivityForResult(intent, REQUEST_VOICE);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, getString(R.string.voice_unavailable), Toast.LENGTH_LONG).show();
        }
    }

    private void onVoiceResult(int resultCode, Intent data) {
        if (resultCode == RESULT_OK && data != null && previewTyping != null) {
            java.util.ArrayList<String> results =
                    data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (results != null && !results.isEmpty()) {
                previewTyping.onVoiceText(results.get(0).trim());
            }
        }
    }

    private void showPreviewEmoji(boolean show) {
        if (show) {
            previewEmoji.onShown();
            previewBar.setCandidateItems(null);
        }
        previewEmoji.setVisibility(show ? View.VISIBLE : View.GONE);
        previewKeyboard.setVisibility(show ? View.INVISIBLE : View.VISIBLE);
        // As in the keyboard: the suggestion bar steps aside, the panel takes its height.
        previewBar.setVisibility(show ? View.GONE : View.VISIBLE);
        View keysArea = (View) previewKeyboard.getParent();
        ViewGroup.LayoutParams klp = keysArea != null ? keysArea.getLayoutParams() : null;
        int target = dp(prefs.getKeyboardHeightDp()) + (show ? dp(42) : 0);
        if (klp != null && klp.height != target) {
            klp.height = target;
            keysArea.setLayoutParams(klp);
        }
    }

    private void hideSystemKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    /** The test field seen through its own InputConnection, exactly like an app seen by the IME. */
    private final class PreviewHost implements TypingController.Host {
        @Override
        public android.view.inputmethod.InputConnection inputConnection() {
            if (testConnection == null && testInput != null) {
                EditorInfo info = new EditorInfo();
                testConnection = testInput.onCreateInputConnection(info);
            }
            return testConnection;
        }

        @Override
        public SwipeEngine engine() {
            return previewEngine;
        }

        @Override
        public void onKeyboardLayoutChanged(QwertyLayoutModel layoutModel) {
            NativeSwipeEngine eng = previewEngine;
            if (eng != null) {
                previewExec.execute(() -> eng.updateKeyboardLayout(layoutModel));
            }
        }

        @Override
        public void onEmojiRequested() {
            showPreviewEmoji(true);
        }

        @Override
        public void onMicPermissionNeeded() {
            requestMicPermission();
        }

        @Override
        public void onDictationUnavailable() {
            startPreviewVoice();
        }

        @Override
        public void onLanguageSwitchRequested() {
            previewBar.flashMessage(prefs.cycleLanguage());
            reloadPreviewDictionary();
            refreshLivePreviewAppearance();
        }

        @Override
        public void onLanguageChosen(String id) {
            prefs.setActiveId(id);
            previewBar.flashMessage(prefs.getActiveLabel());
            reloadPreviewDictionary();
            refreshLivePreviewAppearance();
        }
    }

    private void initPreviewEngineAsync() {
        previewExec.execute(() -> {
            NativeSwipeEngine eng = NativeSwipeEngine.createFromAssets(getApplicationContext());
            previewEngine = eng;
            previewKeyboard.post(() -> {
                previewExec.execute(() -> eng.updateKeyboardLayout(previewKeyboard.getLayoutModel()));
                previewKeyboard.setTouchDispatcher(new FastTouchDispatcher(
                        FastTouchDispatcher.EngineTouchSink.from(eng), SystemClock.uptimeMillis()));
            });
        });
    }

    private void reloadPreviewDictionary() {
        NativeSwipeEngine eng = previewEngine;
        if (eng != null) {
            previewExec.execute(() -> eng.reloadFromAssets(getApplicationContext()));
        }
    }

    private void refreshLivePreviewAppearance() {
        for (Runnable r : selectionRefreshers) {
            r.run();
        }
        if (previewKeyboard == null || previewBar == null) return;
        KeyboardTheme theme = prefs.getTheme();
        previewDock.setBackgroundColor(theme.boardBgColor);
        previewBar.applyTheme(theme, prefs.getEffectiveTrailColor());
        if (previewEmoji != null) previewEmoji.applyTheme(theme, prefs.getEffectiveTrailColor());

        QwertyLayoutModel.Mode cur = previewKeyboard.getLayoutMode();
        if (cur != QwertyLayoutModel.Mode.SYMBOLS && cur != QwertyLayoutModel.Mode.SYMBOLS_ALT) {
            previewKeyboard.setLayoutMode(prefs.getDefaultLayout());
        }
        previewKeyboard.applyPreferences(prefs);

        int targetH = dp(prefs.getKeyboardHeightDp());
        View keysArea = (View) previewKeyboard.getParent();
        ViewGroup.LayoutParams lp = keysArea != null ? keysArea.getLayoutParams() : null;
        if (lp != null && lp.height != targetH) {
            lp.height = targetH;
            keysArea.setLayoutParams(lp);
        }
    }

    // ------------------------------------------------------------------------------------------
    // Small UI kit
    // ------------------------------------------------------------------------------------------

    private interface IntConsumer {
        void accept(int value);
    }

    private interface IntSupplier {
        int get();
    }

    private interface BoolConsumer {
        void accept(boolean value);
    }

    private void addSection(LinearLayout parent, String title, View card) {
        TextView header = text(title.toUpperCase(), 12, ACCENT, true);
        header.setLetterSpacing(0.08f);
        header.setPadding(dp(6), dp(14), 0, dp(8));
        parent.addView(header);
        parent.addView(card, cardParams());
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(SURFACE, STROKE, dp(16)));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        return card;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        return lp;
    }

    /** Segmented control; the selected index is read back from prefs after each change. */
    private View segmented(String[] labels, IntSupplier selected, IntConsumer onSelect) {
        LinearLayout group = new LinearLayout(this);
        group.setBackground(rounded(BG, STROKE, dp(12)));
        group.setPadding(dp(3), dp(3), dp(3), dp(3));
        List<TextView> segs = new ArrayList<>();
        Runnable refresh = () -> {
            int sel = selected.get();
            for (int i = 0; i < segs.size(); i++) {
                TextView s = segs.get(i);
                boolean on = i == sel;
                s.setTextColor(on ? ON_ACCENT : TEXT_2);
                s.setTypeface(Typeface.create("sans-serif-medium", on ? Typeface.BOLD : Typeface.NORMAL));
                s.setBackground(on ? rounded(ACCENT, ACCENT, dp(9)) : null);
            }
        };
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView seg = text(labels[i], 13.5f, TEXT_2, false);
            seg.setGravity(Gravity.CENTER);
            seg.setSingleLine(true);
            seg.setPadding(dp(6), dp(9), dp(6), dp(9));
            seg.setOnClickListener(v -> {
                onSelect.accept(idx);
                refresh.run();
            });
            segs.add(seg);
            group.addView(seg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        selectionRefreshers.add(refresh);
        refresh.run();
        return group;
    }

    private void addSwitchRow(LinearLayout parent, String title, String subtitle, boolean initial, BoolConsumer onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 15, TEXT, false));
        if (subtitle != null) {
            col.addView(text(subtitle, 12.5f, TEXT_2, false));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((btn, checked) -> onChange.accept(checked));
        row.setOnClickListener(v -> sw.toggle());
        row.addView(sw);
        parent.addView(row);
    }

    private void addSlider(LinearLayout parent, String title, String unit, int min, int max, int initial, IntConsumer onChange) {
        LinearLayout header = new LinearLayout(this);
        header.setPadding(0, dp(12), 0, dp(2));
        header.addView(text(title, 15, TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = text(initial + unit, 13.5f, ACCENT, true);
        header.addView(value);
        parent.addView(header);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, initial - min)));
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(ACCENT));
        sb.setPadding(dp(4), dp(8), dp(4), dp(8));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                value.setText(v + unit);
                if (fromUser) {
                    onChange.accept(v);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(sb);
    }

    private TextView label(String s) {
        TextView tv = text(s, 13, TEXT_2, false);
        tv.setPadding(0, dp(6), 0, dp(8));
        return tv;
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(STROKE);
        d.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return d;
    }

    private View spacer(int heightDp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(heightDp)));
        return v;
    }

    private TextView text(String s, float sizeSp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        tv.setLineSpacing(0f, 1.1f);
        return tv;
    }

    private TextView pill(String s, int bg, int fg) {
        TextView tv = text(s, 14, fg, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        tv.setBackground(rounded(bg, bg, dp(18)));
        return tv;
    }

    private static GradientDrawable rounded(int fill, int stroke, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        gd.setStroke(2, stroke);
        return gd;
    }

    private int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }
}
