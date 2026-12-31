package io.github.dizi0.gliss.settings;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.text.Selection;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.engine.NativeSwipeEngine;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.ime.CandidatesBarView;
import io.github.dizi0.gliss.ime.EmojiPanelView;
import io.github.dizi0.gliss.ime.GlissKeyboardView;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.ime.TypingController;
import io.github.dizi0.gliss.input.AsyncCandidatesDispatcher;
import io.github.dizi0.gliss.input.FastTouchDispatcher;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import io.github.dizi0.gliss.prefs.UserHistory;
import java.util.ArrayList;
import java.util.List;

/** The real keyboard docked at the bottom of the settings, with a text field to try changes. */
final class PreviewDock extends SettingsUi {

    private final SettingsActivity activity;
    private final KeyboardPreferences prefs;
    private final AsyncCandidatesDispatcher previewDispatcher = AsyncCandidatesDispatcher.forSwipeEngine();

    private final LinearLayout root;
    private EditText testInput;
    private final List<TextView> fieldChips = new ArrayList<>();
    private int fieldChosen;
    private InputConnection testConnection;
    private TypingController previewTyping;
    private CandidatesBarView previewBar;
    private GlissKeyboardView previewKeyboard;
    private EmojiPanelView previewEmoji;
    private volatile NativeSwipeEngine previewEngine;
    private volatile boolean closed;
    private boolean wanted = true;

    PreviewDock(SettingsActivity activity) {
        super(activity, activity.palette());
        this.activity = activity;
        this.prefs = activity.prefs();
        root = buildRoot();
        refreshAppearance();
    }

    View view() {
        return root;
    }

    boolean isWanted() {
        return wanted;
    }

    void setWanted(boolean wanted) {
        this.wanted = wanted;
        showIfWanted();
    }

    void showIfWanted() {
        boolean rises = wanted && root.getVisibility() != View.VISIBLE && root.isAttachedToWindow();
        root.setVisibility(wanted ? View.VISIBLE : View.GONE);
        if (rises) {
            root.setTranslationY(dp(56));
            root.setAlpha(0f);
            root.animate().translationY(0f).alpha(1f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        }
    }

    /** For a moment: a field of the page is using the system keyboard. */
    void hide() {
        root.setVisibility(View.GONE);
    }

    void closeEmoji() {
        if (previewEmoji.getVisibility() == View.VISIBLE) showPreviewEmoji(false);
    }

    void onPause() {
        previewTyping.flushLog();
        previewTyping.stopDictation();
    }

    void shutdown() {
        closed = true;
        previewDispatcher.shutdown();
        NativeSwipeEngine eng = previewEngine;
        if (eng != null) {
            activity.runInBackground(eng::shutdown);
        }
    }

    private LinearLayout buildRoot() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);

