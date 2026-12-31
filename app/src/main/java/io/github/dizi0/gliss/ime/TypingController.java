package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.R;

import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.input.AsyncCandidatesDispatcher;
import io.github.dizi0.gliss.prefs.ClipboardStore;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.UserHistory;
import java.util.ArrayList;
import java.util.HashMap;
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

        /** Moves the cursor one line itself, where arrow keys do not reach the field. */
        default boolean moveCursorLine(boolean down) {
            return false;
        }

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
    private final GestureJournal journal;
    private final EmojiSearchMode emojiSearch;
    private final DictationInput dictation;
    private final SuggestionDecorator decorator;
    private final BarOffers offers;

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
    // Backspace pulled left: the text before the cursor and the selection when the pull started.
    private static final int ERASE_PULL_MAX = 1000;
    private boolean erasePulling;
    private String erasePullText = "";
    private int erasePullStart = -1;
    private int erasePullEnd = -1;
    private int erasePullChars;
    private int editing;          // > 0 while we edit: selection callbacks are ours, not the user's

    // Enter: the field's action (send, go, search...), 0 for a new line.
    private int enterAction;
    private int rawImeAction;
    /** A sign slid onto the space bar that may have been a word: replaced if one is picked. */
    private String slidSign;

    /** The keyboard's own gestures, told to whoever teaches them. */
    public enum Gesture { WORD, SIGN, ERASE, CURSOR }

    public interface GestureListener {
        void onGesture(Gesture gesture);
    }

    private GestureListener gestureListener;

    public void setGestureListener(GestureListener listener) {
        gestureListener = listener;
    }

    private void tellGesture(Gesture g) {
        if (gestureListener != null) gestureListener.onGesture(g);
    }

    private boolean singleLine;
    private boolean passwordMode;
    private boolean incognitoMode;
    private boolean numpadMode;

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
    private boolean emailField;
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
        this.journal = new GestureJournal(host, prefs, gestureLog);
        this.emojiSearch = new EmojiSearchMode(keyboard, bar);
        this.dictation = new DictationInput(this, host, keyboard, bar, prefs);
        this.decorator = new SuggestionDecorator(keyboard, prefs);
        this.offers = new BarOffers(this, host, keyboard, bar, history);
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
        singleLine = info != null && (info.inputType & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_NULL
                && (info.inputType & (EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
                        | EditorInfo.TYPE_TEXT_FLAG_IME_MULTI_LINE)) == 0;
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
        emailField = kind == QwertyLayoutModel.FieldKind.EMAIL;

        passwordMode = isPasswordInput(info);
        incognitoMode = isIncognitoInput(info);
        journal.setPrivateSession(isPrivateSession());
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

    public void onStartInput(int initialSelStart, int initialSelEnd) {
        journal.flushErased();
        erasePulling = false;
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
            if (WordText.isFieldEmpty(host.inputConnection())) {
                SwipeEngine.CandidateItem clip = offers.clipboard(passwordMode);
                if (clip != null && bar != null) {
                    List<SwipeEngine.CandidateItem> one = new ArrayList<>(1);
                    one.add(clip);
                    bar.setCandidateItems(one);
                }
            }
        }
    }

    /** The editor's selection changed (typing, tap elsewhere, "Select all"...). */
    public void onSelectionChanged(int newSelStart, int newSelEnd) {
        boolean moved = newSelStart != selStart || newSelEnd != selEnd;
        selStart = newSelStart;
        selEnd = newSelEnd;
        if (editing > 0 || erasePulling || dictation.isActive()) {
            return;
        }
        if (newSelStart != newSelEnd) {
            forgetSwipe();
            tapPrefix.setLength(0);
            // Selected by the user, not by us (a word picked with the Gliss key has its suggestions).
            if (moved && !passwordMode && cursorWord.isEmpty()) offers.offerWraps(prefs.getActiveLanguage().dictionary);
            return;
        }
        if (offers.clearWraps() && bar != null) bar.setCandidateItems(null);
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
        String before = WordText.wordBeforeCursor(ic);
        String after = WordText.wordAfterCursor(ic);
        String word = before + after;
        if (!word.isEmpty()) {
            String fullBefore = WordText.wordBeforeCursor(ic, true);
            String fullAfter = WordText.wordAfterCursor(ic, true);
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
        if (after.isEmpty() && offerAddress(ic)) {
            cursorWord = "";
            return;
        }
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
            bar.setCandidateItems(decorator.tashkeelItems(null, cased(alts, SwipeCommitHelper.Casing.of(word))));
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
            if (bar != null) bar.setCandidateItems(decorator.tashkeelItems(before, cased(items, SwipeCommitHelper.Casing.of(word))));
        });
    }

    public void startEmojiSearch() {
        reset();
        emojiSearch.start();
    }

    public void stopEmojiSearch() {
        emojiSearch.stop();
    }

    /** Clears the word in progress (field changed, panel switched...). */
    public void reset() {
        stopDictation();
        emojiSearch.reset();
        slidSign = null;
        offers.clearWraps();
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
        journal.finishPending();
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
        if (emojiSearch.isActive() && emojiSearch.onKey(keyCode)) {
            return;
        }
        slidSign = null;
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
                    offers.offerAdd(addOffer);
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
                if (!WordText.isWordChar(ch) && ch != '\'' && ch != '’' && ch != '@') {  // "andre@" stays so
                    finishTypedWord(ic);
                }
                editing++;
                try {
                    ic.commitText(String.valueOf(ch), 1);
                } finally {
                    editing--;
                }
                if (WordText.isWordChar(ch)) {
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
        while (endInBefore > 0 && !WordText.isWordChar(before.charAt(endInBefore - 1))) {
            endInBefore--;
            skippedTrailing = true;
        }
        int afterLen = (!skippedTrailing && after != null) ? WordText.wordEndIn(after, 0, true) : 0;
        if (endInBefore == 0 && afterLen == 0) return;
        int startInBefore = WordText.wordStartIn(before, endInBefore, true);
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
            offers.offerRestore(deleted, passwordMode);
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(64, 0);
        if (before == null || before.length() == 0) return;
        int n = before.length() - TextEditHelper.lastWordStart(before, before.length());
        String deleted = before.subSequence(before.length() - n, before.length()).toString();
        reset();
        editing++;
        try {
            ic.deleteSurroundingText(n, 0);
        } finally {
            editing--;
        }
        updateAutoShift();
        offers.offerRestore(deleted, passwordMode);
    }

    /**
     * Backspace pulled left: the words about to go are selected in the text itself, as with a mouse.
     * The text before the cursor is read once, when the pull starts.
     */
    @Override
    public void onErasePull(int words) {
        InputConnection ic = host.inputConnection();
        if (ic == null) return;
        if (!erasePulling) {
            if (words == 0) return;
            reset();
            CharSequence before = ic.getTextBeforeCursor(ERASE_PULL_MAX, 0);
            erasePullText = before != null ? before.toString() : "";
            erasePullStart = selStart;
            erasePullEnd = selEnd;
            erasePulling = true;
        }
        int i = erasePullText.length();
        for (int w = 0; w < words && i > 0; w++) {
            // The dots of a password are not words: one character per step.
            i = passwordMode ? i - 1 : TextEditHelper.lastWordStart(erasePullText, i);
        }
        erasePullChars = erasePullText.length() - i;
        if (erasePullStart >= 0) ic.setSelection(Math.max(0, erasePullStart - erasePullChars), erasePullEnd);
        if (bar != null) {
            bar.setLivePreviewText(keyboard.getContext().getString(
                    erasePullChars > 0 ? R.string.erase_pull_release : R.string.erase_pull_none));
        }
    }

    @Override
    public void onErasePullEnd(boolean erase) {
        if (!erasePulling) return;
        erasePulling = false;
        String before = erasePullText;
        erasePullText = "";
        if (bar != null) bar.setLivePreviewText(null);
        InputConnection ic = host.inputConnection();
        if (ic == null) return;
        if (!erase || erasePullChars == 0) {
            if (erasePullStart >= 0) ic.setSelection(erasePullStart, erasePullEnd);
            return;
        }
        String gone = before.substring(before.length() - erasePullChars);
        CharSequence selected = ic.getSelectedText(0);
        editing++;
        try {
            if (selected != null && selected.toString().startsWith(gone)) {
                gone = selected.toString();  // with what was selected before the pull
                ic.commitText("", 1);
            } else {
                // The app did not follow our selection: erase from the cursor instead.
                if (erasePullEnd >= 0) ic.setSelection(erasePullEnd, erasePullEnd);
                ic.deleteSurroundingText(erasePullChars, 0);
            }
        } finally {
            editing--;
        }
        reset();
        updateAutoShift();
        offers.offerRestore(gone, passwordMode);
        tellGesture(Gesture.ERASE);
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
            offers.offerRestore(deleted, passwordMode);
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
            if (!isPrivateSession()) {
                history.unaccept(prev, word, UserHistory.KEPT_SWIPE);
                history.reject(word);
            }
            journal.onSwipeErased();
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

    // ------------------------------------------------------------------------------------------
    // Dictation (microphone button)
    // ------------------------------------------------------------------------------------------

    /** Microphone button: starts dictation, or stops it. */
    public void toggleDictation() {
        dictation.toggle();
    }

    public void stopDictation() {
        dictation.stop();
    }

    /** Keyboard closed for good: release the recognizer. */
    public void releaseDictation() {
        dictation.release();
    }

    /** Between these two calls, selection callbacks come from our own edits, not from the user. */
    void beginEdit() {
        editing++;
    }

    void endEdit() {
        editing--;
    }

    /** The space before the cursor is ours: punctuation typed next may take its place. */
    void markAutoSpace() {
        autoSpace = true;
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
        boolean isHighFrench = french && TextEditHelper.isHighFrenchPunct(ch);
        boolean shouldDrop = TextEditHelper.shouldDropAutoSpace(french, ch);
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
        } else if (!autoSpace && (ch == ',' || ch == '.' || ch == ')'
                || ch == '\u060C' || ch == '\u061B' || ch == '\u061F')) {
            CharSequence before = ic.getTextBeforeCursor(2, 0);
            if (before != null && before.length() == 2
                    && WordText.isWordChar(before.charAt(0)) && before.charAt(1) == ' ') {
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
        String closing = TextEditHelper.doubleSpaceClosing(ic.getTextBeforeCursor(80, 0));
        if (closing == null) return false;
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

    /**
     * A letter or digit tapped right after a swiped word starts a new word: put the automatic
     * space first ("retour" + "a" gives "retour a", not "retoura"). Punctuation sticks to the word.
     */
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

    /**
     * A word typed key by key ends (space, Enter, punctuation, a swipe): if it is only missing its
     * accents ("deja", "ca", "tres", "prefere"), write the dictionary's accented form; then learn it.
     */
    private boolean finishTypedWord(InputConnection ic) {
        if (passwordMode || emailField || EmailDomains.typedDomain(ic.getTextBeforeCursor(64, 0)) != null) {
            return false;
        }
        boolean autoCorrected = false;
        if (tapPrefix.length() >= 2 && cursorWord.isEmpty()) {
            String typed = tapPrefix.toString();
            SwipeEngine engine = host.engine();
            String fixed = engine != null ? engine.accentedForm(typed) : null;
            if ((fixed == null || fixed.equals(typed)) && prefs.isArabicTashkeel() && WordText.isPlainWord(typed)) {
                CharSequence beforeCtx = ic.getTextBeforeCursor(48 + typed.length(), 0);
                CharSequence prevSeq = beforeCtx != null && beforeCtx.length() >= typed.length()
                        ? beforeCtx.subSequence(0, beforeCtx.length() - typed.length()) : "";
                String voc = decorator.tashkeelWord(prevSeq, typed);
                if (!voc.equals(typed)) fixed = voc;
            }
            if ((fixed == null || fixed.equals(typed)) && engine != null && prefs.isAutoCorrect()
                    && typed.length() >= 4 && WordText.isPlainWord(typed) && !typed.equalsIgnoreCase(keepAsTyped)
                    && !engine.isKnownWord(typed)) {
                CharSequence ctx = ic.getTextBeforeCursor(48 + typed.length(), 0);
                String prev = ctx != null && ctx.length() >= typed.length()
                        ? SwipeCommitHelper.contextWord(ctx.subSequence(0, ctx.length() - typed.length())) : "";
                String meant = engine.autoCorrect(typed, prev);
                if (meant != null && !WordText.fold(meant).equals(WordText.fold(typed))) {
                    fixed = meant;
                    autoCorrected = true;
                }
            }
            CharSequence before = ic.getTextBeforeCursor(typed.length(), 0);
            if (fixed != null && !fixed.equals(typed) && before != null && before.toString().equals(typed)
                    && (autoCorrected || WordText.fold(fixed).equals(WordText.fold(typed)))) {
                String cased = SwipeCommitHelper.Casing.of(typed).apply(fixed);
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
                if (engine != null && WordText.isPlainWord(typed) && !engine.isKnownWord(typed)) {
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

    /** A word typed key by key and then ended (space, punctuation): learn it. */
    private void learnTypedWord(InputConnection ic) {
        if (isPrivateSession() || tapPrefix.length() < 2) return;
        String word = tapPrefix.toString();
        CharSequence before = ic.getTextBeforeCursor(48 + word.length(), 0);
        final int length = word.length();
        word = ArabicTashkeel.stripHarakat(word);
        String[] pair = {"", ""};
        if (before != null && before.length() >= length) {
            pair = SwipeCommitHelper.contextPair(before.subSequence(0, before.length() - length));
        }
        String prev = pair[1];
        history.accept(pair[0], prev, word, UserHistory.TYPED);
        journal.resolveErased(prev, word);  // erased a swipe, then typed the word by hand
    }

    /** Tags the journal lines this controller writes ("ime" or "preview"). */
    public void setLogSource(String source) {
        journal.setSource(source);
    }

    /** Writes the pending journal lines now (the screen is going away). */
    public void flushLog() {
        journal.flush();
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
        if (text.length() == 1 && WordText.isWordChar(text.charAt(0))) {
            tapPrefix.append(text);
            refreshTapPredictions();
        } else {
            reset();
            offerAddress(ic);
        }
        if (keyboard.isShifted() && !keyboard.isCapsLock()) {
            keyboard.setShifted(false);
        }
    }

    /** The cursor follows "jean@…": the bar offers the rest of the address. False anywhere else. */
    private boolean offerAddress(InputConnection ic) {
        if (passwordMode || emojiSearch.isActive() || ic == null) return false;
        String typed = EmailDomains.typedDomain(ic.getTextBeforeCursor(64, 0));
        if (typed == null) return false;
        dispatcher.removePendingBuild();  // words that would take its place
        keyboard.setNextValidCharMask(0);
        offers.offerEmail(typed, prefs.getActiveLanguage().dictionary);
        return true;
    }

    /** Writes the rest of the address. No space after it: a login field would refuse it. */
    void completeAddress(InputConnection ic, String domain) {
        String typed = EmailDomains.typedDomain(ic.getTextBeforeCursor(64, 0));
        if (typed == null) return;
        editing++;
        ic.beginBatchEdit();
        try {
            ic.deleteSurroundingText(typed.length(), 0);
            ic.commitText(domain, 1);
        } finally {
            ic.endBatchEdit();
            editing--;
        }
        reset();
        updateAutoShift();
    }

    /**
     * A key's small sign, slid onto the space bar. When the same gesture may have been a word that
     * ended too low ("évolution" gives 3), the word is offered: picked, it takes the sign's place.
     */
    @Override
    public void onSignSlid(String sign, boolean maybeWord) {
        InputConnection typed = host.inputConnection();
        CharSequence head = typed != null ? typed.getTextBeforeCursor(1, 0) : null;
        onCommitText(sign);
        tellGesture(Gesture.SIGN);
        SwipeEngine engine = host.engine();
        if (!maybeWord || engine == null || passwordMode || emailField || emojiSearch.isActive()
                || WordText.isWordChar(sign.charAt(0))) {
            return;
        }
        // French puts a space before "!" by itself: it goes with the sign.
        CharSequence tail = typed != null ? typed.getTextBeforeCursor(sign.length() + 1, 0) : null;
        boolean spaced = tail != null && tail.length() > sign.length() && isSpace(tail.charAt(0))
                && head != null && head.length() > 0 && !isSpace(head.charAt(0));
        final String written = spaced ? tail.toString() : sign;
        slidSign = written;
        dispatcher.buildItems(engine, true, (items, p) -> {
            InputConnection ic = host.inputConnection();
            if (!written.equals(slidSign) || items == null || items.isEmpty() || ic == null || bar == null) return;
            CharSequence before = ic.getTextBeforeCursor(48, 0);
            if (before == null || !before.toString().endsWith(written)) return;
            bar.setCandidateItems(cased(items, SwipeCommitHelper.casingAt(false, keyboard.isCapsLock(),
                    prefs.isAutoCap(), before.subSequence(0, before.length() - written.length()))));
        });
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** The word meant instead of the sign just typed. */
    private boolean pickInsteadOfSign(InputConnection ic, String word) {
        String sign = slidSign;
        slidSign = null;
        if (sign == null) return false;
        CharSequence before = ic.getTextBeforeCursor(48, 0);
        if (before == null || !before.toString().endsWith(sign)) return false;
        CharSequence kept = before.subSequence(0, before.length() - sign.length());
        String prev = SwipeCommitHelper.contextWord(kept);
        String learned = spellingOf(word);
        boolean lead = SwipeCommitHelper.needsLeadingSpace(kept, true);
        editing++;
        ic.beginBatchEdit();
        try {
            ic.deleteSurroundingText(sign.length(), 0);
            ic.commitText((lead ? " " : "") + word + (prefs.isAutoSpace() ? " " : ""), 1);
        } finally {
            ic.endBatchEdit();
            editing--;
        }
        if (!isPrivateSession()) history.accept(prev, learned, UserHistory.PICKED);
        reset();
        autoSpace = prefs.isAutoSpace();
        updateAutoShift();
        showNextWords();
        return true;
    }

    /** Puts marks around the selection (or takes them off) and keeps it selected. */
    void wrapSelection(InputConnection ic, TextWrap wrap) {
        CharSequence sel = ic.getSelectedText(0);
        if (sel == null || sel.length() == 0) return;
        String next = wrap.apply(sel.toString(), prefs.getActiveLanguage().dictionary);
        int start = selStart >= 0 && selEnd > selStart ? selStart : -1;
        editing++;
        ic.beginBatchEdit();
        try {
            ic.commitText(next, 1);
            if (start >= 0) {
                ic.setSelection(start, start + next.length());
                selStart = start;
                selEnd = start + next.length();
            }
        } finally {
            ic.endBatchEdit();
            editing--;
        }
    }

    /** The quantity before the cursor gives way to its conversion. */
    void replaceQuantity(InputConnection ic, String result) {
        UnitConverter.Conversion c = UnitConverter.before(ic.getTextBeforeCursor(48, 0), writesEnglish());
        if (c == null || !c.result.equals(result)) return;
        editing++;
        ic.beginBatchEdit();
        try {
            ic.deleteSurroundingText(c.source.length(), 0);
            ic.commitText(result + (prefs.isAutoSpace() ? " " : ""), 1);
        } finally {
            ic.endBatchEdit();
            editing--;
        }
        reset();
        autoSpace = prefs.isAutoSpace();
        if (bar != null) bar.setCandidateItems(null);
    }

    private boolean writesEnglish() {
        return prefs.getActiveLanguage().dictionary == KeyboardPreferences.Dictionary.EN;
    }

    @Override
    public void onCursorMove(int delta) {
        tellGesture(Gesture.CURSOR);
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

    /**
     * Space slid up or down. Only the app knows where its lines wrap, so it gets arrow keys, but
     * never past the first or last character: there an arrow would leave for another field.
     */
    @Override
    public void onCursorLine(int delta) {
        InputConnection ic = host.inputConnection();
        tellGesture(Gesture.CURSOR);
        if (ic == null || delta == 0 || singleLine) return;
        reset();
        int keyCode = delta > 0 ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP;
        for (int i = Math.min(10, Math.abs(delta)); i > 0; i--) {
            CharSequence beyond = delta > 0 ? ic.getTextAfterCursor(1, 0) : ic.getTextBeforeCursor(1, 0);
            if (beyond == null || beyond.length() == 0) return;
            if (host.moveCursorLine(delta > 0)) continue;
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
        slidSign = null;
        final float mm = keyboard.lastTraceMm();
        dispatcher.buildItems(engine, true, (items, p) -> {
            if (emojiSearch.isActive()) {
                if (items != null && !items.isEmpty()) emojiSearch.setQuery(items.get(0).word);
                return;
            }
            InputConnection field = host.inputConnection();
            SwipeCommitHelper.Casing casing = SwipeCommitHelper.casingAt(wasShifted, wasCaps, prefs.isAutoCap(),
                    field != null ? field.getTextBeforeCursor(48, 0) : null);
            List<SwipeEngine.CandidateItem> displayItems = decorateWithShortcutsAndEmoji(
                    cased(items, casing), items != null && !items.isEmpty() ? items.get(0).word : null);
            if (bar != null) {
                bar.setLivePreviewText(null);
                bar.setCandidateItems(displayItems);
            }
            if (items == null || items.isEmpty()) {
                return;
            }
            if (bar != null && field != null) {
                CharSequence said = field.getTextBeforeCursor(24, 0);
                bar.setCandidateItems(offers.withConversion(displayItems,
                        (said != null ? said.toString().trim() : "") + " " + items.get(0).word, writesEnglish()));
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
            formatted = decorator.tashkeelWord(before, formatted);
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
            journal.start(engine, items, swipePrev, mm);
            swipeEnd = cursorBefore >= 0 ? cursorBefore + toCommit.length() : -1;
            if (!isPrivateSession()) {
                history.accept(swipePair[0], swipePrev, swipeWord, UserHistory.KEPT_SWIPE);
            }
            tellGesture(Gesture.WORD);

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
        if (emojiSearch.isActive()) {
            ic.commitText(word, 1);
            return;
        }
        if (offers.pickClipboard(ic, word)) {
            return;
        }
        if (WordText.isSingleEmojiCandidate(word)) {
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
        if (offers.pick(ic, word) || pickInsteadOfSign(ic, word)) {
            return;
        }
        offers.clear();
        final String learned = spellingOf(word);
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
                if (!isPrivateSession() && !learned.equalsIgnoreCase(oldWord)) {
                    history.unaccept(prev, oldWord, UserHistory.KEPT_SWIPE);
                    history.reject(oldWord);
                    history.accept(prev, learned, UserHistory.PICKED);
                }
                swipePrev = prev;
                journal.onSuggestionPicked(learned);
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
                    swipeWord = learned;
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
                    String beforePart = WordText.wordBeforeCursor(ic, joiners);
                    String afterPart = WordText.wordAfterCursor(ic, joiners);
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
                    history.accept(prev, learned, UserHistory.PICKED);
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
                // As shown: the shift key may say otherwise than the start of the sentence.
                String cased = showsNextWords() ? word
                        : SwipeCommitHelper.applyCasing(word, false, keyboard.isCapsLock(), prefs.isAutoCap(), before);
                boolean lead = SwipeCommitHelper.needsLeadingSpace(before, true);
                String[] pair = SwipeCommitHelper.contextPair(before);
                String p2 = pair[0], p1 = pair[1];
                if (!isPrivateSession()) {
                    if (learned.indexOf(' ') >= 0) {
                        for (String part : learned.split(" ")) {
                            if (!part.isEmpty()) {
                                history.accept(p2, p1, part, UserHistory.PICKED);
                                p2 = p1.isEmpty() ? "<s>" : p1;
                                p1 = part.toLowerCase(Locale.ROOT);
                            }
                        }
                    } else {
                        history.accept(p2, p1, learned, UserHistory.PICKED);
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
            engine.onCandidateAccepted(index, learned);
        }
        if (offerAdd && bar != null) {
            updateAutoShift();
            offers.offerAdd(word);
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

    /** Suggestions for the next word, shown when nothing is being typed (after a space). */
    public void showNextWords() {
        if (passwordMode) return;
        SwipeEngine engine = host.engine();
        if (engine == null || bar == null) return;
        InputConnection curIc = host.inputConnection();
        CharSequence curBefore = curIc != null ? curIc.getTextBeforeCursor(24, 0) : null;
        if (WordText.isIdleContext(curBefore)) {
            bar.setCandidateItems(null);
            return;
        }
        refreshContext();
        dispatcher.buildNextWords(engine, 5, (items, p) -> {
            if (tapPrefix.length() > 0 || swipeText != null) return;
            InputConnection ic = host.inputConnection();
            CharSequence before = ic != null ? ic.getTextBeforeCursor(24, 0) : null;
            if (WordText.isIdleContext(before)) {
                bar.setCandidateItems(null);
                return;
            }
            setNextWords(before, items, SwipeCommitHelper.casingAt(
                    keyboard.isShifted(), keyboard.isCapsLock(), prefs.isAutoCap(), before));
        });
    }

    private void setNextWords(CharSequence before, List<SwipeEngine.CandidateItem> items,
                              SwipeCommitHelper.Casing casing) {
        nextWords = items;
        nextWordsShown = decorator.tashkeelItems(before, cased(items, casing));
        bar.setCandidateItems(nextWordsShown);
    }

    /** Next-word suggestions are what the bar shows now. */
    private boolean showsNextWords() {
        return bar != null && nextWordsShown != null && bar.shownItems() == nextWordsShown;
    }

    /** Shift pressed while suggestions are on show: they follow it. */
    private void recaseSuggestions() {
        if (bar == null || passwordMode || emojiSearch.isActive()) return;
        if (tapPrefix.length() > 0 && cursorWord.isEmpty()) {
            refreshTapPredictions();
        } else if (showsNextWords()) {
            SwipeCommitHelper.Casing casing = keyboard.isCapsLock() ? SwipeCommitHelper.Casing.ALL
                    : keyboard.isShifted() ? SwipeCommitHelper.Casing.FIRST : SwipeCommitHelper.Casing.NONE;
            InputConnection ic = host.inputConnection();
            CharSequence before = ic != null ? ic.getTextBeforeCursor(24, 0) : null;
            setNextWords(before, nextWords, casing);
        }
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
            offers.clearSnippet();
            String token = TextEditHelper.trailingTokenBeforeCursor(before);
            if (token != null && !token.isEmpty() && offers.offerSnippet(token)) {
                return;
            }
            if (offerAddress(ic)) return;
            if (bar != null) bar.setCandidateItems(null);
            return;
        }
        if (offerAddress(ic)) return;
        keyboard.setNextValidCharMask(prefix.length() >= 2 && !emojiSearch.isActive() ? engine.nextCharMask(prefix) : 0);
        dispatcher.buildItems(engine, false, (items, p) -> {
            if (bar == null) return;
            // A word the dictionary doesn't know: offered as typed, first; picking it then offers
            // to add it to the personal dictionary.
            offerWord = null;
            String typed = tapPrefix.toString();
            if (typed.length() >= 2 && typed.equals(prefix) && WordText.isPlainWord(typed) && !engine.isKnownWord(typed)) {
                List<SwipeEngine.CandidateItem> shown = new ArrayList<>();
                shown.add(new SwipeEngine.CandidateItem(typed, 1f));
                for (SwipeEngine.CandidateItem it : cased(items, typedCasing(typed))) {
                    if (!it.word.equalsIgnoreCase(typed)) shown.add(it);
                }
                offerWord = typed;
                if (prefs.isAutoCorrect() && typed.length() >= 4 && before != null && before.length() >= typed.length()) {
                    engine.prepareAutoCorrect(typed, SwipeCommitHelper.contextWord(
                            before.subSequence(0, before.length() - typed.length())));
                }
                bar.setCandidateItems(decorateWithShortcutsAndEmoji(shown, typed, before));
            } else {
                String top = (items != null && !items.isEmpty()) ? items.get(0).word : typed;
                bar.setCandidateItems(decorateWithShortcutsAndEmoji(cased(items, typedCasing(typed)), top, before));
            }
        });
    }

    private List<SwipeEngine.CandidateItem> decorateWithShortcutsAndEmoji(
            List<SwipeEngine.CandidateItem> items, String triggerWord) {
        InputConnection ic = host.inputConnection();
        return decorateWithShortcutsAndEmoji(items, triggerWord, ic != null ? ic.getTextBeforeCursor(48, 0) : null);
    }

    private List<SwipeEngine.CandidateItem> decorateWithShortcutsAndEmoji(
            List<SwipeEngine.CandidateItem> items, String triggerWord, CharSequence beforeCtx) {
        return passwordMode ? items : offers.withConversion(
                decorator.decorate(items, triggerWord, beforeCtx), beforeCtx, writesEnglish());
    }

    /**
     * Suggestions written as they will be in the text: a capital at the start of a sentence, or when
     * shift is on. The dictionary's own spelling is kept aside for what the keyboard learns.
     */
    private List<SwipeEngine.CandidateItem> cased(List<SwipeEngine.CandidateItem> items, SwipeCommitHelper.Casing casing) {
        spelling.clear();
        if (items == null || casing == SwipeCommitHelper.Casing.NONE) return items;
        List<SwipeEngine.CandidateItem> out = new ArrayList<>(items.size());
        for (SwipeEngine.CandidateItem it : items) {
            String shown = casing.apply(it.word);
            if (spelling.containsKey(shown)) continue;  // "pierre" and "Pierre" are now the same
            spelling.put(shown, it.word);
            out.add(new SwipeEngine.CandidateItem(shown, it.score));
        }
        return out;
    }

    /** What to learn for a suggestion picked in the bar: as in the dictionary. */
    private String spellingOf(String shown) {
        return ArabicTashkeel.stripHarakat(spelling.getOrDefault(shown, shown));
    }

    /** The word being typed: its own capitals, and those of the caps lock. */
    private SwipeCommitHelper.Casing typedCasing(CharSequence typed) {
        return keyboard.isCapsLock() ? SwipeCommitHelper.Casing.ALL : SwipeCommitHelper.Casing.of(typed);
    }

    private final Map<String, String> spelling = new HashMap<>();
    private List<SwipeEngine.CandidateItem> nextWords;  // last next-word suggestions, as in the dictionary
    private List<SwipeEngine.CandidateItem> nextWordsShown;  // the same, as the bar got them
    private String offerWord;      // unknown word shown as typed in the bar
    private String pendingAddOnSpace;  // unknown word just typed: the space bar offers to add it

    private void handleShiftTap(InputConnection ic) {
        if (!passwordMode && hasSelection(ic)) {
            CharSequence sel = ic.getSelectedText(0);
            if (sel != null && sel.length() > 0 && TextEditHelper.hasLetters(sel)) {
                String next = TextEditHelper.cycleCase(sel.toString());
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
        recaseSuggestions();
    }

    @Override
    public void onCandidateLongPressed(int index, String word) {
        if (passwordMode || emojiSearch.isActive() || bar == null || word == null || word.isEmpty()) {
            return;
        }
        if (!WordText.isSingleEmojiCandidate(word)) {
            offers.offerDelete(spellingOf(word));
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
        if (emailField) {
            keyboard.setShifted(false);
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
