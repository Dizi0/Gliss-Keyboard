package io.github.dizi0.gliss.settings;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.AppLocale;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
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
    enum Page { HOME, LANGUAGES, KEYS, APPEARANCE, DICTIONARY, TIPS, ADVANCED }

    private final ExecutorService background = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GlissPreviewInit");
        t.setDaemon(true);
        return t;
    });

    private final SettingsFiles files = new SettingsFiles(this);
    private KeyboardPreferences prefs;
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
        super.onCreate(savedInstanceState);
        prefs = new KeyboardPreferences(this);
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            requestMicPermission();
        }
        // The docked test keyboard is the keyboard of this screen: never pop the system one over it.
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(SettingsUi.BG);
        screen.setFitsSystemWindows(true);
        pageHost = new FrameLayout(this);
        colorPicker = new ColorPicker(this, pageHost);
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
        showPage(start);
        dock.initEngineAsync();
    }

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
    }

    // ------------------------------------------------------------------------------------------
    // Navigation
    // ------------------------------------------------------------------------------------------

    void showPage(Page target) {
        currentPage = target;
        colorPicker.forget();
        dockToggle = null;
        pageHost.removeAllViews();
        // The test keyboard shows where it matters (appearance, keys); elsewhere on demand.
        dock.closeEmoji();
        dock.setWanted(target == Page.APPEARANCE || target == Page.KEYS);

        page = switch (target) {
            case HOME -> new HomePage(this);
            case LANGUAGES -> new LanguagesPage(this);
            case KEYS -> new KeysPage(this);
            case APPEARANCE -> new AppearancePage(this);
            case DICTIONARY -> new DictionaryPage(this);
            case TIPS -> new TipsPage(this);
            case ADVANCED -> new AdvancedPage(this);
        };
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        if (target != Page.HOME) column.addView(buildTopBar(pageTitle(target)));

        ScrollView scroll = new ScrollView(this);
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
        pageHost.post(() -> showPage(target));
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
        bar.setPadding(page.dp(4), page.dp(8), page.dp(12), page.dp(8));
        TextView back = page.text("←", 22, SettingsUi.TEXT, false);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> showPage(Page.HOME));
        bar.addView(back, new LinearLayout.LayoutParams(page.dp(48), page.dp(48)));
        bar.addView(page.text(title, 20, SettingsUi.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(newDockToggle());
        return bar;
    }

    /** The button that shows or hides the test keyboard, labelled once the page is built. */
    TextView newDockToggle() {
        dockToggle = page.pill("", SettingsUi.SURFACE_2, SettingsUi.TEXT);
        dockToggle.setOnClickListener(v -> {
            dock.setWanted(!dock.isWanted());
            refreshDockToggle();
        });
        return dockToggle;
    }

    private void refreshDockToggle() {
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
