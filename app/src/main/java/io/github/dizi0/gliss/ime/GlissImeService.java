package io.github.dizi0.gliss.ime;

import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import io.github.dizi0.gliss.engine.NativeDtwBridge;
import io.github.dizi0.gliss.engine.NativeSwipeEngine;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.input.AsyncCandidatesDispatcher;
import io.github.dizi0.gliss.input.FastTouchDispatcher;
import io.github.dizi0.gliss.prefs.AppLocale;
import io.github.dizi0.gliss.prefs.ClipboardStore;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.UserHistory;
import io.github.dizi0.gliss.settings.SettingsActivity;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Gliss InputMethodService: views, lifecycle, emoji panel and language switching.
 * All typing behaviour (swipes, Backspace, suggestions, context, learning) lives in
 * {@link TypingController}, shared with the test field of the settings app.
 */
public final class GlissImeService extends InputMethodService
        implements TypingController.Host,
        EmojiPanelView.Listener,
        EditPanelView.Listener,
        ClipboardPanelView.Listener,
        GamepadPanelView.Listener {

    private static final String TAG = "GlissIME";

    private final ExecutorService initExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GlissEngineInit");
        t.setDaemon(true);
        return t;
    });

    private KeyboardPreferences prefs;
    private int appliedPrefsSeq = -1;
    private boolean appliedNight;
    /** App language the current views were built with (see {@link AppLocale}). */
    private String viewsAppLanguage;

    private GlissKeyboardView keyboardView;
    private CandidatesBarView candidatesBar;
    private EmojiPanelView emojiPanel;
    private EditPanelView editPanel;
    private ClipboardPanelView clipboardPanel;
    private GamepadPanelView gamepadPanel;
    private android.widget.FrameLayout imeWrapper;
    private android.widget.LinearLayout rootCard;
    private android.view.View dragHandleBar;
    private android.view.View dragHandlePill;
    private int floatingLeftPx = -1;
    private int floatingBottomPx = -1;
    private ClipboardManager clipboardManager;
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;
    private boolean currentPasswordField;
    private boolean currentIncognitoField;
    private TypingController typing;
    private volatile SwipeEngine swipeEngine;
    private volatile NativeSwipeEngine nativeSwipeEngine;
    private volatile boolean destroyed;
    private AsyncCandidatesDispatcher candidatesDispatcher;
    private final InlineAutofill autofill = android.os.Build.VERSION.SDK_INT >= 30 ? new InlineAutofill() : null;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new KeyboardPreferences(this);
        candidatesDispatcher = AsyncCandidatesDispatcher.forSwipeEngine();
        clipboardManager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboardManager != null) {
            clipListener = () -> ClipboardStore.get(this).captureFromSystem(this, currentPasswordField || currentIncognitoField);
            clipboardManager.addPrimaryClipChangedListener(clipListener);
        }
        loadEngineAsync();
    }

    private void loadEngineAsync() {
        initExecutor.execute(() -> {
            NativeSwipeEngine engine = NativeSwipeEngine.createFromAssets(getApplicationContext());
            Log.i(TAG, "Native engine ready (lib=" + NativeDtwBridge.isNativeLoaded()
                    + ", language=" + engine.getLoadedLanguage() + ")");
            this.nativeSwipeEngine = engine;
            this.swipeEngine = engine;
            if (destroyed) engine.shutdown();  // closed while it was loading
            if (keyboardView != null) {
                keyboardView.post(() -> attachEngineToKeyboard(engine));
            }
        });
    }

    private void attachEngineToKeyboard(SwipeEngine engine) {
        if (keyboardView == null || engine == null) return;
        initExecutor.execute(() -> engine.updateKeyboardLayout(keyboardView.getLayoutModel()));
        keyboardView.setTouchDispatcher(new FastTouchDispatcher(
                FastTouchDispatcher.EngineTouchSink.from(engine),
                SystemClock.uptimeMillis()));
    }

    @Override
    public View onCreateInputView() {
        float density = getResources().getDisplayMetrics().density;
        viewsAppLanguage = AppLocale.get(this);
        Context ui = AppLocale.localized(this);
        imeWrapper = new android.widget.FrameLayout(ui);
        // Keys and tools keep their place in an app or a phone in Arabic.
        imeWrapper.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        rootCard = new LinearLayout(ui);
        rootCard.setOrientation(LinearLayout.VERTICAL);
        LinearLayout root = rootCard;

        candidatesBar = new CandidatesBarView(ui);
        candidatesBar.setOnSettingsClickListener(this::openSettingsApp);
        candidatesBar.setOnEmojiClickListener(this::toggleEmojiPanel);
        candidatesBar.setOnMicClickListener(() -> {
            if (typing != null) typing.toggleDictation();
        });
        root.addView(candidatesBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        keyboardView = new GlissKeyboardView(ui);
        keyboardView.setLayoutMode(prefs.getDefaultLayout());
        typing = new TypingController(this, keyboardView, candidatesBar, candidatesDispatcher, prefs,
                UserHistory.get(this), GestureLog.get(this));
        keyboardView.setKeyActionListener(typing);
        candidatesBar.setOnCandidateSelectedListener(typing);
        candidatesBar.setOnCandidateLongPressListener(typing);
        candidatesBar.setOnShortcutActionListener(typing);
        attachEngineToKeyboard(swipeEngine);

        int heightPx = Math.round(prefs.getKeyboardHeightDp() * density);
        FrameLayout keysArea = new FrameLayout(ui);
        keysArea.addView(keyboardView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        emojiPanel = new EmojiPanelView(ui);
        emojiPanel.setListener(this);
        emojiPanel.setVisibility(View.GONE);
        keysArea.addView(emojiPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        editPanel = new EditPanelView(ui);
        editPanel.setListener(this);
        editPanel.setVisibility(View.GONE);
        keysArea.addView(editPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        clipboardPanel = new ClipboardPanelView(ui);
        clipboardPanel.setListener(this);
        clipboardPanel.setVisibility(View.GONE);
        keysArea.addView(clipboardPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        gamepadPanel = new GamepadPanelView(ui);
        gamepadPanel.setListener(this);
        gamepadPanel.setVisibility(View.GONE);
        keysArea.addView(gamepadPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(keysArea, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, heightPx));

        dragHandleBar = buildFloatingDragBar(ui, density);
        dragHandleBar.setVisibility(View.GONE);
        root.addView(dragHandleBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(24f * density)));

        imeWrapper.addView(rootCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM));

        applyPrefsToViews();
        keepClearOfNavigationBar();
        return imeWrapper;
    }

    /**
     * Android 15 and later draw the keyboard's window under the navigation bar: the keys stay above
     * it, on a strip of the keyboard's own colour. Before, the system does it and there is no inset left.
     */
    private void keepClearOfNavigationBar() {
        if (android.os.Build.VERSION.SDK_INT < 35) return;
        imeWrapper.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.navigationBars()
                    | android.view.WindowInsets.Type.captionBar()  // the "hide" and "globe" buttons
                    | android.view.WindowInsets.Type.displayCutout());
            if (v.getPaddingLeft() != bars.left || v.getPaddingRight() != bars.right
                    || v.getPaddingBottom() != bars.bottom) {
                v.setPadding(bars.left, 0, bars.right, bars.bottom);
                // These arrive in the middle of the first layout, where a request for another is lost:
                // the window would keep its height and cut the last row of keys.
                v.post(v::requestLayout);
            }
            return insets;
        });
        imeWrapper.requestApplyInsets();
    }

    /** The strip behind the navigation bar, and that bar's icons, follow the theme. */
    private void paintNavigationStrip(boolean floating) {
        if (android.os.Build.VERSION.SDK_INT < 35 || imeWrapper == null) return;
        int board = prefs.getTheme().boardBgColor;
        imeWrapper.setBackgroundColor(floating ? android.graphics.Color.TRANSPARENT : board);
        android.view.Window window = getWindow() != null ? getWindow().getWindow() : null;
        android.view.WindowInsetsController bars = window != null ? window.getInsetsController() : null;
        if (bars != null) {
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            boolean lightBoard = !floating && android.graphics.Color.luminance(board) > 0.5f;
            bars.setSystemBarsAppearance(lightBoard ? light : 0, light);
        }
    }

    private View buildFloatingDragBar(Context ui, float density) {
        android.widget.FrameLayout bar = new android.widget.FrameLayout(ui);
        dragHandlePill = new View(ui);
        android.widget.FrameLayout.LayoutParams pillLp = new android.widget.FrameLayout.LayoutParams(
                Math.round(48f * density), Math.round(4f * density), android.view.Gravity.CENTER);
        bar.addView(dragHandlePill, pillLp);

        final float[] downRaw = new float[2];
        final int[] downMargin = new int[2];
        bar.setOnTouchListener((v, event) -> {
            if (rootCard == null || imeWrapper == null) return false;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) rootCard.getLayoutParams();
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN -> {
                    downRaw[0] = event.getRawX();
                    downRaw[1] = event.getRawY();
                    downMargin[0] = lp.leftMargin;
                    downMargin[1] = lp.bottomMargin;
                    return true;
                }
                case android.view.MotionEvent.ACTION_MOVE -> {
                    int dx = Math.round(event.getRawX() - downRaw[0]);
                    int dy = Math.round(event.getRawY() - downRaw[1]);
                    int maxL = Math.max(0, imeWrapper.getWidth() - rootCard.getWidth());
                    int maxB = Math.max(0, imeWrapper.getHeight() - rootCard.getHeight());
                    floatingLeftPx = Math.max(0, Math.min(maxL, downMargin[0] + dx));
                    floatingBottomPx = Math.max(0, Math.min(maxB, downMargin[1] - dy));
                    lp.leftMargin = floatingLeftPx;
                    lp.bottomMargin = floatingBottomPx;
                    rootCard.setLayoutParams(lp);
                    return true;
                }
            }
            return false;
        });
        return bar;
    }

    private void applyFloatingContainerLayout(QwertyLayoutModel.HandMode mode) {
        if (rootCard == null || prefs == null) return;
        float density = getResources().getDisplayMetrics().density;
        boolean floating = mode == QwertyLayoutModel.HandMode.FLOATING;
        if (dragHandleBar != null) {
            dragHandleBar.setVisibility(floating ? View.VISIBLE : View.GONE);
        }
        if (floating) {
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int cardW = Math.min(Math.round(316f * density), screenW - Math.round(24f * density));
            if (floatingLeftPx < 0) {
                floatingLeftPx = Math.max(0, (screenW - cardW) / 2);
            }
            if (floatingBottomPx < 0) {
                floatingBottomPx = Math.round(18f * density);
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    cardW, ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.BOTTOM | android.view.Gravity.START);
            lp.leftMargin = floatingLeftPx;
            lp.bottomMargin = floatingBottomPx;
            rootCard.setLayoutParams(lp);
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
            gd.setColor(prefs.getTheme().boardBgColor);
            gd.setCornerRadius(14f * density);
            gd.setStroke(Math.round(1f * density), prefs.getTheme().hintTextColor);
            rootCard.setBackground(gd);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                rootCard.setElevation(10f * density);
            }
        } else {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.BOTTOM);
            rootCard.setLayoutParams(lp);
            rootCard.setBackground(null);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                rootCard.setElevation(0f);
            }
        }
        paintNavigationStrip(floating);
        if (dragHandlePill != null) {
            android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
            pill.setColor(prefs.getTheme().hintTextColor);
            pill.setCornerRadius(4f * density);
            dragHandlePill.setBackground(pill);
        }
    }

    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (prefs != null && prefs.getHandMode() == QwertyLayoutModel.HandMode.FLOATING
                && imeWrapper != null && rootCard != null && imeWrapper.getHeight() > 0) {
            outInsets.contentTopInsets = imeWrapper.getHeight();
            outInsets.visibleTopInsets = imeWrapper.getHeight();
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
            outInsets.touchableRegion.set(
                    rootCard.getLeft(), rootCard.getTop(),
                    rootCard.getRight(), rootCard.getBottom());
        }
    }

    private void applyPrefsToViews() {
        if (prefs == null) return;
        appliedPrefsSeq = prefs.getChangeSeq();
        appliedNight = prefs.isNight();
        KeyboardTheme theme = prefs.getTheme();
        int trailColor = prefs.getEffectiveTrailColor();

        if (keyboardView != null) {
            QwertyLayoutModel.Mode m = keyboardView.getLayoutMode();
            if (m != QwertyLayoutModel.Mode.SYMBOLS && m != QwertyLayoutModel.Mode.SYMBOLS_ALT
                    && m != QwertyLayoutModel.Mode.NUMPAD) {
                keyboardView.setLayoutMode(prefs.getDefaultLayout());
            }
            keyboardView.applyPreferences(prefs);
            float density = getResources().getDisplayMetrics().density;
            int targetHeightPx = Math.round(prefs.getKeyboardHeightDp() * density);
            View keysArea = (View) keyboardView.getParent();
            ViewGroup.LayoutParams lp = keysArea != null ? keysArea.getLayoutParams() : null;
            if (lp != null && lp.height != targetHeightPx) {
                lp.height = targetHeightPx;
                keysArea.setLayoutParams(lp);
            }
        }
        if (candidatesBar != null) {
            candidatesBar.applyTheme(theme, trailColor);
        }
        if (emojiPanel != null) {
            emojiPanel.applyTheme(theme, trailColor);
        }
        if (editPanel != null) {
            editPanel.applyTheme(theme, trailColor);
        }
        if (clipboardPanel != null) {
            clipboardPanel.applyTheme(theme, trailColor);
        }
        if (gamepadPanel != null) {
            gamepadPanel.applyTheme(theme, trailColor);
        }
        applyFloatingContainerLayout(prefs.getHandMode());
        if (nativeSwipeEngine != null) {
            NativeSwipeEngine engine = nativeSwipeEngine;
            initExecutor.execute(() -> engine.reloadFromAssets(getApplicationContext()));
        }
    }

    /** Text dictated in VoiceInputActivity, typed when the field gets the focus back. */
    private static volatile String pendingVoiceText;

    static void setPendingVoiceText(String text) {
        pendingVoiceText = text;
    }

    private static String takePendingVoiceText() {
        String t = pendingVoiceText;
        pendingVoiceText = null;
        return t;
    }

    /**
     * Microphone button. Google voice typing ("Saisie vocale Google") enabled as a keyboard: switch to
     * it (its keyboard button comes back here). Otherwise: Google's dictation dialog.
     */
    private void startVoiceTyping() {
        if (typing != null) {
            typing.reset();
        }
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            for (InputMethodInfo imi : imm.getEnabledInputMethodList()) {
                if (imi.getPackageName().equals(getPackageName())) continue;
                for (InputMethodSubtype st : imm.getEnabledInputMethodSubtypeList(imi, true)) {
                    if ("voice".equals(st.getMode())) {
                        Log.i(TAG, "Voice typing: switching to " + imi.getId());
                        try {
                            switchInputMethod(imi.getId(), st);
                            return;
                        } catch (RuntimeException e) {
                            Log.w(TAG, "Voice typing: switch failed", e);
                        }
                    }
                }
            }
        }
        Log.i(TAG, "Voice typing: Google dictation dialog");
        Intent intent = new Intent(this, VoiceInputActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        String lang = prefs != null ? prefs.speechTag() : "fr-FR";
        intent.putExtra(VoiceInputActivity.EXTRA_LANGUAGE_TAG, lang);
        startActivity(intent);
    }

    private void openSettingsApp() {
        Intent intent = new Intent(this, SettingsActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        currentPasswordField = TypingController.isPasswordInput(info);
        currentIncognitoField = TypingController.isIncognitoInput(info);
        if (!restarting) {
            if (autofill != null) autofill.clear(candidatesBar);
            showPanel(Panel.NONE);
        }
        if (viewsAppLanguage != null && !viewsAppLanguage.equals(AppLocale.get(this))) {
            setInputView(onCreateInputView());
        } else if (prefs != null && (prefs.getChangeSeq() != appliedPrefsSeq
                || prefs.isNight() != appliedNight)) {
            applyPrefsToViews();
        }
        if (swipeEngine != null) {
            swipeEngine.startSession();
            if (keyboardView != null) {
                swipeEngine.updateKeyboardLayout(keyboardView.getLayoutModel());
            }
        }
        if (typing != null) {
            typing.setEditorInfo(info);
            typing.onStartInput(info.initialSelStart, info.initialSelEnd);
            String voice = takePendingVoiceText();
            if (voice != null) {
                typing.onVoiceText(voice);
            }
        }
    }

    /** Android asks what the bar can show of the password manager's logins; null: nothing, thanks. */
    @android.annotation.TargetApi(30)
    @Override
    public android.view.inputmethod.InlineSuggestionsRequest onCreateInlineSuggestionsRequest(android.os.Bundle uiExtras) {
        if (prefs == null || !prefs.isAutofillInBar()) return null;
        return InlineAutofill.request(this, prefs.getTheme());
    }

    @android.annotation.TargetApi(30)
    @Override
    public boolean onInlineSuggestionsResponse(android.view.inputmethod.InlineSuggestionsResponse response) {
        if (autofill == null || candidatesBar == null) return false;
        autofill.show(response, candidatesBar.getContext(), candidatesBar);
        return true;
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        if (typing != null) {
            typing.onSelectionChanged(newSelStart, newSelEnd);
        }
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        if (keyboardView != null) keyboardView.dismissPopups();
        if (candidatesBar != null) candidatesBar.dismissPopups();
        if (autofill != null) autofill.clear(candidatesBar);
        if (typing != null) {
            typing.stopDictation();
        }
        if (typing != null) {
            typing.reset();
        }
        if (candidatesDispatcher != null) {
            candidatesDispatcher.removePendingBuild();
        }
        if (swipeEngine != null) {
            swipeEngine.finishSession();
        }
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        if (clipboardManager != null && clipListener != null) {
            clipboardManager.removePrimaryClipChangedListener(clipListener);
        }
        if (typing != null) {
            typing.releaseDictation();
        }
        UserHistory.get(this).flush();
        if (candidatesDispatcher != null) {
            candidatesDispatcher.shutdown();
        }
        if (swipeEngine != null) {
            swipeEngine.shutdown();
        }
        initExecutor.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------------------------------
    // TypingController.Host
    // ------------------------------------------------------------------------------------------

    @Override
    public InputConnection inputConnection() {
        return getCurrentInputConnection();
    }

    @Override
    public SwipeEngine engine() {
        return swipeEngine;
    }

    @Override
    public void onEmojiRequested() {
        showPanel(Panel.EMOJI);
    }

    @Override
    public void onEditRequested() {
        showPanel(Panel.EDIT);
    }

    @Override
    public void onClipboardRequested() {
        showPanel(Panel.CLIPBOARD);
    }

    @Override
    public void onGamepadRequested() {
        showPanel(Panel.GAMEPAD);
    }

    @Override
    public void onHandModeApplied(QwertyLayoutModel.HandMode mode) {
        applyFloatingContainerLayout(mode);
    }

    @Override
    public void onMicPermissionNeeded() {
        Intent intent = new Intent(this, SettingsActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(SettingsActivity.EXTRA_REQUEST_MIC, true);
        startActivity(intent);
    }

    @Override
    public void onDictationUnavailable() {
        startVoiceTyping();
    }

    @Override
    public void onSettingsRequested() {
        openSettingsApp();
    }

    @Override
    public void onLanguageSwitchRequested() {
        if (prefs == null) return;
        applyLanguage(prefs.cycleLanguage());
    }

    @Override
    public void onLanguageChosen(String modeName) {
        if (prefs == null) return;
        prefs.setActiveId(modeName);
        applyLanguage(prefs.getActiveLabel());
    }

    /** The language changed: its layout, its space bar label, its dictionaries. */
    private void applyLanguage(String label) {
        applyPrefsToViews();
        if (candidatesBar != null) {
            candidatesBar.flashMessage(label);
        }
    }

    @Override
    public void onKeyboardLayoutChanged(QwertyLayoutModel layoutModel) {
        SwipeEngine engine = swipeEngine;
        if (engine != null) {
            initExecutor.execute(() -> engine.updateKeyboardLayout(layoutModel));
        }
    }

    // ------------------------------------------------------------------------------------------
    // Overlay panels (Emoji, Edit pad, Clipboard)
    // ------------------------------------------------------------------------------------------

    private enum Panel { NONE, EMOJI, EDIT, CLIPBOARD, GAMEPAD }

    private void toggleEmojiPanel() {
        boolean isEmoji = emojiPanel != null && emojiPanel.getVisibility() == View.VISIBLE;
        showPanel(isEmoji ? Panel.NONE : Panel.EMOJI);
    }

    private void showPanel(Panel panel) {
        if (keyboardView == null) return;
        boolean overlay = panel != Panel.NONE;
        if (overlay && typing != null) typing.reset();
        if (panel == Panel.EMOJI && emojiPanel != null) emojiPanel.onShown();
        if (panel == Panel.EDIT && editPanel != null) editPanel.onShown();
        if (panel == Panel.CLIPBOARD && clipboardPanel != null) clipboardPanel.onShown(currentPasswordField || currentIncognitoField);

        if (emojiPanel != null) emojiPanel.setVisibility(panel == Panel.EMOJI ? View.VISIBLE : View.GONE);
        if (editPanel != null) editPanel.setVisibility(panel == Panel.EDIT ? View.VISIBLE : View.GONE);
        if (clipboardPanel != null) clipboardPanel.setVisibility(panel == Panel.CLIPBOARD ? View.VISIBLE : View.GONE);
        if (gamepadPanel != null) gamepadPanel.setVisibility(panel == Panel.GAMEPAD ? View.VISIBLE : View.GONE);
        keyboardView.setVisibility(overlay ? View.INVISIBLE : View.VISIBLE);

        View keysArea = (View) keyboardView.getParent();
        if (candidatesBar != null && keysArea != null && prefs != null) {
            float density = getResources().getDisplayMetrics().density;
            int keysPx = Math.round(prefs.getKeyboardHeightDp() * density);
            int barPx = Math.round(42f * density);
            candidatesBar.setVisibility(overlay ? View.GONE : View.VISIBLE);
            ViewGroup.LayoutParams lp = keysArea.getLayoutParams();
            int target = overlay ? keysPx + barPx : keysPx;
            if (lp != null && lp.height != target) {
                lp.height = target;
                keysArea.setLayoutParams(lp);
            }
        }
    }

    @Override
    public void onEmoji(String emoji) {
        if (typing != null) typing.commitRaw(emoji);
    }

    @Override
    public void onEmojiBackspace() {
        if (typing != null) typing.deleteOneCharacter();
    }

    @Override
    public void onEmojiSpace() {
        if (typing != null) typing.commitRaw(" ");
    }

    @Override
    public void onEmojiClose() {
        showPanel(Panel.NONE);
        if (typing != null) typing.updateAutoShift();
    }

    @Override
    public void onEmojiSearchRequested() {
        showPanel(Panel.NONE);
        if (typing != null) typing.startEmojiSearch();
    }

    @Override
    public void onEditKey(int keyCode, boolean selectHeld) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        long now = SystemClock.uptimeMillis();
        int meta = selectHeld ? KeyEvent.META_SHIFT_ON : 0;
        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta));
        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta));
    }

    @Override
    public void onEditAction(CandidatesBarView.ShortcutAction action) {
        if (typing != null) typing.onShortcutAction(action);
    }

    @Override
    public void onEditBackspace() {
        if (typing != null) typing.deleteOneCharacter();
    }

    @Override
    public void onEditClose() {
        showPanel(Panel.NONE);
        if (typing != null) typing.updateAutoShift();
    }

    @Override
    public void onGamepadKeyEvent(int keyCode, int action) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        long now = SystemClock.uptimeMillis();
        ic.sendKeyEvent(new KeyEvent(now, now, action, keyCode, 0));
    }

    @Override
    public void onGamepadClose() {
        showPanel(Panel.NONE);
        if (typing != null) typing.updateAutoShift();
    }

    @Override
    public void onClipboardInsert(String text) {
        if (typing != null && text != null) typing.commitRaw(text);
        showPanel(Panel.NONE);
    }

    @Override
    public void onClipboardClose() {
        showPanel(Panel.NONE);
        if (typing != null) typing.updateAutoShift();
    }
}
