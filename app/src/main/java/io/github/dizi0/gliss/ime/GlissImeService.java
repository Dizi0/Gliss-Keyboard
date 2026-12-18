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
    /** App language the current views were built with (see {@link AppLocale}). */
    private String viewsAppLanguage;

    private GlissKeyboardView keyboardView;
    private CandidatesBarView candidatesBar;
    private EmojiPanelView emojiPanel;
    private EditPanelView editPanel;
    private ClipboardPanelView clipboardPanel;
    private GamepadPanelView gamepadPanel;
    private ClipboardManager clipboardManager;
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;
    private boolean currentPasswordField;
    private TypingController typing;
    private volatile SwipeEngine swipeEngine;
    private volatile NativeSwipeEngine nativeSwipeEngine;
    private AsyncCandidatesDispatcher candidatesDispatcher;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new KeyboardPreferences(this);
        candidatesDispatcher = AsyncCandidatesDispatcher.forSwipeEngine();
        clipboardManager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboardManager != null) {
            clipListener = () -> ClipboardStore.get(this).captureFromSystem(this, currentPasswordField);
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
        LinearLayout root = new LinearLayout(ui);
        root.setOrientation(LinearLayout.VERTICAL);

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

        applyPrefsToViews();
        return root;
    }

    private void applyPrefsToViews() {
        if (prefs == null) return;
        appliedPrefsSeq = prefs.getChangeSeq();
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
        if (!restarting) {
            showPanel(Panel.NONE);
        }
        if (viewsAppLanguage != null && !viewsAppLanguage.equals(AppLocale.get(this))) {
            setInputView(onCreateInputView());
        } else if (prefs != null && prefs.getChangeSeq() != appliedPrefsSeq) {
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
        if (clipboardManager != null && clipListener != null) {
            clipboardManager.removePrimaryClipChangedListener(clipListener);
        }
        if (typing != null) {
            typing.releaseDictation();
        }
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
        if (panel == Panel.CLIPBOARD && clipboardPanel != null) clipboardPanel.onShown(currentPasswordField);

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