        testInput = new EditText(activity) {
            @Override
            protected void onSelectionChanged(int selStart, int selEnd) {
                super.onSelectionChanged(selStart, selEnd);
                if (previewTyping != null) previewTyping.onSelectionChanged(selStart, selEnd);
            }
        };
        testInput.setHint(getString(R.string.test_area));
        testInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        testInput.setMaxLines(3);
        testInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        testInput.setShowSoftInputOnFocus(false);  // the docked keyboard is the only keyboard here
        testInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) hideSystemKeyboard(v);
        });
        testInput.setOnClickListener(this::hideSystemKeyboard);
        testInput.setOnEditorActionListener((v, actionId, event) -> {
            Toast.makeText(activity, getString(R.string.test_action, actionId), Toast.LENGTH_SHORT).show();
            return true;
        });
        testInput.setPadding(dp(14), dp(10), dp(14), dp(10));

        // Quick field-type switcher to test Send, Search, Email, Numpad, Password directly
        HorizontalScrollView fieldScroll = new HorizontalScrollView(activity);
        fieldScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout fieldRow = new LinearLayout(activity);
        fieldRow.setOrientation(LinearLayout.HORIZONTAL);
        fieldRow.setPadding(dp(12), dp(8), dp(12), 0);
        Object[][] fieldModes = {
            {getString(R.string.field_text), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE},
            {getString(R.string.field_send), InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND},
            {getString(R.string.field_search), InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH},
            {getString(R.string.field_email), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, EditorInfo.IME_ACTION_NEXT},
            {getString(R.string.field_number), InputType.TYPE_CLASS_NUMBER, EditorInfo.IME_ACTION_DONE},
            {getString(R.string.field_password), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE},
        };
        for (int i = 0; i < fieldModes.length; i++) {
            final int idx = i;
            TextView chip = pill((String) fieldModes[i][0], 0, 0);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMarginEnd(dp(6));
            chip.setOnClickListener(v -> {
                int it = (int) fieldModes[idx][1];
                int ime = (int) fieldModes[idx][2];
                testInput.setInputType(it);
                testInput.setImeOptions(ime);
                EditorInfo ei = new EditorInfo();
                ei.inputType = it;
                ei.imeOptions = ime;
                previewTyping.setEditorInfo(ei);
                fieldChosen = idx;
                paintTestArea();
            });
            fieldChips.add(chip);
            fieldRow.addView(chip, clp);
        }
        fieldScroll.addView(fieldRow);
        root.addView(fieldScroll);

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(dp(12), dp(8), dp(12), dp(8));
        root.addView(testInput, ilp);

        previewBar = new CandidatesBarView(activity);
        previewBar.setOnSettingsClickListener(() -> { });

        previewBar.setOnEmojiClickListener(() -> showPreviewEmoji(previewEmoji.getVisibility() != View.VISIBLE));
        previewBar.setOnMicClickListener(() -> previewTyping.toggleDictation());
        // Keys keep their place whatever the app's language.
        previewBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.addView(previewBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        previewKeyboard = new GlissKeyboardView(activity);
        previewKeyboard.setLayoutMode(prefs.getDefaultLayout());
        previewTyping = new TypingController(new PreviewHost(), previewKeyboard, previewBar, previewDispatcher,
                prefs, UserHistory.get(activity), GestureLog.get(activity));
        previewTyping.setLogSource("preview");
        previewTyping.setGestureListener(activity::onGesture);
        previewKeyboard.setKeyActionListener(previewTyping);
        previewBar.setOnCandidateSelectedListener(previewTyping);
        previewBar.setOnShortcutActionListener(previewTyping);
        FrameLayout keysArea = new FrameLayout(activity);
        keysArea.addView(previewKeyboard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        previewEmoji = new EmojiPanelView(activity);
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
        keysArea.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.addView(keysArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(prefs.getKeyboardHeightDp())));

        return root;
    }

    /** Microphone of the test area: Google's dictation dialog (an app cannot switch keyboards). */
    private void startPreviewVoice() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                prefs.speechTag());
        try {
            activity.startActivityForResult(intent, SettingsActivity.REQUEST_VOICE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, getString(R.string.voice_unavailable), Toast.LENGTH_LONG).show();
        }
    }

    void onVoiceResult(int resultCode, Intent data) {
        if (resultCode == Activity.RESULT_OK && data != null && previewTyping != null) {
            ArrayList<String> results =
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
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

    void hideSystemKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    /** The test field seen through its own InputConnection, exactly like an app seen by the IME. */
    private final class PreviewHost implements TypingController.Host {
        @Override
        public InputConnection inputConnection() {
            if (testConnection == null && testInput != null) {
                EditorInfo info = new EditorInfo();
                testConnection = testInput.onCreateInputConnection(info);
            }
            return testConnection;
        }

        @Override
        public boolean moveCursorLine(boolean down) {
            if (testInput != null && testInput.getLayout() != null) {
                if (down) Selection.moveDown(testInput.getText(), testInput.getLayout());
                else Selection.moveUp(testInput.getText(), testInput.getLayout());
            }
            return true;  // the field has no focus: an arrow key would move around the settings
        }

        @Override
        public SwipeEngine engine() {
            return previewEngine;
        }

        @Override
        public void onKeyboardLayoutChanged(QwertyLayoutModel layoutModel) {
            NativeSwipeEngine eng = previewEngine;
            if (eng != null) {
                activity.runInBackground(() -> eng.updateKeyboardLayout(layoutModel));
            }
        }

        @Override
        public void onEmojiRequested() {
            showPreviewEmoji(true);
        }

        @Override
        public void onMicPermissionNeeded() {
            activity.requestMicPermission();
        }

        @Override
        public void onDictationUnavailable() {
            startPreviewVoice();
        }

        @Override
        public void onLanguageSwitchRequested() {
            previewBar.flashMessage(prefs.cycleLanguage());
            reloadDictionary();
            activity.refreshLivePreviewAppearance();
        }

        @Override
        public void onLanguageChosen(String id) {
            prefs.setActiveId(id);
            previewBar.flashMessage(prefs.getActiveLabel());
            reloadDictionary();
            activity.refreshLivePreviewAppearance();
        }
    }

    void initEngineAsync() {
        activity.runInBackground(() -> {
            NativeSwipeEngine eng = NativeSwipeEngine.createFromAssets(activity.getApplicationContext());
            previewEngine = eng;
            if (closed) {  // while it was loading
                eng.shutdown();
                return;
            }
            previewKeyboard.post(() -> {
                activity.runInBackground(() -> eng.updateKeyboardLayout(previewKeyboard.getLayoutModel()));
                previewKeyboard.setTouchDispatcher(new FastTouchDispatcher(
                        FastTouchDispatcher.EngineTouchSink.from(eng), SystemClock.uptimeMillis()));
            });
        });
    }

    void reloadDictionary() {
        NativeSwipeEngine eng = previewEngine;
        if (eng != null) {
            activity.runInBackground(() -> eng.reloadFromAssets(activity.getApplicationContext()));
        }
    }

    /** The test field and its types sit on the keyboard's board: they take the keyboard's colours. */
    private void paintTestArea() {
        KeyboardTheme t = prefs.getTheme();
        int accent = prefs.getEffectiveTrailColor();
        int onAccent = KeyboardTheme.onColor(accent);
        for (int i = 0; i < fieldChips.size(); i++) {
            boolean on = i == fieldChosen;
            int fill = on ? accent : t.keyBgColor;
            fieldChips.get(i).setBackground(touchable(rounded(fill, fill, dp(20)), dp(20)));
            fieldChips.get(i).setTextColor(on ? onAccent : t.keyTextColor);
        }
        testInput.setBackground(rounded(t.keyBgColor, t.keyBgColor, dp(14)));
        testInput.setTextColor(t.keyTextColor);
        testInput.setHintTextColor(t.hintTextColor);
        testInput.setPadding(dp(14), dp(10), dp(14), dp(10));
    }

    void refreshAppearance() {
        KeyboardTheme theme = prefs.getTheme();
        root.setBackgroundColor(theme.boardBgColor);
        previewBar.applyTheme(theme, prefs.getEffectiveTrailColor());
        paintTestArea();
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
}
