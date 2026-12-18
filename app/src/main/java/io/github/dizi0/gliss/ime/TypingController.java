package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.R;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.input.AsyncCandidatesDispatcher;
import io.github.dizi0.gliss.prefs.ClipboardStore;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.TextShortcutsStore;
import io.github.dizi0.gliss.prefs.UserHistory;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Everything that turns keys and gestures into text, shared by the real keyboard (IME) and the
 * test field of the settings app, so both behave exactly the same. It only talks to the text
 * field through an {@link InputConnection}.
 *
 * Behaviour (as in the original Swype):
 * - a swiped word is committed with its automatic leading space; Backspace right after it erases
 *   the whole word (and that space), as long as the cursor hasn't moved. After a space or any
 *   other key, Backspace erases one character again;
 * - Backspace with a selection (Gliss+A, or the app's "Select all") erases the whole selection;
 * - picking a suggestion replaces the swiped word;
 * - tapping a letter right after a swiped word starts a new word (automatic space);
 * - putting the cursor on an earlier word shows its suggestions again (the other candidates of
 *   that swipe, or completions); picking one replaces the whole word;
 * - a word typed key by key without its accents gets them when it ends ("deja " → "déjà ");
 * - Enter performs the field's action (send, search...) when it has one;
 * - what the user keeps or corrects is learned ({@link UserHistory}).
 */
public final class TypingController implements GlissKeyboardView.KeyActionListener,
        CandidatesBarView.OnCandidateSelectedListener,
        CandidatesBarView.OnCandidateLongPressListener,
        CandidatesBarView.OnShortcutActionListener {

    /** What differs between the IME and the settings preview. */
    public interface Host {
        InputConnection inputConnection();

        SwipeEngine engine();

        default void onEmojiRequested() {}

        default void onEditRequested() {}

        default void onClipboardRequested() {}

        default void onGamepadRequested() {}

        default void onHandModeApplied(QwertyLayoutModel.HandMode mode) {}

        default void onLanguageSwitchRequested() {}

        default void onLanguageChosen(String modeName) {}

        default void onKeyboardLayoutChanged(QwertyLayoutModel layoutModel) {}

        default void onSettingsRequested() {}

        /** Dictation needs the microphone permission, which only an activity can ask for. */
        default void onMicPermissionNeeded() {}

        /** No speech recognition service on this phone: the host's own fallback. */
        default void onDictationUnavailable() {}
    }

    private final Host host;
    private final GlissKeyboardView keyboard;
    private final CandidatesBarView bar;
    private final AsyncCandidatesDispatcher dispatcher;
    private final KeyboardPreferences prefs;
    private final UserHistory history;
    private final GestureLog gestureLog;
    private String logSource = "ime";

    // Gesture journal (opt-in): the last swipe waits for its outcome; swipes erased right away
    // wait for what the user writes instead (their real intent).
    private GestureLog.Record pendingLog;
    private final List<GestureLog.Record> erasedLogs = new ArrayList<>();

    private final StringBuilder tapPrefix = new StringBuilder();
    private boolean contextFreshForGesture;

    // Last swiped word, while Backspace may still erase it whole.
    private String swipeText;     // exactly what was committed (leading space included)
    private String swipeWord;     // the word itself
    private String swipePrev = "";
    private int swipeEnd = -1;    // cursor right after it, -1 if unknown

    // Selection reported by the editor (onUpdateSelection / onSelectionChanged).
    private int selStart = -1;
    /** We put a space after a picked word: punctuation typed next replaces it ("mot ." -> "mot."). */
    private boolean autoSpace;
    private int selEnd = -1;
    private int editing;          // > 0 while we edit: selection callbacks are ours, not the user's

    // Enter: the field's action (send, go, search...), 0 for a new line.
    private int enterAction;
    private int rawImeAction;
    private boolean passwordMode;
    private boolean incognitoMode;
    private boolean numpadMode;
    private boolean emojiSearchMode;
    private final StringBuilder emojiSearchQuery = new StringBuilder();
    private boolean expandedShortcutActive;

    // Re-correction: the other candidates of recent swipes, by word, and the word under the cursor
    // when the user put the cursor on it.
    private static final int RECENT_SWIPES = 40;
    private final Map<String, List<SwipeEngine.CandidateItem>> recentSwipes =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<SwipeEngine.CandidateItem>> e) {
                    return size() > RECENT_SWIPES;
                }
            };
    private String cursorWord = "";  // word the cursor was put on (before + after), "" if none

    public TypingController(Host host, GlissKeyboardView keyboard, CandidatesBarView bar,
                            AsyncCandidatesDispatcher dispatcher, KeyboardPreferences prefs, UserHistory history,
                            GestureLog gestureLog) {
        this.host = host;
        this.keyboard = keyboard;
        this.bar = bar;
        this.dispatcher = dispatcher;
        this.prefs = prefs;
        this.history = history;
        this.gestureLog = gestureLog;
    }

    // ------------------------------------------------------------------------------------------
    // Field lifecycle and cursor tracking
    // ------------------------------------------------------------------------------------------

    /** The field being edited: what Enter does there. */
    public void setEditorInfo(EditorInfo info) {
        int action = 0;
        int raw = 0;
        if (info != null) {
            int a = info.imeOptions & EditorInfo.IME_MASK_ACTION;
            raw = a;
            boolean noEnterAction = (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
            if (!noEnterAction && (a == EditorInfo.IME_ACTION_SEND || a == EditorInfo.IME_ACTION_GO
                    || a == EditorInfo.IME_ACTION_SEARCH || a == EditorInfo.IME_ACTION_NEXT
                    || a == EditorInfo.IME_ACTION_DONE)) {
                action = a;
            }
        }
        rawImeAction = raw;
        enterAction = action;
        keyboard.setEnterAction(action);

        QwertyLayoutModel.FieldKind kind = QwertyLayoutModel.FieldKind.TEXT;
        if (info != null && (info.inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT) {
            int variation = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
            if (variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) {
                kind = QwertyLayoutModel.FieldKind.EMAIL;
            } else if (variation == EditorInfo.TYPE_TEXT_VARIATION_URI) {
                kind = QwertyLayoutModel.FieldKind.URL;
            }
        }
        keyboard.setFieldKind(kind);

        passwordMode = isPasswordInput(info);
        incognitoMode = isIncognitoInput(info);
        keyboard.setPasswordMode(passwordMode);
        if (bar != null) {
            bar.setIncognitoMode(incognitoMode);
        }
        numpadMode = isNumpadInput(info);
        if (numpadMode) {
            keyboard.setLayoutMode(QwertyLayoutModel.Mode.NUMPAD);
        } else if (keyboard.getLayoutMode() == QwertyLayoutModel.Mode.NUMPAD) {
            keyboard.setLayoutMode(prefs.getDefaultLayout());
        }
        if (passwordMode && bar != null) {
            bar.setLivePreviewText(null);
            bar.setCandidateItems(null);
        }
    }

    static boolean isNumpadInput(EditorInfo info) {
        if (info == null) return false;
        int cls = info.inputType & EditorInfo.TYPE_MASK_CLASS;
        return cls == EditorInfo.TYPE_CLASS_NUMBER
                || cls == EditorInfo.TYPE_CLASS_PHONE
                || cls == EditorInfo.TYPE_CLASS_DATETIME;
    }

    static boolean isIncognitoInput(EditorInfo info) {
        return info != null && (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
    }

    private boolean isPrivateSession() {
        return passwordMode || incognitoMode;
    }

    static boolean isPasswordInput(EditorInfo info) {
        if (info == null) return false;
        int cls = info.inputType & EditorInfo.TYPE_MASK_CLASS;
        int var = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
        if (cls == EditorInfo.TYPE_CLASS_TEXT) {
            return var == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                    || var == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || var == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
        }
        if (cls == EditorInfo.TYPE_CLASS_NUMBER) {
            return var == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD;
        }
        return false;
    }

    private String pendingClipLabel;
    private String pendingClipFullText;

    public void onStartInput(int initialSelStart, int initialSelEnd) {
        flushErasedLogs();
        selStart = initialSelStart;
        selEnd = initialSelEnd;
        reset();
        refreshContext();
        updateAutoShift();
        android.content.Context ctx = keyboard.getContext();
        if (ctx != null && prefs.isArabicTashkeel()) {
            ArabicTashkeel.get(ctx).preload();
        }
        if (bar != null) {
            bar.setCurrentHandMode(prefs.getHandMode());
        }
        if (ctx != null && !isPrivateSession()) {
            ClipboardStore.get(ctx).captureFromSystem(ctx, false);
            if (isFieldEmpty(host.inputConnection())) {
                SwipeEngine.CandidateItem clip = buildClipboardCandidate();
                if (clip != null && bar != null) {
                    List<SwipeEngine.CandidateItem> one = new ArrayList<>(1);
                    one.add(clip);
                    bar.setCandidateItems(one);
                }
            }
        }
    }

    private static boolean isFieldEmpty(InputConnection ic) {
        if (ic == null) return false;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        CharSequence after = ic.getTextAfterCursor(1, 0);
        return (before == null || before.length() == 0) && (after == null || after.length() == 0);
    }

    /** The editor's selection changed (typing, tap elsewhere, "Select all"...). */
    public void onSelectionChanged(int newSelStart, int newSelEnd) {
        selStart = newSelStart;
        selEnd = newSelEnd;
        if (editing > 0 || (dictation != null && dictation.isActive())) {
            return;
        }
        if (newSelStart != newSelEnd) {
            forgetSwipe();
            tapPrefix.setLength(0);
            return;
        }
        if (swipeText != null && swipeEnd >= 0 && newSelStart == swipeEnd) {
            return;  // still right after the swiped word
        }
        if (swipeText != null) {
            forgetSwipe();  // the cursor moved away: Backspace erases characters again
        }
        onCursorPlaced();
    }

    /**
     * The cursor is somewhere new (the user tapped in the text, or typed/erased a letter): if it
     * touches a word, that word becomes the one being edited and its suggestions show again.
     */
    private void onCursorPlaced() {
        if (passwordMode) return;
        InputConnection ic = host.inputConnection();
        if (ic == null) return;
        String before = wordBeforeCursor(ic);
        String after = wordAfterCursor(ic);
        String word = before + after;
        if (!word.isEmpty()) {
            String fullBefore = wordBeforeCursor(ic, true);
            String fullAfter = wordAfterCursor(ic, true);
            String fullWord = fullBefore + fullAfter;
            if (!fullWord.equals(word) && recentSwipes.containsKey(fullWord.toLowerCase(Locale.ROOT))) {
                before = fullBefore;
                after = fullAfter;
                word = fullWord;
            }
        }
        if (cursorWord.isEmpty() && after.isEmpty() && before.contentEquals(tapPrefix)) {
            return;  // the word we are typing: nothing new
        }
        if (word.equals(cursorWord) && before.contentEquals(tapPrefix)) {
            return;  // same word, same place
        }
        autoSpace = false;
        tapPrefix.setLength(0);
        tapPrefix.append(before);
        cursorWord = word;
        if (word.isEmpty()) {
            SwipeEngine engine = host.engine();
            if (engine != null) engine.updateTapPrefix("");
            if (bar != null) bar.setCandidateItems(null);
            return;
        }
        showWordSuggestions(word);
    }

    /** Suggestions for a word put back under the cursor: its swipe's other candidates, or completions. */
    private void showWordSuggestions(String word) {
        List<SwipeEngine.CandidateItem> alts = recentSwipes.get(word.toLowerCase(Locale.ROOT));
        if (alts != null && bar != null) {
            List<SwipeEngine.CandidateItem> shown = new ArrayList<>();
            boolean cap = Character.isUpperCase(word.charAt(0));
            for (SwipeEngine.CandidateItem it : alts) {
                String w = cap && !it.word.isEmpty() ? Character.toUpperCase(it.word.charAt(0)) + it.word.substring(1) : it.word;
                shown.add(new SwipeEngine.CandidateItem(w, it.score));
            }
            bar.setCandidateItems(maybeTashkeelItems(null, shown));
            return;
        }
        SwipeEngine engine = host.engine();
        if (engine == null) return;
        InputConnection ic = host.inputConnection();
        CharSequence ctx = ic != null ? ic.getTextBeforeCursor(48 + tapPrefix.length(), 0) : null;
        if (ctx != null && ctx.length() >= tapPrefix.length()) {
            engine.setContext(SwipeCommitHelper.contextSpec(ctx.subSequence(0, ctx.length() - tapPrefix.length())));
        }
        engine.updateTapPrefix(word);
        CharSequence before = ic != null ? ic.getTextBeforeCursor(48, 0) : null;
        dispatcher.buildItems(engine, false, (items, p) -> {
            if (bar != null) bar.setCandidateItems(maybeTashkeelItems(before, items));
        });
    }

    /** Letters, and the marks typed on them (Arabic harakat): part of the word being typed. */
    private static boolean isWordChar(char c) {
        return Character.isLetter(c) || Character.getType(c) == Character.NON_SPACING_MARK;
    }

    private static boolean isWordJoiner(char c) {
        return c == '\'' || c == '’' || c == '-';
    }

    private static String wordBeforeCursor(InputConnection ic) {
        return wordBeforeCursor(ic, false);
    }

    private static String wordBeforeCursor(InputConnection ic, boolean allowJoiners) {
        CharSequence t = ic.getTextBeforeCursor(48, 0);
        if (t == null) return "";
        int i = wordStartIn(t, t.length(), allowJoiners);
        return t.subSequence(i, t.length()).toString();
    }

    private static String wordAfterCursor(InputConnection ic) {
        return wordAfterCursor(ic, false);
    }

    private static String wordAfterCursor(InputConnection ic, boolean allowJoiners) {
        CharSequence t = ic.getTextAfterCursor(48, 0);
        if (t == null) return "";
        int i = wordEndIn(t, 0, allowJoiners);
        return t.subSequence(0, i).toString();
    }

    private static int wordStartIn(CharSequence t, int end, boolean allowJoiners) {
        int i = end;
        while (i > 0) {
            char c = t.charAt(i - 1);
            if (isWordChar(c)) {
                i--;
            } else if (allowJoiners && isWordJoiner(c) && i < end && i >= 2 && isWordChar(t.charAt(i - 2))) {
                i--;
            } else {
                break;
            }
        }
        return i;
    }

    private static int wordEndIn(CharSequence t, int start, boolean allowJoiners) {
        int i = start;
        int len = t.length();
        while (i < len) {
            char c = t.charAt(i);
            if (isWordChar(c)) {
                i++;
            } else if (allowJoiners && isWordJoiner(c) && i > start && i + 1 < len && isWordChar(t.charAt(i + 1))) {
                i++;
            } else {
                break;
            }
        }
        return i;
    }

    public void startEmojiSearch() {
        reset();
        emojiSearchMode = true;
        emojiSearchQuery.setLength(0);
        updateEmojiSearchBar();
    }

    public void stopEmojiSearch() {
        if (!emojiSearchMode) return;
        emojiSearchMode = false;
        emojiSearchQuery.setLength(0);
        if (bar != null) {
            bar.hideEmojiSearch();
            bar.setLivePreviewText(null);
            bar.setCandidateItems(null);
        }
    }

    private static final String[] POPULAR_EMOJIS = {
            "😂", "❤️", "😍", "🤣", "😊", "🙏", "😭", "😘", "👍", "🔥",
            "🎉", "😅", "🥺", "✨", "💀", "😁", "👏", "😎", "🤔", "🙄",
            "🥰", "🥳", "🤩", "😤", "😴", "🫶", "💯", "👀", "🙌", "😉",
            "😢", "😡", "🤗", "🤭", "🤫", "🫡", "🤝", "👌", "🤞", "🫶"
    };

    private List<String> defaultEmojiSearchList() {
        List<String> out = new ArrayList<>(40);
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        android.content.Context ctx = keyboard.getContext();
        if (ctx != null) {
            String recents = ctx.getSharedPreferences("gliss_emoji", android.content.Context.MODE_PRIVATE)
                    .getString("recents", "");
            if (!recents.isEmpty()) {
                for (String e : recents.split(" ")) {
                    if (!e.isEmpty() && seen.add(e)) {
                        out.add(e);
                        if (out.size() >= 40) return out;
                    }
                }
            }
        }
        for (String e : POPULAR_EMOJIS) {
            if (seen.add(e)) {
                out.add(e);
                if (out.size() >= 40) break;
            }
        }
        return out;
    }

    private void updateEmojiSearchBar() {
        if (bar == null) return;
        String q = emojiSearchQuery.toString();
        List<String> hits = q.isEmpty() ? defaultEmojiSearchList() : EmojiSearch.search(q, 40);
        bar.showEmojiSearch(q, hits, this::stopEmojiSearch);
    }

    /** Clears the word in progress (field changed, panel switched...). */
    public void reset() {
        stopDictation();
        emojiSearchMode = false;
        emojiSearchQuery.setLength(0);
        if (bar != null) {
            bar.hideEmojiSearch();
        }
        expandedShortcutActive = false;
        autoSpace = false;
        tapPrefix.setLength(0);
        cursorWord = "";
        keyboard.setNextValidCharMask(0);
        forgetSwipe();
        SwipeEngine engine = host.engine();
        if (engine != null) {
            engine.updateTapPrefix("");
        }
        if (bar != null) {
            bar.setLivePreviewText(null);
            bar.setCandidateItems(null);
        }
    }

    private void forgetSwipe() {
        finishPendingLog();
        swipeText = null;
        swipeWord = null;
        swipeEnd = -1;
    }

    private boolean hasSelection(InputConnection ic) {
        if (selStart >= 0 && selEnd > selStart) {
            return true;
        }
        CharSequence sel = ic.getSelectedText(0);
        return sel != null && sel.length() > 0;
    }

    // ------------------------------------------------------------------------------------------
    // Keys
    // ------------------------------------------------------------------------------------------

    @Override
    public void onKeyTap(int keyCode) {
        InputConnection ic = host.inputConnection();
        if (ic == null) {
            return;
        }
        if (emojiSearchMode) {
            switch (keyCode) {
                case QwertyLayoutModel.KEYCODE_BACKSPACE -> {
                    if (emojiSearchQuery.length() > 0) {
                        emojiSearchQuery.setLength(emojiSearchQuery.length() - 1);
                        updateEmojiSearchBar();
                    } else {
                        stopEmojiSearch();
                    }
                    return;
                }
                case QwertyLayoutModel.KEYCODE_ENTER, QwertyLayoutModel.KEYCODE_SPACE -> {
                    stopEmojiSearch();
                    return;
                }
                default -> {
                    if (keyCode > 0 && Character.isLetterOrDigit((char) keyCode)) {
                        emojiSearchQuery.append((char) keyCode);
                        updateEmojiSearchBar();
                        return;
                    }
                    stopEmojiSearch();
                }
            }
        }
        switch (keyCode) {
            case QwertyLayoutModel.KEYCODE_SHIFT -> handleShiftTap(ic);
            case QwertyLayoutModel.KEYCODE_SYMBOLS -> {
                reset();
                QwertyLayoutModel.Mode cur = keyboard.getLayoutMode();
                QwertyLayoutModel.Mode back = numpadMode ? QwertyLayoutModel.Mode.NUMPAD : prefs.getDefaultLayout();
                keyboard.setLayoutMode(cur == QwertyLayoutModel.Mode.SYMBOLS || cur == QwertyLayoutModel.Mode.SYMBOLS_ALT
                        ? back : QwertyLayoutModel.Mode.SYMBOLS);
            }
            case QwertyLayoutModel.KEYCODE_SYMBOLS_PAGE -> keyboard.setLayoutMode(
                    keyboard.getLayoutMode() == QwertyLayoutModel.Mode.SYMBOLS
                            ? QwertyLayoutModel.Mode.SYMBOLS_ALT : QwertyLayoutModel.Mode.SYMBOLS);
            case QwertyLayoutModel.KEYCODE_HAND_EXPAND -> {
                prefs.setHandMode(QwertyLayoutModel.HandMode.NORMAL);
                keyboard.setHandMode(QwertyLayoutModel.HandMode.NORMAL);
                if (bar != null && keyboard.getContext() != null) {
                    bar.flashMessage(keyboard.getContext().getString(R.string.hand_mode_normal));
                }
            }
            case QwertyLayoutModel.KEYCODE_HAND_FLIP -> {
                QwertyLayoutModel.HandMode next = prefs.getHandMode() == QwertyLayoutModel.HandMode.ONE_HAND_LEFT
                        ? QwertyLayoutModel.HandMode.ONE_HAND_RIGHT : QwertyLayoutModel.HandMode.ONE_HAND_LEFT;
                prefs.setHandMode(next);
                keyboard.setHandMode(next);
            }
            case QwertyLayoutModel.KEYCODE_GLISS -> {
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastGlissTapMs <= DOUBLE_GLISS_MS) {
                    lastGlissTapMs = 0L;
                    selectLastWord(ic);
                } else {
                    lastGlissTapMs = now;
                }
            }
            case QwertyLayoutModel.KEYCODE_BACKSPACE -> backspace(ic);
            case QwertyLayoutModel.KEYCODE_DELETE_WORD -> deleteWordBefore(ic);
            case QwertyLayoutModel.KEYCODE_ENTER -> {
                autoCorrectedText = null;
                finishTypedWord(ic);
                reset();
                if (enterAction != 0) {
                    if (!ic.performEditorAction(enterAction)) {
                        long now = android.os.SystemClock.uptimeMillis();
                        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
                        ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
                    }
                } else {
                    ic.commitText("\n", 1);
                }
                updateAutoShift();
            }
            case QwertyLayoutModel.KEYCODE_SPACE -> {
                pendingAddOnSpace = null;
                boolean corrected = finishTypedWord(ic);
                String addOffer = pendingAddOnSpace;
                pendingAddOnSpace = null;
                reset();
                long now = android.os.SystemClock.uptimeMillis();
                boolean doubleSpace = now - lastSpaceTap < DOUBLE_SPACE_MS;
                boolean insertedPeriod = false;
                if (!passwordMode && prefs.isDoubleSpacePeriod()
                        && doubleSpace && periodFromDoubleSpace(ic)) {
                    lastSpaceTap = 0;
                    insertedPeriod = true;
                } else {
                    ic.commitText(" ", 1);
                    lastSpaceTap = doubleSpace ? 0 : now;
                }
                if (corrected) autoCorrectedText = autoCorrectedTo + " ";
                updateAutoShift();
                if (doubleSpace || insertedPeriod) {
                    if (bar != null) bar.setCandidateItems(null);
                } else if (addOffer != null && bar != null && keyboard.getContext() != null) {
                    addWord = addOffer;
                    addLabel = keyboard.getContext().getString(R.string.add_word_chip, addOffer);
                    bar.setCandidateItems(java.util.Collections.singletonList(
                            new SwipeEngine.CandidateItem(addLabel, 1f)));
                } else {
                    showNextWords();
                }
            }
            default -> {
                char ch = (char) keyCode;
                autoCorrectedText = null;
                dropAutoSpace(ic, ch);
                spaceAfterSwipe(ic, ch);
                forgetSwipe();
                if (!isWordChar(ch) && ch != '\'' && ch != '’') {
                    finishTypedWord(ic);
                }
                editing++;
                try {
                    ic.commitText(String.valueOf(ch), 1);
                } finally {
                    editing--;
                }
                if (isWordChar(ch)) {
                    tapPrefix.append(ch);
                } else {
                    tapPrefix.setLength(0);
                }
                if (keyboard.isShifted() && !keyboard.isCapsLock()) {
                    keyboard.setShifted(false);
                }
                if (ch == '.' || ch == '!' || ch == '?') {
                    updateAutoShift();
                }
                refreshTapPredictions();
            }
        }
    }

    /**
     * Selects the last written word (or the word around the cursor) so the user can delete it
     * with Backspace or pick another swipe/completion candidate from the bar.
     */
    private void selectLastWord(InputConnection ic) {
        if (passwordMode) return;
        if (hasSelection(ic)) {
            CharSequence sel = ic.getSelectedText(0);
            if (sel != null && sel.length() > 0) {
                String word = sel.toString().trim();
                if (!word.isEmpty()) {
                    cursorWord = word;
                    showWordSuggestions(word);
                }
            }
            return;
        }
        int cursor = selStart;
        if (cursor < 0) {
            android.view.inputmethod.ExtractedText et = ic.getExtractedText(
                    new android.view.inputmethod.ExtractedTextRequest(), 0);
            if (et != null && et.selectionStart >= 0) {
                cursor = et.selectionStart;
            }
        }
        if (cursor <= 0) {
            CharSequence afterOnly = ic.getTextAfterCursor(48, 0);
            if (cursor < 0 || afterOnly == null || afterOnly.length() == 0) return;
        }
        CharSequence before = ic.getTextBeforeCursor(64, 0);
        CharSequence after = ic.getTextAfterCursor(48, 0);
        if (before == null) before = "";
        int endInBefore = before.length();
        boolean skippedTrailing = false;
        while (endInBefore > 0 && !isWordChar(before.charAt(endInBefore - 1))) {
            endInBefore--;
            skippedTrailing = true;
        }
        int afterLen = (!skippedTrailing && after != null) ? wordEndIn(after, 0, true) : 0;
        if (endInBefore == 0 && afterLen == 0) return;
        int startInBefore = wordStartIn(before, endInBefore, true);
        String word = before.subSequence(startInBefore, endInBefore).toString()
                + (afterLen > 0 ? after.subSequence(0, afterLen).toString() : "");
        if (word.isEmpty()) return;

        int wordStart = cursor - (before.length() - startInBefore);
        int wordEnd = cursor - (before.length() - endInBefore) + afterLen;
        if (wordStart < 0 || wordEnd <= wordStart) return;

        editing++;
        try {
            ic.setSelection(wordStart, wordEnd);
        } finally {
            editing--;
        }
        selStart = wordStart;
        selEnd = wordEnd;
        autoSpace = false;
        tapPrefix.setLength(0);
        cursorWord = word;
        forgetSwipe();
        showWordSuggestions(word);
    }

    /** Backspace held: the word before the cursor goes at once, with the spaces after it. */
    private void deleteWordBefore(InputConnection ic) {
        if (hasSelection(ic)) {
            CharSequence sel = ic.getSelectedText(0);
            String deleted = sel != null ? sel.toString() : "";
            ic.commitText("", 1);
            reset();
            offerRestoreDeleted(deleted);
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(64, 0);
        if (before == null || before.length() == 0) return;
        int i = before.length();
        while (i > 0 && Character.isWhitespace(before.charAt(i - 1))) i--;
        if (i > 0 && !Character.isLetterOrDigit(before.charAt(i - 1))) {
            i--;  // one punctuation mark at a time
        } else {
            while (i > 0 && (Character.isLetterOrDigit(before.charAt(i - 1)) || isWordChar(before.charAt(i - 1))
                    || before.charAt(i - 1) == '-')) i--;
            if (i > 0 && (before.charAt(i - 1) == '\'' ||before.charAt(i - 1) == '’')) i--;  // l', j'...
        }
        int n = before.length() - i;
        if (n <= 0) n = 1;
        String deleted = before.subSequence(before.length() - n, before.length()).toString();
        reset();
        editing++;
        try {
            ic.deleteSurroundingText(n, 0);
        } finally {
            editing--;
        }
        updateAutoShift();
        offerRestoreDeleted(deleted);
    }

    private void backspace(InputConnection ic) {
        if (undoAutoCorrection(ic)) {
            updateAutoShift();
            return;
        }
        if (hasSelection(ic)) {
            // Selection (Gliss+A, or the app's own "Select all"): erase all of it.
            CharSequence sel = ic.getSelectedText(0);
            String deleted = sel != null ? sel.toString() : "";
            ic.commitText("", 1);
            reset();
            offerRestoreDeleted(deleted);
        } else if (swipeText != null && prefs.isSwipeUndoBackspace() && swipeStillBeforeCursor(ic)) {
            // Right after a swipe: erase the word itself, keeping any automatic leading space so
            // the previous word stays separated if the user re-swipes or taps next.
            String word = swipeWord;
            String prev = swipePrev;
            boolean lead = swipeText.startsWith(" ");
            int deleteLen = lead ? swipeText.length() - 1 : swipeText.length();
            editing++;
            try {
                ic.deleteSurroundingText(deleteLen, 0);
            } finally {
                editing--;
            }
            history.unaccept(prev, word, UserHistory.KEPT_SWIPE);
            history.reject(word);
            if (pendingLog != null) {
                pendingLog.outcome = "erased";
                pendingLog.finalWord = "";
                if (erasedLogs.size() >= 4) emitLog(erasedLogs.remove(0));
                erasedLogs.add(pendingLog);
                pendingLog = null;
            }
            reset();
            autoSpace = lead;
        } else {
            forgetSwipe();
            editing++;
            try {
                deleteOneCharacter();
            } finally {
                editing--;
            }
            if (tapPrefix.length() > 0 && cursorWord.isEmpty()) {
                tapPrefix.setLength(tapPrefix.length() - 1);
                refreshTapPredictions();
            } else {
                // Erased a space or committed text: return to the idle toolbar instead of
                // re-populating suggestions for the previous word (double-tap Gliss recalls them).
                cursorWord = "";
                tapPrefix.setLength(0);
                autoSpace = false;
                SwipeEngine engine = host.engine();
                if (engine != null) engine.updateTapPrefix("");
                if (bar != null) bar.setCandidateItems(null);
            }
        }
        updateAutoShift();
    }

    private boolean swipeStillBeforeCursor(InputConnection ic) {
        if (swipeEnd >= 0 && selStart >= 0 && selStart != swipeEnd) {
            return false;
        }
        CharSequence before = ic.getTextBeforeCursor(swipeText.length(), 0);
        return before != null && before.toString().equals(swipeText);
    }

    /**
     * Deletes the selection, or one character before the cursor. Emoji are several UTF-16 units
     * (surrogates, variation selectors, ZWJ sequences): let the editor delete them as a whole.
     */
    public void deleteOneCharacter() {
        InputConnection ic = host.inputConnection();
        if (ic == null) return;
        forgetSwipe();
        if (hasSelection(ic)) {
            ic.commitText("", 1);
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(2, 0);
        char last = before != null && before.length() > 0 ? before.charAt(before.length() - 1) : 0;
        boolean complex = Character.isSurrogate(last) || last == '️' || last == '‍' || last == '⃣';
        if (complex) {
            long now = SystemClock.uptimeMillis();
            ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0));
            ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0));
        } else {
            ic.deleteSurroundingText(1, 0);
        }
    }

    /** Inserts text as is (emoji, space from the emoji panel...). */
    public void commitRaw(String text) {
        InputConnection ic = host.inputConnection();
        if (ic == null || text == null) return;
        forgetSwipe();
        tapPrefix.setLength(0);
        ic.commitText(text, 1);
    }

    /**
     * A letter or digit tapped right after a swiped word starts a new word: put the automatic
     * space first ("retour" + "a" gives "retour a", not "retoura"). Punctuation sticks to the word.
     */
    // ------------------------------------------------------------------------------------------
    // Dictation (microphone button): the words appear as they are spoken
    // ------------------------------------------------------------------------------------------

    private VoiceDictation dictation;
    private boolean dictLead;      // current sentence: space before it...
    private boolean dictCap;       // ...and capital letter
    private boolean dictStarted;   // current sentence has text in the field (composing)
    private String dictLang = "fr-FR";

    /** Microphone button: starts dictation, or stops it. */
    public void toggleDictation() {
        if (dictation != null && dictation.isActive()) {
            stopDictation();
            return;
        }
        android.content.Context ctx = keyboard.getContext();
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.onMicPermissionNeeded();
            return;
        }
        if (!VoiceDictation.isAvailable(ctx)) {
            host.onDictationUnavailable();
            return;
        }
        reset();
        if (dictation == null) {
            dictation = new VoiceDictation(ctx, new VoiceDictation.Callback() {
                @Override
                public void onPartial(String text) {
                    showDictated(text, false);
                }

                @Override
                public void onFinal(String text) {
                    showDictated(text, true);
                }

                @Override
                public void onListening(boolean listening) {
                    if (bar != null) {
                        bar.setMicActive(listening);
                        bar.setLivePreviewText(listening ? keyboard.getContext().getString(R.string.dict_listening) : null);
                    }
                }

                @Override
                public void onFailure(int error) {
                    if (error == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        if (bar != null) bar.flashMessage(keyboard.getContext().getString(R.string.dict_mic_denied));
                        host.onMicPermissionNeeded();
                        return;
                    }
                    if (bar == null) return;
                    String msg = switch (error) {
                        case android.speech.SpeechRecognizer.ERROR_NETWORK,
                             android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> keyboard.getContext().getString(R.string.dict_no_network);
                        case android.speech.SpeechRecognizer.ERROR_AUDIO -> keyboard.getContext().getString(R.string.dict_no_audio);
                        case android.speech.SpeechRecognizer.ERROR_NO_MATCH,
                             android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> keyboard.getContext().getString(R.string.dict_no_speech);
                        case android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> keyboard.getContext().getString(R.string.dict_busy);
                        default -> keyboard.getContext().getString(R.string.dict_unavailable);
                    };
                    bar.flashMessage(msg);
                }
            });
        }
        dictStarted = false;
        dictLang = prefs.speechTag();
        dictation.start(dictLang);
    }

    public void stopDictation() {
        if (dictation != null && dictation.isActive()) {
            dictation.stop();
        }
    }

    /** Keyboard closed for good: release the recognizer. */
    public void releaseDictation() {
        if (dictation != null) {
            dictation.destroy();
            dictation = null;
        }
        if (bar != null) bar.setMicActive(false);
    }

    private void showDictated(String text, boolean done) {
        InputConnection ic = host.inputConnection();
        if (ic == null) return;
        editing++;
        try {
            if (text == null || text.isEmpty()) {
                if (dictStarted) {
                    ic.setComposingText("", 1);
                    ic.finishComposingText();
                }
                dictStarted = false;
                return;
            }
            if (!dictStarted) {
                CharSequence before = ic.getTextBeforeCursor(48, 0);
                dictLead = SwipeCommitHelper.needsLeadingSpace(before, true);
                dictCap = SwipeCommitHelper.shouldAutoCapitalize(before, prefs.isAutoCap());
                dictStarted = true;
            }
            String t = SpokenPunctuation.apply(text.trim(), dictLang, done);
            if (t.isEmpty()) return;
            if (prefs.isArabicTashkeel() && keyboard.getContext() != null) {
                CharSequence prevBefore = ic.getTextBeforeCursor(48, 0);
                t = ArabicTashkeel.get(keyboard.getContext())
                        .diacritizeSentence(SwipeCommitHelper.contextWord(prevBefore), t);
            }
            if (dictCap) t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
            if (dictLead && !SpokenPunctuation.startsWithSign(t)) t = " " + t;
            if (done) {
                ic.commitText(t, 1);
                dictStarted = false;
            } else {
                ic.setComposingText(t, 1);
            }
        } finally {
            editing--;
        }
    }

    /** Text from Google's dictation dialog: typed at the cursor, a space apart from the previous word. */
    public void onVoiceText(String text) {
        InputConnection ic = host.inputConnection();
        if (ic == null || text == null || text.isEmpty()) {
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(48, 0);
        boolean glue = before == null || before.length() == 0 || Character.isWhitespace(before.charAt(before.length() - 1));
        if (prefs.isArabicTashkeel() && keyboard.getContext() != null) {
            text = ArabicTashkeel.get(keyboard.getContext())
                    .diacritizeSentence(SwipeCommitHelper.contextWord(before), text);
        }
        reset();
        editing++;
        try {
            ic.commitText(glue ? text : " " + text, 1);
        } finally {
            editing--;
        }
    }

    private void dropAutoSpace(InputConnection ic, char ch) {
        boolean french = prefs.getLanguageMode() == KeyboardPreferences.LanguageMode.FR;
        boolean isHighFrench = french && "?!:;»".indexOf(ch) >= 0;
        boolean shouldDrop = isHighFrench
                ? false
                : ".,!?;:)…\u060C\u061F\u061B»”".indexOf(ch) >= 0;
        if (!shouldDrop && ch == '"' && autoSpace) {
            CharSequence ctx = ic.getTextBeforeCursor(48, 0);
            if (ctx != null) {
                int quotes = 0;
                for (int i = 0; i < ctx.length(); i++) {
                    if (ctx.charAt(i) == '"') quotes++;
                }
                shouldDrop = (quotes % 2) == 1;
            }
        }
        if (autoSpace && shouldDrop) {
            CharSequence before = ic.getTextBeforeCursor(1, 0);
            if (before != null && before.length() == 1 && before.charAt(0) == ' ') {
                editing++;
                try {
                    ic.deleteSurroundingText(1, 0);
                } finally {
                    editing--;
                }
            }
        } else if (!autoSpace && (ch == ',' || ch == '.' || ch == ')')) {
            CharSequence before = ic.getTextBeforeCursor(2, 0);
            if (before != null && before.length() == 2
                    && Character.isLetter(before.charAt(0)) && before.charAt(1) == ' ') {
                editing++;
                try {
                    ic.deleteSurroundingText(1, 0);
                } finally {
                    editing--;
                }
            }
        } else if (isHighFrench && !autoSpace && (ch == '?' || ch == '!' || ch == ':' || ch == ';')) {
            CharSequence before = ic.getTextBeforeCursor(1, 0);
            if (before != null && before.length() == 1 && Character.isLetter(before.charAt(0))) {
                editing++;
                try {
                    ic.commitText(" ", 1);
                } finally {
                    editing--;
                }
            }
        }
        autoSpace = false;
    }

    private static final long DOUBLE_SPACE_MS = 1000;
    private static final long DOUBLE_GLISS_MS = 450;
    private long lastSpaceTap;
    private long lastGlissTapMs;

    /**
     * Second space in a row right after a word ("mot ␣␣"): the first space becomes ". ", as on
     * Swype and Gboard. False when the text does not end with a word and one space.
     */
    private boolean periodFromDoubleSpace(InputConnection ic) {
        CharSequence ctx = ic.getTextBeforeCursor(80, 0);
        if (ctx == null || ctx.length() < 2 || ctx.charAt(ctx.length() - 1) != ' ') return false;
        char c = ctx.charAt(ctx.length() - 2);
        if (!Character.isLetterOrDigit(c) && c != ')' && c != '"' && c != '»') return false;
        String closing = ". ";
        int openChev = 0, closeChev = 0, straightQuotes = 0, openCurly = 0, closeCurly = 0;
        int openExcl = 0, openQuest = 0;
        boolean spaceAfterOpenChev = false;
        for (int i = ctx.length() - 2; i >= 0; i--) {
            char ch = ctx.charAt(i);
            if (ch == '\n' || ch == '\r' || ch == '.' || ch == '!' || ch == '?') break;
            if (ch == '«') {
                openChev++;
                if (openChev > closeChev && i + 1 < ctx.length() && ctx.charAt(i + 1) == ' ') {
                    spaceAfterOpenChev = true;
                }
            } else if (ch == '»') {
                closeChev++;
            } else if (ch == '"') {
                straightQuotes++;
            } else if (ch == '“') {
                openCurly++;
            } else if (ch == '”') {
                closeCurly++;
            } else if (ch == '¡') {
                openExcl++;
            } else if (ch == '¿') {
                openQuest++;
            }
        }
        if (openChev > closeChev) {
            closing = spaceAfterOpenChev ? " » " : "» ";
        } else if ((straightQuotes % 2) == 1) {
            closing = "\" ";
        } else if (openCurly > closeCurly) {
            closing = "” ";
        } else if (openQuest > 0) {
            closing = "? ";
        } else if (openExcl > 0) {
            closing = "! ";
        }
        editing++;
        try {
            ic.beginBatchEdit();
            ic.deleteSurroundingText(1, 0);
            ic.commitText(closing, 1);
            ic.endBatchEdit();
        } finally {
            editing--;
        }
        return true;
    }

    private void spaceAfterSwipe(InputConnection ic, char ch) {
        if (swipeText != null && Character.isLetterOrDigit(ch) && prefs.isAutoSpace() && swipeStillBeforeCursor(ic)) {
            editing++;
            try {
                ic.commitText(" ", 1);
            } finally {
                editing--;
            }
        }
    }

    /**
     * A word typed key by key ends (space, Enter, punctuation, a swipe): if it is only missing its
     * accents ("deja", "ca", "tres", "prefere"), write the dictionary's accented form; then learn it.
     */
    private static final java.util.regex.Pattern ENGLISH_I =
            java.util.regex.Pattern.compile("(?:^|[^\\p{L}'’])(i)(?:['’](?:m|ll|ve|d))?$");

    /** English "i", "i'm", "i'll"... typed key by key: the pronoun is always "I". */
    private void capitalizeEnglishI(InputConnection ic) {
        if (tapPrefix.length() == 0 || !java.util.Arrays.asList(prefs.getLanguageMode().dictionaries).contains(KeyboardPreferences.Dictionary.EN)) {
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(8, 0);
        if (before == null) return;
        java.util.regex.Matcher m = ENGLISH_I.matcher(before);
        if (!m.find()) return;
        int back = before.length() - m.start(1);
        editing++;
        try {
            ic.beginBatchEdit();
            ic.deleteSurroundingText(back, 0);
            ic.commitText("I" + before.subSequence(m.start(1) + 1, before.length()), 1);
            ic.endBatchEdit();
        } finally {
            editing--;
        }
    }

    private boolean finishTypedWord(InputConnection ic) {
        if (passwordMode) {
            return false;
        }
        boolean autoCorrected = false;
        if (tapPrefix.length() >= 2 && cursorWord.isEmpty()) {
            String typed = tapPrefix.toString();
            SwipeEngine engine = host.engine();
            String fixed = engine != null ? engine.accentedForm(typed) : null;
            if ((fixed == null || fixed.equals(typed)) && prefs.isArabicTashkeel() && isPlainWord(typed)) {
                CharSequence beforeCtx = ic.getTextBeforeCursor(48 + typed.length(), 0);
                CharSequence prevSeq = beforeCtx != null && beforeCtx.length() >= typed.length()
                        ? beforeCtx.subSequence(0, beforeCtx.length() - typed.length()) : "";
                String voc = maybeTashkeel(prevSeq, typed);
                if (!voc.equals(typed)) fixed = voc;
            }
            if ((fixed == null || fixed.equals(typed)) && engine != null && prefs.isAutoCorrect()
                    && typed.length() >= 4 && isPlainWord(typed) && !typed.equalsIgnoreCase(keepAsTyped)
                    && !engine.isKnownWord(typed)) {
                CharSequence ctx = ic.getTextBeforeCursor(48 + typed.length(), 0);
                String prev = ctx != null && ctx.length() >= typed.length()
                        ? SwipeCommitHelper.contextWord(ctx.subSequence(0, ctx.length() - typed.length())) : "";
                String meant = engine.autoCorrect(typed, prev);
                if (meant != null && !fold(meant).equals(fold(typed))) {
                    fixed = meant;
                    autoCorrected = true;
                }
            }
            CharSequence before = ic.getTextBeforeCursor(typed.length(), 0);
            if (fixed != null && !fixed.equals(typed) && before != null && before.toString().equals(typed)
                    && (autoCorrected || fold(fixed).equals(fold(typed)))) {
                String cased = Character.isUpperCase(typed.charAt(0))
                        ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
                if (autoCorrected) {
                    autoCorrectedFrom = typed;
                    autoCorrectedTo = cased;
                }
                editing++;
                try {
                    ic.deleteSurroundingText(typed.length(), 0);
                    ic.commitText(cased, 1);
                } finally {
                    editing--;
                }
                tapPrefix.setLength(0);
                tapPrefix.append(cased);
            } else {
                autoCorrected = false;
                if (engine != null && isPlainWord(typed) && !engine.isKnownWord(typed)) {
                    pendingAddOnSpace = typed;
                }
            }
        }
        keepAsTyped = null;
        capitalizeEnglishI(ic);
        learnTypedWord(ic);
        return autoCorrected;
    }

    // Auto-correction just made at the space bar: Backspace puts the typed letters back.
    private String autoCorrectedFrom;   // "znsemble"
    private String autoCorrectedTo;     // "ensemble"
    private String autoCorrectedText;   // "ensemble " when Backspace may still undo it
    private String keepAsTyped;         // put back by the user: not corrected again at the next space

    /** Backspace right after an auto-correction: the word as it was typed, without the space. */
    private boolean undoAutoCorrection(InputConnection ic) {
        String text = autoCorrectedText;
        autoCorrectedText = null;
        if (text == null || hasSelection(ic)) return false;
        CharSequence before = ic.getTextBeforeCursor(text.length(), 0);
        if (before == null || !before.toString().equals(text)) return false;
        String original = autoCorrectedFrom;
        editing++;
        try {
            ic.beginBatchEdit();
            ic.deleteSurroundingText(text.length(), 0);
            ic.commitText(original, 1);
            ic.endBatchEdit();
        } finally {
            editing--;
        }
        forgetSwipe();
        cursorWord = "";
        tapPrefix.setLength(0);
        tapPrefix.append(original);
        keepAsTyped = original;
        refreshTapPredictions();
        return true;
    }

    /** Letters without accents, lower case: "Déjà" → "deja". */
    static String fold(String s) {
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) sb.append(c);
        }
        return sb.toString().replace("œ", "oe").replace("æ", "ae");
    }

    /** A word typed key by key and then ended (space, punctuation): learn it. */
    private void learnTypedWord(InputConnection ic) {
        if (isPrivateSession() || tapPrefix.length() < 2) return;
        String word = tapPrefix.toString();
        CharSequence before = ic.getTextBeforeCursor(48 + word.length(), 0);
        String[] pair = {"", ""};
        if (before != null && before.length() >= word.length()) {
            pair = SwipeCommitHelper.contextPair(before.subSequence(0, before.length() - word.length()));
        }
        String prev = pair[1];
        history.accept(pair[0], prev, word, UserHistory.TYPED);
        resolveErasedLogs(prev, word);  // erased a swipe, then typed the word by hand
    }

    // ------------------------------------------------------------------------------------------
    // Gesture journal
    // ------------------------------------------------------------------------------------------

    /** Tags the journal lines this controller writes ("ime" or "preview"). */
    public void setLogSource(String source) {
        logSource = source;
    }

    /** Writes the pending journal lines now (the screen is going away). */
    public void flushLog() {
        finishPendingLog();
        flushErasedLogs();
    }

    private void startLog(SwipeEngine engine, List<SwipeEngine.CandidateItem> items, String context) {
        finishPendingLog();
        // Captured even with the journal off: the memory of traces learns from it (emitLog).
        float[][] g = engine.lastGesture();
        float[] layout = engine.layoutSnapshot();
        if (g == null || layout == null) return;
        GestureLog.Record r = new GestureLog.Record();
        r.ts = System.currentTimeMillis();
        r.lang = engine.languageTag();
        r.source = logSource;
        r.context = context;
        r.autoWord = items.get(0).word;
        r.finalWord = r.autoWord;
        r.candidates = new String[items.size()];
        for (int i = 0; i < items.size(); i++) r.candidates[i] = items.get(i).word;
        r.layout = layout;
        r.xs = g[0];
        r.ys = g[1];
        pendingLog = r;
    }

    /** A gesture's fate is known: learned from, and written to the journal if it is on. */
    private void emitLog(GestureLog.Record r) {
        if (r == null || isPrivateSession()) return;
        boolean known = "kept".equals(r.outcome) || "picked".equals(r.outcome) || "retry".equals(r.outcome);
        SwipeEngine engine = host.engine();
        if (known && engine != null && r.finalWord != null && !r.finalWord.isEmpty()) {
            engine.learnTrace(r.layout, r.xs, r.ys, r.finalWord, !r.finalWord.equalsIgnoreCase(r.autoWord));
        }
        if (prefs.isGestureLog()) gestureLog.append(r);
    }

    /** The last swipe's word stands (kept, or replaced by a picked suggestion): write it. */
    private void finishPendingLog() {
        GestureLog.Record r = pendingLog;
        if (r == null) return;
        pendingLog = null;
        resolveErasedLogs(r.context, r.finalWord);
        emitLog(r);
    }

    private void resolveErasedLogs(String context, String word) {
        if (erasedLogs.isEmpty()) return;
        for (GestureLog.Record e : erasedLogs) {
            if (e.context.equals(context)) {
                e.outcome = "retry";
                e.finalWord = word;
            }
            emitLog(e);
        }
        erasedLogs.clear();
    }

    private void flushErasedLogs() {
        for (GestureLog.Record e : erasedLogs) emitLog(e);
        erasedLogs.clear();
    }

    @Override
    public void onCommitText(CharSequence text) {
        InputConnection ic = host.inputConnection();
        if (ic == null || text == null) {
            return;
        }
        if (text.length() > 0) dropAutoSpace(ic, text.charAt(0));
        if (text.length() == 1) spaceAfterSwipe(ic, text.charAt(0));
        forgetSwipe();
        editing++;
        try {
            ic.commitText(text, 1);
        } finally {
            editing--;
        }
        if (text.length() == 1 && isWordChar(text.charAt(0))) {
            tapPrefix.append(text);
            refreshTapPredictions();
        } else {
            reset();
        }
        if (keyboard.isShifted() && !keyboard.isCapsLock()) {
            keyboard.setShifted(false);
        }
    }

    @Override
    public void onCursorMove(int delta) {
        InputConnection ic = host.inputConnection();
        if (ic == null || delta == 0) {
            return;
        }
        reset();
        int steps = Math.min(20, Math.abs(delta));
        // Move the selection directly: arrow key events are ignored by some fields (and by the
        // test field of the settings app, which is not focused while its docked keyboard is used).
        if (selStart >= 0 && selStart == selEnd) {
            int target;
            if (delta < 0) {
                target = Math.max(0, selStart - steps);
            } else {
                CharSequence after = ic.getTextAfterCursor(steps, 0);
                target = selStart + (after != null ? after.length() : 0);
            }
            if (target != selStart) {
                ic.setSelection(target, target);
                selStart = selEnd = target;  // the editor confirms later; the next step starts here
            }
            return;
        }
        int keyCode = delta > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        for (int i = 0; i < steps; i++) {
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        }
    }

    // ------------------------------------------------------------------------------------------
    // Shortcuts (Gliss key + letter)
    // ------------------------------------------------------------------------------------------

    @Override
    public void onShortcutPreview(String previewLabel) {
        if (bar != null) bar.setLivePreviewText(previewLabel);
    }

    @Override
    public void onShortcutGesture(CandidatesBarView.ShortcutAction action) {
        onShortcutAction(action);
    }

    @Override
    public void onShortcutAction(CandidatesBarView.ShortcutAction action) {
        InputConnection ic = host.inputConnection();
        if (ic == null || action == null) {
            return;
        }
        switch (action) {
            case SELECT_ALL -> {
                ic.performContextMenuAction(android.R.id.selectAll);
                reset();
            }
            case COPY -> ic.performContextMenuAction(android.R.id.copy);
            case CUT -> {
                ic.performContextMenuAction(android.R.id.cut);
                reset();
            }
            case PASTE -> {
                ic.performContextMenuAction(android.R.id.paste);
                reset();
            }
            case EDIT -> {
                reset();
                host.onEditRequested();
            }
            case CLIPBOARD -> {
                reset();
                host.onClipboardRequested();
            }
            case HAND_MODE -> {
                QwertyLayoutModel.HandMode cur = prefs.getHandMode();
                boolean wide = keyboard.getWidth() > keyboard.getHeight() * 1.4f;
                QwertyLayoutModel.HandMode next = switch (cur) {
                    case NORMAL -> wide ? QwertyLayoutModel.HandMode.SPLIT : QwertyLayoutModel.HandMode.ONE_HAND_RIGHT;
                    case SPLIT -> QwertyLayoutModel.HandMode.ONE_HAND_RIGHT;
                    case ONE_HAND_RIGHT -> QwertyLayoutModel.HandMode.ONE_HAND_LEFT;
                    case ONE_HAND_LEFT -> QwertyLayoutModel.HandMode.NORMAL;
                    case FLOATING -> QwertyLayoutModel.HandMode.NORMAL;
                };
                applyHandMode(next);
            }
            case UNDO -> {
                if (!ic.performContextMenuAction(android.R.id.undo)) {
                    long now = SystemClock.uptimeMillis();
                    ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z, 0, KeyEvent.META_CTRL_ON));
                    ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_Z, 0, KeyEvent.META_CTRL_ON));
                }
                reset();
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Gestures
    // ------------------------------------------------------------------------------------------

    @Override
    public void onGesturePreviewTick() {
        if (passwordMode) return;
        SwipeEngine engine = host.engine();
        if (engine == null || bar == null) {
            return;
        }
        final boolean wasShifted = keyboard.isShifted();
        final boolean wasCaps = keyboard.isCapsLock();
        if (!contextFreshForGesture) {
            refreshContext();
            contextFreshForGesture = true;
        }
        dispatcher.buildLivePreview(engine, word -> {
            InputConnection ic = host.inputConnection();
            CharSequence before = ic != null ? ic.getTextBeforeCursor(16, 0) : null;
            bar.setLivePreviewText(SwipeCommitHelper.applyCasing(word, wasShifted, wasCaps, prefs.isAutoCap(), before));
        });
    }

    @Override
    public void onGestureFinished(boolean isTrace) {
        if (passwordMode) return;
        SwipeEngine engine = host.engine();
        if (!isTrace || engine == null) {
            return;
        }
        final boolean wasShifted = keyboard.isShifted();
        final boolean wasCaps = keyboard.isCapsLock();
        if (!contextFreshForGesture) {
            refreshContext();
        }
        contextFreshForGesture = false;
        dispatcher.buildItems(engine, true, (items, p) -> {
            if (emojiSearchMode) {
                if (items != null && !items.isEmpty()) {
                    emojiSearchQuery.setLength(0);
                    emojiSearchQuery.append(items.get(0).word);
                    updateEmojiSearchBar();
                }
                return;
            }
            List<SwipeEngine.CandidateItem> displayItems = decorateWithShortcutsAndEmoji(
                    items, items != null && !items.isEmpty() ? items.get(0).word : null);
            if (bar != null) {
                bar.setLivePreviewText(null);
                bar.setCandidateItems(displayItems);
            }
            if (items == null || items.isEmpty()) {
                return;
            }
            InputConnection ic = host.inputConnection();
            if (ic == null) {
                return;
            }
            // A word typed by taps just before the swipe ends here.
            autoCorrectedText = null;
            finishTypedWord(ic);
            tapPrefix.setLength(0);
            cursorWord = "";
            CharSequence before = ic.getTextBeforeCursor(48, 0);
            String formatted = SwipeCommitHelper.applyCasing(items.get(0).word, wasShifted, wasCaps, prefs.isAutoCap(), before);
            formatted = maybeTashkeel(before, formatted);
            boolean leadSpace = SwipeCommitHelper.needsLeadingSpace(before, prefs.isAutoSpace());
            String toCommit = leadSpace ? (" " + formatted) : formatted;
            int cursorBefore = selStart >= 0 && selStart == selEnd ? selStart : -1;

            editing++;
            try {
                ic.beginBatchEdit();
                ic.commitText(toCommit, 1);
                ic.endBatchEdit();
            } finally {
                editing--;
            }

            swipeText = toCommit;
            swipeWord = items.get(0).word;
            recentSwipes.put(formatted.toLowerCase(Locale.ROOT), new ArrayList<>(items));
            String[] swipePair = SwipeCommitHelper.contextPair(before);
            swipePrev = swipePair[1];
            startLog(engine, items, swipePrev);
            swipeEnd = cursorBefore >= 0 ? cursorBefore + toCommit.length() : -1;
            if (!isPrivateSession()) {
                history.accept(swipePair[0], swipePrev, swipeWord, UserHistory.KEPT_SWIPE);
            }

            if (wasShifted && !wasCaps) {
                keyboard.setShifted(false);
            }
        });
    }

    // ------------------------------------------------------------------------------------------
    // Suggestions bar
    // ------------------------------------------------------------------------------------------

    @Override
    public void onCandidateSelected(int index, String word) {
        InputConnection ic = host.inputConnection();
        if (ic == null || word == null) {
            return;
        }
        if (emojiSearchMode) {
            ic.commitText(word, 1);
            return;
        }
        if (pendingClipLabel != null && word.equals(pendingClipLabel) && pendingClipFullText != null) {
            String clipText = pendingClipFullText;
            android.content.Context ctx = keyboard.getContext();
            if (ctx != null) {
                ClipboardStore.get(ctx).consumePendingClip(clipText);
            }
            pendingClipLabel = null;
            pendingClipFullText = null;
            editing++;
            try {
                ic.commitText(clipText, 1);
            } finally {
                editing--;
            }
            reset();
            updateAutoShift();
            return;
        }
        if (isSingleEmojiCandidate(word)) {
            editing++;
            try {
                CharSequence before = ic.getTextBeforeCursor(1, 0);
                boolean lead = before != null && before.length() > 0 && !Character.isWhitespace(before.charAt(0));
                ic.commitText((lead ? " " : "") + word + " ", 1);
            } finally {
                editing--;
            }
            reset();
            autoSpace = true;
            return;
        }
        if (addLabel != null && word.equals(addLabel)) {
            addPickedWord();
            return;
        }
        if (pendingDeleteLabel != null && word.equals(pendingDeleteLabel) && pendingDeleteWord != null) {
            String target = pendingDeleteWord;
            pendingDeleteWord = null;
            pendingDeleteLabel = null;
            showDeleteConfirmDialog(target);
            return;
        }
        if (restoreLabel != null && word.equals(restoreLabel) && lastDeletedText != null) {
            String restore = lastDeletedText;
            lastDeletedText = null;
            restoreLabel = null;
            editing++;
            try {
                ic.commitText(restore, 1);
            } finally {
                editing--;
            }
            reset();
            updateAutoShift();
            return;
        }
        if (symbolShortcutTrigger != null && symbolShortcutExpansion != null
                && word.equals(symbolShortcutExpansion)) {
            String trig = symbolShortcutTrigger;
            String exp = symbolShortcutExpansion;
            symbolShortcutTrigger = null;
            symbolShortcutExpansion = null;
            editing++;
            try {
                ic.beginBatchEdit();
                ic.deleteSurroundingText(trig.length(), 0);
                ic.commitText(exp + " ", 1);
            } finally {
                ic.endBatchEdit();
                editing--;
            }
            reset();
            autoSpace = true;
            updateAutoShift();
            return;
        }
        lastDeletedText = null;
        restoreLabel = null;
        symbolShortcutTrigger = null;
        symbolShortcutExpansion = null;
        addWord = null;
        addLabel = null;
        pendingDeleteWord = null;
        pendingDeleteLabel = null;
        String offered = offerWord;
        offerWord = null;
        boolean offerAdd = false;
        boolean showNext = false;
        editing++;
        ic.beginBatchEdit();
        try {
            if (swipeText != null && swipeStillBeforeCursor(ic)) {
                // Replace the swiped word by the picked one; the user corrected us: learn it.
                final String oldWord = swipeWord;
                final String prev = swipePrev;
                boolean lead = swipeText.startsWith(" ");
                int wordLen = swipeText.length() - (lead ? 1 : 0);
                ic.deleteSurroundingText(wordLen, 0);
                CharSequence before = ic.getTextBeforeCursor(24, 0);
                String cased = SwipeCommitHelper.applyCasing(word, false, keyboard.isCapsLock(), prefs.isAutoCap(), before);
                ic.commitText(cased, 1);
                if (!word.equalsIgnoreCase(oldWord)) {
                    history.unaccept(prev, oldWord, UserHistory.KEPT_SWIPE);
                    history.reject(oldWord);
                    history.accept(prev, word, UserHistory.PICKED);
                }
                swipePrev = prev;
                if (pendingLog != null) {
                    pendingLog.finalWord = word;
                    pendingLog.outcome = word.equalsIgnoreCase(pendingLog.autoWord) ? "kept" : "picked";
                }
                List<SwipeEngine.CandidateItem> alts = oldWord != null
                        ? recentSwipes.get(oldWord.toLowerCase(Locale.ROOT)) : null;
                if (alts != null) {
                    recentSwipes.put(word.toLowerCase(Locale.ROOT), alts);  // same choices if we come back
                }
                if (prefs.isAutoSpace()) {
                    // Space right away, ready for the next word (the next swipe adds no other one;
                    // punctuation typed next takes its place). Back on the word: its alternatives.
                    ic.commitText(" ", 1);
                    forgetSwipe();
                    showNext = true;
                    autoSpace = true;
                } else {
                    swipeText = (lead ? " " : "") + cased;
                    swipeWord = word;
                    if (swipeEnd >= 0) swipeEnd = swipeEnd - wordLen + cased.length();
                }
            } else if (tapPrefix.length() > 0 || !cursorWord.isEmpty()) {
                // The word being typed, or an earlier word the cursor was put on (or selected via Gliss):
                // replace all of it, whatever was typed since.
                String old;
                if (hasSelection(ic)) {
                    CharSequence sel = ic.getSelectedText(0);
                    old = sel != null && sel.length() > 0 ? sel.toString() : cursorWord;
                } else {
                    boolean joiners = cursorWord.indexOf('\'') >= 0
                            || cursorWord.indexOf('’') >= 0
                            || cursorWord.indexOf('-') >= 0;
                    String beforePart = wordBeforeCursor(ic, joiners);
                    String afterPart = wordAfterCursor(ic, joiners);
                    old = beforePart + afterPart;
                    ic.deleteSurroundingText(beforePart.length(), afterPart.length());
                }
                List<SwipeEngine.CandidateItem> alts = !old.isEmpty()
                        ? recentSwipes.get(old.toLowerCase(Locale.ROOT)) : null;
                if (alts != null) {
                    recentSwipes.put(word.toLowerCase(Locale.ROOT), alts);
                }
                String cased = !old.isEmpty() && Character.isUpperCase(old.charAt(0))
                        ? Character.toUpperCase(word.charAt(0)) + word.substring(1) : word;
                CharSequence before = ic.getTextBeforeCursor(48, 0);
                String prev = SwipeCommitHelper.contextWord(before);
                if (!isPrivateSession()) {
                    if (!cursorWord.isEmpty() && !old.isEmpty() && !word.equalsIgnoreCase(old)) {
                        history.reject(old.toLowerCase(Locale.ROOT));  // an earlier word, corrected
                    }
                    history.accept(prev, word, UserHistory.PICKED);
                }
                CharSequence after = ic.getTextAfterCursor(1, 0);
                boolean spaceFollows = after != null && after.length() > 0 && Character.isWhitespace(after.charAt(0));
                ic.commitText(spaceFollows ? cased : cased + " ", 1);
                boolean added = !spaceFollows;
                if (spaceFollows) {
                    // Leave the cursor after the existing space, ready for the next word.
                    long now = SystemClock.uptimeMillis();
                    ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 0));
                    ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 0));
                }
                tapPrefix.setLength(0);
                cursorWord = "";
                forgetSwipe();
                showNext = true;
                autoSpace = added;
                offerAdd = word.equals(offered);
            } else {
                // Next-word (or multi-word phrase) suggestion.
                CharSequence before = ic.getTextBeforeCursor(48, 0);
                String cased = SwipeCommitHelper.applyCasing(word, false, keyboard.isCapsLock(), prefs.isAutoCap(), before);
                boolean lead = SwipeCommitHelper.needsLeadingSpace(before, true);
                String[] pair = SwipeCommitHelper.contextPair(before);
                String p2 = pair[0], p1 = pair[1];
                if (!isPrivateSession()) {
                    if (word.indexOf(' ') >= 0) {
                        for (String part : word.split(" ")) {
                            if (!part.isEmpty()) {
                                history.accept(p2, p1, part, UserHistory.PICKED);
                                p2 = p1.isEmpty() ? "<s>" : p1;
                                p1 = part.toLowerCase(Locale.ROOT);
                            }
                        }
                    } else {
                        history.accept(p2, p1, word, UserHistory.PICKED);
                    }
                }
                ic.commitText((lead ? " " : "") + cased + " ", 1);
                forgetSwipe();
                showNext = true;
                autoSpace = true;
            }
        } finally {
            ic.endBatchEdit();
            editing--;
        }

        SwipeEngine engine = host.engine();
        if (engine != null) {
            engine.onCandidateAccepted(index, word);
        }
        if (offerAdd && bar != null) {
            updateAutoShift();
            addWord = word;
            addLabel = keyboard.getContext().getString(R.string.add_word_chip, word);
            List<SwipeEngine.CandidateItem> offer = new ArrayList<>();
            offer.add(new SwipeEngine.CandidateItem(addLabel, 1f));
            bar.setCandidateItems(offer);
        } else if (showNext) {
            updateAutoShift();
            showNextWords();
        }
    }

    /** Tells the engine which word precedes the cursor (bigram context). */
    public void refreshContext() {
        SwipeEngine engine = host.engine();
        InputConnection ic = host.inputConnection();
        if (engine == null || ic == null) return;
        engine.setContext(SwipeCommitHelper.contextSpec(ic.getTextBeforeCursor(48, 0)));
    }

    private SwipeEngine.CandidateItem buildClipboardCandidate() {
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null || passwordMode) {
            pendingClipLabel = null;
            pendingClipFullText = null;
            return null;
        }
        String clip = ClipboardStore.get(ctx).getPendingClip();
        if (clip == null || clip.trim().isEmpty()) {
            pendingClipLabel = null;
            pendingClipFullText = null;
            return null;
        }
        String flat = clip.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (flat.isEmpty()) {
            pendingClipLabel = null;
            pendingClipFullText = null;
            return null;
        }
        final int maxPreview = 16;
        String preview = flat.length() > maxPreview ? flat.substring(0, maxPreview) + "…" : flat;
        String label = "Coller \"" + preview + "\"";
        pendingClipLabel = label;
        pendingClipFullText = clip;
        return new SwipeEngine.CandidateItem(label, 0.5f);
    }

    /** Suggestions for the next word, shown when nothing is being typed (after a space). */
    public void showNextWords() {
        if (passwordMode) return;
        SwipeEngine engine = host.engine();
        if (engine == null || bar == null) return;
        InputConnection curIc = host.inputConnection();
        CharSequence curBefore = curIc != null ? curIc.getTextBeforeCursor(24, 0) : null;
        if (isIdleContext(curBefore)) {
            bar.setCandidateItems(null);
            return;
        }
        refreshContext();
        dispatcher.buildNextWords(engine, 5, (items, p) -> {
            if (tapPrefix.length() > 0 || swipeText != null) return;
            InputConnection ic = host.inputConnection();
            CharSequence before = ic != null ? ic.getTextBeforeCursor(24, 0) : null;
            if (isIdleContext(before)) {
                bar.setCandidateItems(null);
                return;
            }
            boolean capitalize = SwipeCommitHelper.shouldAutoCapitalize(before, prefs.isAutoCap());
            List<SwipeEngine.CandidateItem> shown = new ArrayList<>();
            for (SwipeEngine.CandidateItem it : items) {
                String w = capitalize && !it.word.isEmpty()
                        ? Character.toUpperCase(it.word.charAt(0)) + it.word.substring(1) : it.word;
                shown.add(new SwipeEngine.CandidateItem(w, it.score));
            }
            shown = maybeTashkeelItems(before, shown);
            bar.setCandidateItems(shown);
        });
    }

    private static boolean isIdleContext(CharSequence before) {
        if (SwipeCommitHelper.endsWithSentencePunctuation(before)) return true;
        return before != null && before.toString().endsWith("  ");
    }

    private void refreshTapPredictions() {
        if (passwordMode) {
            if (bar != null) bar.setCandidateItems(null);
            return;
        }
        SwipeEngine engine = host.engine();
        if (engine == null) {
            return;
        }
        String prefix = tapPrefix.toString();
        engine.updateTapPrefix(prefix);
        InputConnection ic = host.inputConnection();
        CharSequence before = ic != null ? ic.getTextBeforeCursor(48 + prefix.length(), 0) : null;
        if (before != null && before.length() >= prefix.length()) {
            engine.setContext(SwipeCommitHelper.contextSpec(before.subSequence(0, before.length() - prefix.length())));
        }
        if (prefix.isEmpty()) {
            keyboard.setNextValidCharMask(0);
            symbolShortcutTrigger = null;
            symbolShortcutExpansion = null;
            String token = trailingTokenBeforeCursor(before);
            if (token != null && !token.isEmpty() && keyboard.getContext() != null) {
                String exp = TextShortcutsStore.get(keyboard.getContext()).findExpansion(token);
                if (exp != null) {
                    symbolShortcutTrigger = token;
                    symbolShortcutExpansion = exp;
                    if (bar != null) {
                        bar.setCandidateItems(java.util.Collections.singletonList(
                                new SwipeEngine.CandidateItem(exp, 2.0f)));
                    }
                    return;
                }
            }
            if (bar != null) bar.setCandidateItems(null);
            return;
        }
        keyboard.setNextValidCharMask(prefix.length() >= 2 && !emojiSearchMode ? engine.nextCharMask(prefix) : 0);
        dispatcher.buildItems(engine, false, (items, p) -> {
            if (bar == null) return;
            // A word the dictionary doesn't know: offered as typed, first; picking it then offers
            // to add it to the personal dictionary.
            offerWord = null;
            String typed = tapPrefix.toString();
            if (typed.length() >= 2 && typed.equals(prefix) && isPlainWord(typed) && !engine.isKnownWord(typed)) {
                List<SwipeEngine.CandidateItem> shown = new ArrayList<>();
                shown.add(new SwipeEngine.CandidateItem(typed, 1f));
                for (SwipeEngine.CandidateItem it : items) {
                    if (!it.word.equalsIgnoreCase(typed)) shown.add(it);
                }
                offerWord = typed;
                bar.setCandidateItems(decorateWithShortcutsAndEmoji(shown, typed, before));
            } else {
                String top = (items != null && !items.isEmpty()) ? items.get(0).word : typed;
                bar.setCandidateItems(decorateWithShortcutsAndEmoji(items, top, before));
            }
        });
    }

    private List<SwipeEngine.CandidateItem> decorateWithShortcutsAndEmoji(
            List<SwipeEngine.CandidateItem> items, String triggerWord) {
        InputConnection curIc = host.inputConnection();
        CharSequence beforeCtx = curIc != null ? curIc.getTextBeforeCursor(48, 0) : null;
        return decorateWithShortcutsAndEmoji(items, triggerWord, beforeCtx);
    }

    private List<SwipeEngine.CandidateItem> decorateWithShortcutsAndEmoji(
            List<SwipeEngine.CandidateItem> items, String triggerWord, CharSequence beforeCtx) {
        expandedShortcutActive = false;
        if (passwordMode) return items;
        List<SwipeEngine.CandidateItem> out = maybeTashkeelItems(beforeCtx, items);
        if (out == null) out = new ArrayList<>();
        if (triggerWord != null && !triggerWord.isEmpty() && keyboard.getContext() != null) {
            String exp = TextShortcutsStore.get(keyboard.getContext()).findExpansion(triggerWord);
            if (exp != null) {
                out.add(0, new SwipeEngine.CandidateItem(exp, 2.0f));
                expandedShortcutActive = true;
            }
            List<String> emojis = EmojiSearch.suggestForWord(triggerWord, 1);
            for (String em : emojis) {
                int pos = Math.min(2, out.size());
                out.add(pos, new SwipeEngine.CandidateItem(em, 0.1f));
            }
        }
        return out;
    }

    private static boolean isSingleEmojiCandidate(String s) {
        if (s == null || s.isEmpty() || s.length() > 8) return false;
        int cp = s.codePointAt(0);
        return cp >= 0x2600;
    }

    private List<SwipeEngine.CandidateItem> maybeTashkeelItems(
            CharSequence before, List<SwipeEngine.CandidateItem> items) {
        if (!prefs.isArabicTashkeel() || items == null || items.isEmpty()) return items;
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null) return items;
        ArabicTashkeel engine = ArabicTashkeel.get(ctx);
        String prev = SwipeCommitHelper.contextWord(before);
        List<SwipeEngine.CandidateItem> out = new ArrayList<>(items.size());
        for (SwipeEngine.CandidateItem it : items) {
            if (it == null || it.word == null || it.word.isEmpty() || isSingleEmojiCandidate(it.word)) {
                out.add(it);
            } else {
                out.add(new SwipeEngine.CandidateItem(engine.diacritize(prev, it.word), it.score));
            }
        }
        return out;
    }

    private String maybeTashkeel(CharSequence before, String word) {
        if (!prefs.isArabicTashkeel() || word == null || word.isEmpty()) return word;
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null) return word;
        return ArabicTashkeel.get(ctx).diacritize(SwipeCommitHelper.contextWord(before), word);
    }

    private String offerWord;      // unknown word shown as typed in the bar
    private String addWord;        // ...picked: the bar offers to add it (addLabel)
    private String addLabel;
    private String pendingAddOnSpace;
    private String pendingDeleteWord;
    private String pendingDeleteLabel;
    private String lastDeletedText;
    private String restoreLabel;
    private String symbolShortcutTrigger;
    private String symbolShortcutExpansion;

    private void handleShiftTap(InputConnection ic) {
        if (!passwordMode && hasSelection(ic)) {
            CharSequence sel = ic.getSelectedText(0);
            if (sel != null && sel.length() > 0 && hasLetters(sel)) {
                String next = cycleCase(sel.toString());
                int start = selStart >= 0 && selEnd > selStart ? selStart : -1;
                editing++;
                try {
                    ic.beginBatchEdit();
                    ic.commitText(next, 1);
                    if (start >= 0) {
                        ic.setSelection(start, start + next.length());
                    }
                } finally {
                    ic.endBatchEdit();
                    editing--;
                }
                return;
            }
        }
        keyboard.toggleShiftOrCapsLock();
    }

    private static boolean hasLetters(CharSequence s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) return true;
        }
        return false;
    }

    private static String cycleCase(String s) {
        boolean anyLower = false;
        boolean anyUpper = false;
        boolean isTitle = true;
        boolean atWordStart = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                boolean up = Character.isUpperCase(c);
                if (up) anyUpper = true;
                else anyLower = true;
                if (atWordStart ? !up : up) isTitle = false;
                atWordStart = false;
            } else {
                atWordStart = true;
            }
        }
        if (!anyUpper || (!isTitle && anyLower)) {
            // lowercase or mixed -> Title Case
            StringBuilder sb = new StringBuilder(s.length());
            boolean cap = true;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (Character.isLetter(c)) {
                    sb.append(cap ? Character.toUpperCase(c) : Character.toLowerCase(c));
                    cap = false;
                } else {
                    sb.append(c);
                    cap = true;
                }
            }
            return sb.toString();
        }
        if (isTitle && anyLower) {
            return s.toUpperCase(Locale.ROOT);
        }
        return s.toLowerCase(Locale.ROOT);
    }

    private void offerRestoreDeleted(String deleted) {
        if (passwordMode || deleted == null || deleted.trim().length() < 2
                || bar == null || keyboard.getContext() == null) {
            lastDeletedText = null;
            restoreLabel = null;
            return;
        }
        lastDeletedText = deleted;
        String flat = deleted.replace('\n', ' ').trim();
        String preview = flat.length() > 14 ? flat.substring(0, 14) + "…" : flat;
        restoreLabel = keyboard.getContext().getString(R.string.restore_deleted_chip, preview);
        bar.setCandidateItems(java.util.Collections.singletonList(
                new SwipeEngine.CandidateItem(restoreLabel, 1f)));
    }

    private static String trailingTokenBeforeCursor(CharSequence before) {
        if (before == null || before.length() == 0) return null;
        int end = before.length();
        int start = end;
        while (start > 0 && !Character.isWhitespace(before.charAt(start - 1))) {
            start--;
        }
        if (start == end) return null;
        return before.subSequence(start, end).toString();
    }

    @Override
    public void onCandidateLongPressed(int index, String word) {
        if (passwordMode || emojiSearchMode || bar == null || word == null || word.isEmpty()) {
            return;
        }
        if (isSingleEmojiCandidate(word)
                || word.equals(addLabel)
                || word.equals(restoreLabel)
                || word.equals(pendingClipLabel)
                || word.equals(pendingDeleteLabel)) {
            return;
        }
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null) return;
        pendingDeleteWord = word;
        pendingDeleteLabel = ctx.getString(R.string.delete_word_prompt, word);
        bar.setCandidateItems(java.util.Collections.singletonList(
                new SwipeEngine.CandidateItem(pendingDeleteLabel, 1f)));
    }

    private void showDeleteConfirmDialog(String target) {
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null || bar == null) return;
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(ctx)
                .setTitle(R.string.delete_word_confirm_title)
                .setMessage(ctx.getString(R.string.delete_word_confirm_msg, target))
                .setPositiveButton(R.string.delete_word_confirm_btn, (d, which) -> deleteWordFromDictionary(target))
                .setNegativeButton(android.R.string.cancel, (d, which) -> {
                    if (bar != null) bar.setCandidateItems(null);
                })
                .create();
        android.view.Window win = dlg.getWindow();
        if (win != null && bar.getWindowToken() != null) {
            android.view.WindowManager.LayoutParams lp = win.getAttributes();
            lp.token = bar.getWindowToken();
            lp.type = android.view.WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG;
            win.setAttributes(lp);
        }
        dlg.show();
    }

    private void deleteWordFromDictionary(String target) {
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null) return;
        io.github.dizi0.gliss.prefs.UserDictionaryStore store =
                new io.github.dizi0.gliss.prefs.UserDictionaryStore(ctx);
        store.removeWord(target);
        store.blockWord(target);
        history.reject(target);
        SwipeEngine engine = host.engine();
        if (engine != null) {
            engine.blockWord(target);
        }
        if (bar != null) {
            bar.flashMessage(ctx.getString(R.string.dict_deleted, target));
        }
    }

    private static boolean isPlainWord(String w) {
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!Character.isLetter(c) && c != '-' && c != APOS && c != '’') return false;
        }
        return true;
    }

    private static final char APOS = 39;

    /** "+ Ajouter « mot »" picked: into the personal dictionary, and the engine reloads it. */
    private void addPickedWord() {
        String w = addWord;
        addWord = null;
        addLabel = null;
        android.content.Context ctx = keyboard.getContext();
        boolean added = new io.github.dizi0.gliss.prefs.UserDictionaryStore(ctx).addWord(w);
        SwipeEngine engine = host.engine();
        if (added && engine != null) {
            new Thread(() -> engine.reloadUserWords(ctx), "user-words").start();
        }
        if (bar != null) {
            bar.flashMessage(keyboard.getContext().getString(added ? R.string.dict_added : R.string.dict_already, w));
        }
    }

    public void updateAutoShift() {
        if (passwordMode) {
            keyboard.setShifted(false);
            return;
        }
        if (keyboard.isCapsLock() || !prefs.isAutoCap()) {
            return;
        }
        InputConnection ic = host.inputConnection();
        CharSequence before = ic != null ? ic.getTextBeforeCursor(16, 0) : null;
        keyboard.setShifted(SwipeCommitHelper.shouldAutoCapitalize(before, true));
    }

    // ------------------------------------------------------------------------------------------
    // Host-specific
    // ------------------------------------------------------------------------------------------

    @Override
    public void onKeyboardLayoutChanged(QwertyLayoutModel layoutModel) {
        host.onKeyboardLayoutChanged(layoutModel);
    }

    @Override
    public void onLanguageSwitchRequested() {
        reset();
        host.onLanguageSwitchRequested();
    }

    @Override
    public void onLanguageChosen(String modeName) {
        reset();
        host.onLanguageChosen(modeName);
    }

    @Override
    public void onEmojiRequested() {
        host.onEmojiRequested();
    }

    @Override
    public void onSendRequested() {
        InputConnection ic = host.inputConnection();
        if (ic == null) return;
        autoCorrectedText = null;
        finishTypedWord(ic);
        reset();
        int act = rawImeAction != 0 ? rawImeAction : EditorInfo.IME_ACTION_SEND;
        if (!ic.performEditorAction(act)) {
            long now = android.os.SystemClock.uptimeMillis();
            ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
            ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
        }
        updateAutoShift();
    }

    @Override
    public void onModeRequested(int choice) {
        reset();
        keyboard.setLayoutMode(switch (choice) {
            case 1 -> QwertyLayoutModel.Mode.SYMBOLS;
            case 2 -> QwertyLayoutModel.Mode.SYMBOLS_ALT;
            default -> prefs.getDefaultLayout();
        });
        updateAutoShift();
    }

    @Override
    public void onSettingsRequested() {
        host.onSettingsRequested();
    }

    @Override
    public void onHandModeSelected(QwertyLayoutModel.HandMode mode) {
        applyHandMode(mode);
    }

    @Override
    public void onGamepadRequested() {
        host.onGamepadRequested();
    }

    private void applyHandMode(QwertyLayoutModel.HandMode next) {
        prefs.setHandMode(next);
        keyboard.setHandMode(next);
        host.onHandModeApplied(next);
        if (bar != null) {
            bar.setCurrentHandMode(next);
            if (keyboard.getContext() != null) {
                int msg = switch (next) {
                    case SPLIT -> R.string.hand_mode_split;
                    case ONE_HAND_RIGHT -> R.string.hand_mode_right;
                    case ONE_HAND_LEFT -> R.string.hand_mode_left;
                    case FLOATING -> R.string.hand_mode_floating;
                    case NORMAL -> R.string.hand_mode_normal;
                };
                bar.flashMessage(keyboard.getContext().getString(msg));
            }
        }
    }

    @Override
    public void onClipboardRequested() {
        host.onClipboardRequested();
    }
}
