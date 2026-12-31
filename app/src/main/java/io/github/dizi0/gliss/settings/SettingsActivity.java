package io.github.dizi0.gliss.settings;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.ime.TypingController;
import io.github.dizi0.gliss.prefs.AppLocale;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Companion app: a home menu leading to languages, typing and keys, appearance, personal words,
 * animated tips and advanced settings, with the real keyboard docked at the bottom to try changes.
 */
public final class SettingsActivity extends Activity {

    /** Opened by the keyboard's microphone button without the permission: ask for it. */
    public static final String EXTRA_REQUEST_MIC = "request_mic";
    static final int REQUEST_VOICE = 41;
    private static final int REQUEST_MIC_PERMISSION = 42;
    private static final String STATE_PAGE = "page";

    /** The pages of the app: a home menu, then one page per topic. */
    enum Page { HOME, LANGUAGES, KEYS, APPEARANCE, DICTIONARY, TIPS, ADVANCED, STATS }

    private final ExecutorService background = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GlissPreviewInit");
        t.setDaemon(true);
        return t;
    });

    private final SettingsFiles files = new SettingsFiles(this);
    private KeyboardPreferences prefs;
    private Palette palette;
    private LinearLayout screen;
    private ScrollView scroll;
    private PreviewDock dock;
    private ColorPicker colorPicker;
    private FrameLayout pageHost;
    private Page currentPage = Page.HOME;
    private SettingsPage page;
    private TextView dockToggle;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new KeyboardPreferences(this);
        palette = Palette.of(this, prefs);
        setTheme(palette.dark ? R.style.Theme_Gliss_Dark : R.style.Theme_Gliss_Light);
        super.onCreate(savedInstanceState);
        paintSystemBars();
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            requestMicPermission();
        }
        // The docked test keyboard is the keyboard of this screen: never pop the system one over it.
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(palette.bg);
        keepClearOfSystemBars(screen);
        pageHost = new FrameLayout(this);
        colorPicker = newColorPicker();
        dock = new PreviewDock(this);
        screen.addView(pageHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        screen.addView(dock.view());
        setContentView(screen);

        Page start = Page.HOME;
        if (savedInstanceState != null) {
            try {
                start = Page.valueOf(savedInstanceState.getString(STATE_PAGE, Page.HOME.name()));
            } catch (IllegalArgumentException ignored) {
                // Unknown page name: home.
            }
        }
        openPage(start);
        dock.initEngineAsync();
    }

    /** An OnBackInvokedCallback (Android 13), null when Back is left to the system. */
    private Object backCallback;

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_PAGE, currentPage.name());
    }

    @Override
    public void onBackPressed() {
        if (colorPicker.cancel()) return;
        if (currentPage != Page.HOME) {
            showPage(Page.HOME);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        dock.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        page.refresh();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            page.refresh();
        }
    }

    @Override
    protected void onDestroy() {
        dock.shutdown();
        background.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------------------------------------
    // Shared with the pages
    // ------------------------------------------------------------------------------------------

    KeyboardPreferences prefs() {
        return prefs;
    }

    Palette palette() {
        return palette;
    }

    PreviewDock dock() {
        return dock;
    }

    ColorPicker colorPicker() {
        return colorPicker;
    }

    SettingsFiles files() {
        return files;
    }

    /** One background thread: tasks run in order. */
    void runInBackground(Runnable task) {
        background.execute(task);
    }

    void runOnUiIfAlive(Runnable action) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                action.run();
            }
        });
    }

    /** A setting changed: the page's choices and the test keyboard follow. */
    void refreshLivePreviewAppearance() {
        if (page != null) page.refreshSelections();
        dock.refreshAppearance();
        followAccent();
    }

    private ColorPicker newColorPicker() {
        return new ColorPicker(this, palette, pageHost, this::followAccent);
    }

    /** The app wears the keyboard's accent: another one repaints the page, in place. */
    private void followAccent() {
        if (colorPicker.isOpen() || palette.sameAs(Palette.of(this, prefs))) return;
        pageHost.post(() -> {
            Palette now = Palette.of(this, prefs);
            if (colorPicker.isOpen() || palette.sameAs(now)) return;
            palette = now;
            colorPicker = newColorPicker();
            int y = scroll.getScrollY();
            int x = page.sideScroll();
            boolean dockWanted = dock.isWanted();
            openPage(currentPage);
            dock.setWanted(dockWanted);
            refreshDockToggle();
            ScrollView s = scroll;
            SettingsPage p = page;
            // Before the first frame, so nothing jumps.
            pageHost.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    // Not through s: once replaced by yet another page it no longer knows this
                    // listener, which would then hold back every frame.
                    pageHost.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (s != scroll) return true;
                    s.scrollTo(0, y);
                    p.restoreSideScroll(x);
                    return false;
                }
            });
        });
    }

    /** Android 15 draws every app under the system bars; from Android 11 on, so do we. */
    private void keepClearOfSystemBars(View screen) {
        if (Build.VERSION.SDK_INT < 30) {
            screen.setFitsSystemWindows(true);
            return;
        }
        getWindow().setDecorFitsSystemWindows(false);
        screen.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
    }

    /**
     * Android 13 and later: Back is ours only where it leads home; on the home page the system
     * keeps it, with its own animation. Older versions call {@link #onBackPressed()}.
     */
    private void followBack() {
        if (Build.VERSION.SDK_INT < 33) return;
        boolean ours = currentPage != Page.HOME;
        if (ours == (backCallback != null)) return;
        if (ours) {
            OnBackInvokedCallback callback = this::onBackPressed;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            backCallback = callback;
        } else {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback);
            backCallback = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void paintSystemBars() {
        if (palette.dark) return;
        int flags = 0;
        if (Build.VERSION.SDK_INT >= 23) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else getWindow().setStatusBarColor(palette.text);
        if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        else getWindow().setNavigationBarColor(palette.text);
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    // ------------------------------------------------------------------------------------------
    // Navigation
    // ------------------------------------------------------------------------------------------

    /** Goes to a page: it slides in from the side it is on. */
    void showPage(Page target) {
        boolean moved = target != currentPage;
        boolean back = target == Page.HOME;
        openPage(target);
        if (!moved) return;
        View column = pageHost.getChildAt(0);
        column.setAlpha(0f);
        boolean rtl = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        column.setTranslationX(page.dp(back != rtl ? -28 : 28));
        column.animate().alpha(1f).translationX(0f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    private void openPage(Page target) {
        currentPage = target;
        followBack();
        colorPicker.forget();
        dockToggle = null;
        pageHost.removeAllViews();
        // The test keyboard shows where it matters (appearance, keys); elsewhere on demand.
        dock.closeEmoji();
        if (target != Page.APPEARANCE && prefs.isAutoTheme()) {
            prefs.showThemeOf(null);  // the theme being chosen may not be the one in use now
            dock.refreshAppearance();
        }
        dock.setWanted(target == Page.APPEARANCE || target == Page.KEYS);

        page = switch (target) {
            case HOME -> new HomePage(this);
            case LANGUAGES -> new LanguagesPage(this);
            case KEYS -> new KeysPage(this);
            case APPEARANCE -> new AppearancePage(this);
            case DICTIONARY -> new DictionaryPage(this);
            case TIPS -> new TipsPage(this);
            case ADVANCED -> new AdvancedPage(this);
            case STATS -> new StatsPage(this);
        };
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        if (target != Page.HOME) column.addView(buildTopBar(pageTitle(target)));

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(page.dp(16), page.dp(target == Page.HOME ? 24 : 4), page.dp(16), page.dp(24));
        scroll.addView(content);
        column.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        page.build(content);
        pageHost.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        refreshDockToggle();
    }

    /** Rebuilds a page once the current event is handled. */
    void reopenPage(Page target) {
        pageHost.post(() -> {
            int y = scroll.getScrollY();
            showPage(target);
            ScrollView s = scroll;
            s.post(() -> s.scrollTo(0, y));
        });
    }

    private String pageTitle(Page page) {
        return switch (page) {
            case LANGUAGES -> getString(R.string.page_languages);
            case KEYS -> getString(R.string.page_keys);
            case APPEARANCE -> getString(R.string.page_appearance);
            case DICTIONARY -> getString(R.string.page_words);
            case TIPS -> getString(R.string.page_tips);
            case ADVANCED -> getString(R.string.page_advanced);
            case STATS -> getString(R.string.page_stats);
            default -> "Gliss";
        };
    }

    /** Back arrow, page title, and the button that shows or hides the test keyboard. */
    private View buildTopBar(String title) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPaddingRelative(page.dp(4), page.dp(8), page.dp(12), page.dp(8));
        View back = page.iconButton(R.drawable.ic_back, palette.text, getString(R.string.action_back),
                v -> showPage(Page.HOME));
        bar.addView(back, new LinearLayout.LayoutParams(page.dp(48), page.dp(48)));
        bar.addView(page.text(title, 22, palette.text, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(newDockToggle(false));
        return bar;
    }

    /** The button that shows or hides the test keyboard, labelled once the page is built. */
    TextView newDockToggle(boolean prominent) {
        dockToggle = page.pill("", prominent ? palette.accent : palette.surface2, prominent ? palette.onAccent : palette.text);
        if (!prominent) page.leadingIcon(dockToggle, R.drawable.ic_keys, palette.text);
        dockToggle.setOnClickListener(v -> {
            dock.setWanted(!dock.isWanted());
            refreshDockToggle();
        });
        return dockToggle;
    }

    /** What the tour of the home page is about, done on the test keyboard. */
    private final Set<TypingController.Gesture> tour = EnumSet.noneOf(TypingController.Gesture.class);

    Set<TypingController.Gesture> tour() {
        return tour;
    }

    void onGesture(TypingController.Gesture gesture) {
        if (tour.add(gesture)) page.onGesture();
    }

    boolean isDockShown() {
        return dock.isWanted();
    }

    private void refreshDockToggle() {
        page.onDockToggled();
        if (dockToggle != null) {
            dockToggle.setText(dock.isWanted() ? getString(R.string.dock_hide) : getString(R.string.dock_try));
        }
    }

    // ------------------------------------------------------------------------------------------
    // Results and permissions
    // ------------------------------------------------------------------------------------------

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VOICE) {
            dock.onVoiceResult(resultCode, data);
        } else {
            files.onResult(requestCode, resultCode, data);
        }
    }

    void requestMicPermission() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, REQUEST_MIC_PERMISSION);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_MIC_PERMISSION) {
            boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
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
}
