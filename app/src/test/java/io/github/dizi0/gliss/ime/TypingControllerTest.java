package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.Selection;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.TextView;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.input.AsyncCandidatesDispatcher;
import io.github.dizi0.gliss.prefs.ClipboardStore;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.TextShortcutsStore;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;
import io.github.dizi0.gliss.prefs.UserHistory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

/** Typing as the user sees it: keys, swipes and picked suggestions in, text of the field out. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TypingControllerTest {

    private Context context;
    private KeyboardPreferences prefs;
    private GlissKeyboardView keyboard;
    private CandidatesBarView bar;
    private TypingController typing;
    private Field field;
    private final FakeEngine engine = new FakeEngine();
    private final ConcurrentLinkedQueue<Runnable> mainThread = new ConcurrentLinkedQueue<>();
    private AsyncCandidatesDispatcher dispatcher;
    private final List<String> bonuses = new ArrayList<>();

    /** A text field: the framework's own editing code on a plain Editable. */
    private static final class Field extends BaseInputConnection {
        private final Editable text = Editable.Factory.getInstance().newEditable("");
        final List<Integer> actions = new ArrayList<>();
        final List<Integer> keys = new ArrayList<>();

        Field(View v) {
            super(v, true);
            Selection.setSelection(text, 0);
        }

        @Override public Editable getEditable() { return text; }

        @Override public boolean performEditorAction(int action) {
            actions.add(action);
            return true;
        }

        @Override public boolean sendKeyEvent(KeyEvent e) {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
            int cursor = Selection.getSelectionStart(text);
            keys.add(e.getKeyCode());
            if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT) Selection.setSelection(text, cursor + 1);
            return true;
        }
    }

    @Before
    public void setUp() {
        // One process for all tests: the app's singletons start afresh with each test's empty storage.
        for (Class<?> c : new Class<?>[] {UserHistory.class, GestureLog.class, ClipboardStore.class, TextShortcutsStore.class}) {
            ReflectionHelpers.setStaticField(c, "instance", null);
        }
        context = RuntimeEnvironment.getApplication();
        context.setTheme(io.github.dizi0.gliss.R.style.Theme_Gliss);
        prefs = new KeyboardPreferences(context);
        prefs.setActiveId("fr-FR");
        keyboard = new GlissKeyboardView(context);
        bar = new CandidatesBarView(context);
        field = new Field(keyboard);
        dispatcher = new AsyncCandidatesDispatcher(0L, mainThread::add);
        UserHistory history = UserHistory.get(context);
        history.addListener(new UserHistory.Listener() {
            @Override public void onUserBonus(String prev, String word, float bonus) {
                if (prev.isEmpty()) bonuses.add(word + (bonus > 0 ? "+" : bonus < 0 ? "-" : "0"));
            }

            @Override public void onUserHistoryCleared() {}
        });
        typing = new TypingController(new TypingController.Host() {
            @Override public InputConnection inputConnection() { return field; }
            @Override public SwipeEngine engine() { return engine; }
        }, keyboard, bar, dispatcher, prefs, history, GestureLog.get(context));
        open(InputType.TYPE_CLASS_TEXT, 0);
    }

    @After
    public void tearDown() {
        dispatcher.shutdown();
    }

    // The user's side

    private void open(int inputType, int imeOptions) {
        EditorInfo info = new EditorInfo();
        info.inputType = inputType;
        info.imeOptions = imeOptions;
        typing.setEditorInfo(info);
        typing.onStartInput(cursor(), cursor());
        settle();
    }

    private void key(int code) {
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2));  // no accidental double taps
        fastKey(code);
    }

    private void fastKey(int code) {
        typing.onKeyTap(code);
        settle();
    }

    private void type(String s) {
        for (char c : s.toCharArray()) key(c == ' ' ? QwertyLayoutModel.KEYCODE_SPACE : c);
    }

    private void backspace() {
        key(QwertyLayoutModel.KEYCODE_BACKSPACE);
    }

    private void swipe(String... candidates) {
        engine.nextSwipe(candidates);
        typing.onGestureFinished(true);
        settle();
    }

    private void pick(String word) {
        assertTrue(word + " not in " + suggestions(), suggestions().contains(word));
        typing.onCandidateSelected(suggestions().indexOf(word), word);
        settle();
    }

    private void moveCursor(int start, int end) {
        field.setSelection(start, end);
        settle();
    }

    /** Engine answers delivered, and the app's selection update received, as after any real key. */
    private void settle() {
        drain();
        typing.onSelectionChanged(cursor(), Selection.getSelectionEnd(field.text));
        drain();
    }

    private void drain() {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (dispatcher.hasPendingBuild() || !mainThread.isEmpty()) {
            Runnable r = mainThread.poll();
            if (r != null) r.run();
            else Thread.yield();
            assertTrue("engine never answered", System.nanoTime() < deadline);
        }
    }

    private int cursor() {
        return Selection.getSelectionStart(field.text);
    }

    private String text() {
        return field.text.toString();
    }

    private List<String> suggestions() {
        List<String> out = new ArrayList<>();
        ViewGroup container = ReflectionHelpers.getField(bar, "container");
        for (int i = 0; i < container.getChildCount(); i++) {
            if (container.getChildAt(i) instanceof TextView t) out.add(t.getText().toString());
        }
        return out;
    }

    // Swiping

    @Test
    public void swipedWordsAreCapitalizedAndSpaced() {
        swipe("bonjour", "bonsoir");
        swipe("monde");
        assertEquals("Bonjour monde", text());
    }

    @Test
    public void backspaceRightAfterASwipeErasesTheWholeWord() {
        swipe("bonjour");
        swipe("monde");
        backspace();
        assertEquals("Bonjour ", text());
        assertTrue(bonuses.toString(), bonuses.contains("monde-"));
        swipe("lune");
        assertEquals("Bonjour lune", text());
    }

    @Test
    public void backspaceLaterErasesOneLetter() {
        swipe("bonjour");
        key(QwertyLayoutModel.KEYCODE_SPACE);
        backspace();
        assertEquals("Bonjour", text());
        backspace();
        assertEquals("Bonjou", text());
    }

    @Test
    public void letterTypedAfterASwipeStartsANewWord() {
        swipe("retour");
        type("a");
        assertEquals("Retour a", text());
    }

    @Test
    public void pickedSuggestionReplacesTheSwipedWord() {
        swipe("bonjour");
        swipe("monde", "monte");
        pick("monte");
        assertEquals("Bonjour monte ", text());
        assertTrue(bonuses.toString(), bonuses.contains("monte+"));
        type(".");
        assertEquals("the automatic space makes way for the full stop", "Bonjour monte.", text());
    }

    @Test
    public void cursorBackOnASwipedWordOffersItsAlternatives() {
        swipe("monde", "monte");
        swipe("entier");
        moveCursor(3, 3);
        assertEquals(new java.util.HashSet<>(Arrays.asList("Monde", "Monte")), new java.util.HashSet<>(suggestions()));
        pick("Monte");
        assertEquals("Monte entier", text());
    }

    // What the gestures teach

    @Test
    public void swipeLeftAloneIsLearnedAsKept() {
        swipe("bonjour");
        swipe("monde");
        assertEquals(Arrays.asList("bonjour kept"), engine.learned);
        typing.flushLog();
        assertEquals(Arrays.asList("bonjour kept", "monde kept"), engine.learned);
    }

    @Test
    public void swipeReplacedFromTheBarIsLearnedAsCorrected() {
        swipe("monde", "monte");
        pick("Monte");
        assertEquals(Arrays.asList("monte corrected"), engine.learned);
    }

    @Test
    public void swipeErasedThenRewrittenIsLearnedAsTheNewWord() {
        swipe("bonjour");
        swipe("monde");
        backspace();
        swipe("monte");
        typing.flushLog();
        assertEquals(Arrays.asList("bonjour kept", "monte corrected", "monte kept"), engine.learned);
    }

    @Test
    public void incognitoFieldTeachesNothing() {
        open(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        swipe("bonjour");
        type(" secret ");
        typing.flushLog();
        assertEquals("Bonjour secret ", text());
        assertEquals(new ArrayList<>(), engine.learned);
        assertEquals(new ArrayList<>(), bonuses);
    }

    @Test
    public void incognitoCorrectionsTeachNothing() {
        open(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        swipe("monde", "monte");
        pick("Monte");
        swipe("lune");
        backspace();
        assertEquals("Monte ", text());
        assertEquals(new ArrayList<>(), bonuses);
    }

    @Test
    public void incognitoGesturesAreNotLearnedInTheNextField() {
        prefs.setGestureLog(true);
        open(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        swipe("secret");
        backspace();
        swipe("cache");
        field.text.clear();  // another field, with its own text
        open(InputType.TYPE_CLASS_TEXT, 0);
        swipe("bonjour");
        typing.flushLog();
        assertEquals(Arrays.asList("bonjour kept"), engine.learned);
        String log = gestureLog();
        assertTrue(log, log.contains("bonjour"));
        assertFalse(log, log.contains("secret") || log.contains("cache"));
    }

    @Test
    public void gesturesOfANormalFieldAreStillLearnedWhenAnIncognitoOneOpens() {
        swipe("bonjour");
        open(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        assertEquals(Arrays.asList("bonjour kept"), engine.learned);
    }

    @Test
    public void textCopiedInIncognitoIsNotRecordedLater() {
        ClipboardStore store = ClipboardStore.get(context);
        copy("secret");
        store.captureFromSystem(context, true);  // what the service does when the clipboard changes
        open(InputType.TYPE_CLASS_TEXT, 0);
        assertEquals(0, store.getEntries().size());
        copy("public");
        store.captureFromSystem(context, false);
        assertEquals("public", store.getEntries().get(0).text);
    }

    private void copy(String s) {
        context.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("", s));
    }

    private String gestureLog() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            GestureLog.get(context).exportTo(out);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    public void passwordFieldIgnoresSwipesAndSuggestions() {
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 0);
        engine.completions("deja");
        engine.accents.put("deja", "déjà");
        swipe("bonjour");
        type("deja ");
        assertEquals("deja ", text());
        assertFalse(suggestions().contains("deja"));
        assertEquals(new ArrayList<>(), bonuses);
    }

    // A sign slid onto the space bar

    private void slideSign(String sign, boolean maybeWord, String... candidates) {
        engine.nextSwipe(candidates);
        typing.onSignSlid(sign, maybeWord);
        settle();
    }

    @Test
    public void signThatMayHaveBeenAWordOffersTheWord() {
        type("une ");
        slideSign("3", true, "évolution", "évolutions");
        assertEquals("une 3", text());
        pick("évolution");
        assertEquals("une évolution ", text());
        assertTrue(bonuses.toString(), bonuses.contains("évolution+"));
    }

    @Test
    public void wordInsteadOfTheSignAtTheStartIsCapitalized() {
        slideSign("3", true, "évolution");
        pick("Évolution");
        assertEquals("Évolution ", text());
    }

    @Test
    public void plainSignOffersNothing() {
        type("super");
        slideSign("!", false, "super");
        assertEquals("super !", text().replace('\u00A0', ' ').replace('\u202F', ' '));
        assertEquals(new ArrayList<>(), suggestions());
        slideSign("!", true, "vite");
        pick("Vite");
        assertTrue(text(), text().endsWith("! Vite "));
    }

    @Test
    public void typingOnForgetsTheWordInsteadOfTheSign() {
        slideSign("3", true, "évolution");
        type("4");
        engine.nextWords("jours");
        type(" ");
        pick("jours");
        assertEquals("34 jours ", text());
    }

    // The selection

    @Test
    public void selectionGetsMarksAndStaysSelected() {
        type("un mot");
        moveCursor(3, 6);
        pick("*bold*");
        assertEquals("un *mot*", text());
        assertEquals(3, Selection.getSelectionStart(field.text));
        assertEquals(8, Selection.getSelectionEnd(field.text));
        pick("*bold*");
        assertEquals("un mot", text());
        moveCursor(6, 6);
        assertFalse(suggestions().contains("*bold*"));
    }

    @Test
    public void passwordSelectionOffersNothing() {
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 0);
        type("abc");
        moveCursor(0, 3);
        assertEquals(new ArrayList<>(), suggestions());
    }

    // Units

    @Test
    public void quantityTypedOrSwipedOffersItsConversion() {
        engine.completions("miles");
        type("5 miles");
        pick("→ 8,05 km");
        assertEquals("8,05 km ", text());
        type("et 6");
        swipe("pieds", "pierre");
        assertEquals("8,05 km et 6 pieds", text());
        pick("→ 1,83 m");
        assertEquals("8,05 km et 1,83 m ", text());
    }

    // Statistics

    @Test
    public void onlyKeptSwipesAreCounted() {
        swipe("bonjour");
        swipe("monde");
        backspace();
        swipe("lune", "dune");
        pick("dune");
        typing.flushLog();
        assertEquals(2, io.github.dizi0.gliss.prefs.TypingStats.read(prefs).words);
        open(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        swipe("anticonstitutionnellement");
        typing.flushLog();
        assertEquals("bonjour", io.github.dizi0.gliss.prefs.TypingStats.read(prefs).longest);
    }

    // Typing key by key

    @Test
    public void missingAccentsAreAddedAtTheEndOfTheWord() {
        engine.accents.put("deja", "déjà");
        type("deja ");
        assertEquals("déjà ", text());
    }

    @Test
    public void autoCorrectionIsUndoneByBackspace() {
        engine.unknown.add("znsemble");
        engine.corrections.put("znsemble", "ensemble");
        type("znsemble ");
        assertEquals("ensemble ", text());
        backspace();
        assertEquals("znsemble", text());
        type(" ");
        assertEquals("not corrected twice", "znsemble ", text());
    }

    @Test
    public void autoCorrectionIsWorkedOutBeforeTheSpace() {
        engine.unknown.add("znsemble");
        engine.corrections.put("znsemble", "ensemble");
        type("tous znsemble");
        assertTrue(engine.prepared.toString(), engine.prepared.contains("znsemble after tous"));
        type(" ");
        assertEquals("the same question", "znsemble after tous", engine.corrected);
        assertEquals("tous ensemble ", text());
    }

    @Test
    public void secondSpaceBecomesAFullStop() {
        type("mot");
        key(QwertyLayoutModel.KEYCODE_SPACE);
        fastKey(QwertyLayoutModel.KEYCODE_SPACE);
        assertEquals("mot. ", text());
        assertTrue("next word starts a sentence", keyboard.isShifted());
    }

    @Test
    public void unknownWordCanBeAddedToTheDictionary() {
        engine.unknown.add("gliss");
        type("gliss ");
        pick("+ Add “gliss”");
        assertEquals(Arrays.asList("gliss"), new UserDictionaryStore(context).getWords());
        assertEquals("gliss ", text());
    }

    @Test
    public void enterPerformsTheFieldsAction() {
        open(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH);
        type("mot");
        key(QwertyLayoutModel.KEYCODE_ENTER);
        assertEquals(Arrays.asList(EditorInfo.IME_ACTION_SEARCH), field.actions);
        assertEquals("mot", text());
    }

    // Selection, snippets, clipboard, emoji, dictation

    @Test
    public void erasedSelectionCanBeRestored() {
        type("un deux");
        moveCursor(0, 7);
        backspace();
        assertEquals("", text());
        pick("↶ Restore “un deux”");
        assertEquals("un deux", text());
    }

    @Test
    public void shiftCyclesTheCaseOfTheSelection() {
        type("mot");
        moveCursor(0, 3);
        key(QwertyLayoutModel.KEYCODE_SHIFT);
        assertEquals("Mot", text());
        key(QwertyLayoutModel.KEYCODE_SHIFT);
        assertEquals("MOT", text());
    }

    @Test
    public void symbolSnippetReplacesItsTrigger() {
        TextShortcutsStore.get(context).add("@@", "moi@example.org");
        type("@@");
        pick("moi@example.org");
        assertEquals("moi@example.org ", text());
    }

    @Test
    public void copiedTextIsOfferedInAnEmptyField() {
        ClipboardStore.get(context).recordClip("du texte");
        open(InputType.TYPE_CLASS_TEXT, 0);
        pick("Paste “du texte”");
        assertEquals("du texte", text());
    }

    @Test
    public void longPressOffersToDeleteTheWordButNotAChip() {
        swipe("monde", "monte");
        typing.onCandidateLongPressed(1, "monte");
        assertEquals(Arrays.asList("Remove “monte” from dictionary"), suggestions());
        typing.onCandidateLongPressed(0, "Remove “monte” from dictionary");
        assertEquals(Arrays.asList("Remove “monte” from dictionary"), suggestions());
    }

    @Test
    public void emojiSearchKeepsTheKeysToItself() {
        type("ok");
        typing.startEmojiSearch();
        type("chat");
        backspace();
        assertEquals("ok", text());
        typing.onCandidateSelected(0, "🐱");
        assertEquals("ok🐱", text());
        key(QwertyLayoutModel.KEYCODE_SPACE);  // closes the search
        type("a");
        assertEquals("ok🐱a", text());
    }

    @Test
    public void dictatedTextIsSpacedFromTheWordBefore() {
        swipe("bonjour");
        typing.onVoiceText("tout le monde");
        assertEquals("Bonjour tout le monde", text());
    }

    // Capitals of the suggestions

    @Test
    public void suggestionsOfASwipeAreWrittenAsInTheText() {
        swipe("bonjour", "bonsoir");
        assertTrue(suggestions().toString(), suggestions().containsAll(Arrays.asList("Bonjour", "Bonsoir")));
        pick("Bonsoir");
        assertEquals("Bonsoir ", text());
        assertTrue("learned as in the dictionary", engine.learned.toString().contains("bonsoir corrected")
                || bonuses.contains("bonsoir+"));
        swipe("monde", "monte");
        assertTrue("no capital inside a sentence", suggestions().containsAll(Arrays.asList("monde", "monte")));
    }

    @Test
    public void shiftGivesTheNextSwipeAndItsSuggestionsACapital() {
        type("a ");
        key(QwertyLayoutModel.KEYCODE_SHIFT);
        swipe("marie", "mairie");
        assertEquals("a Marie", text());
        pick("Mairie");
        assertEquals("the capital asked for stays", "a Mairie ", text());
    }

    @Test
    public void completionsKeepTheCapitalsTyped() {
        engine.completions("bonjour", "bonsoir");
        key('B');
        assertEquals("sentence start", "B", text());
        assertTrue(suggestions().toString(), suggestions().containsAll(Arrays.asList("Bonjour", "Bonsoir")));
        pick("Bonjour");
        assertEquals("Bonjour ", text());
        key('b');
        assertTrue(suggestions().toString(), suggestions().containsAll(Arrays.asList("bonjour", "bonsoir")));
    }

    @Test
    public void nextWordsFollowTheShiftKey() {
        engine.nextWords("demain", "vendredi");
        type("a ");
        assertTrue(suggestions().toString(), suggestions().contains("demain"));
        key(QwertyLayoutModel.KEYCODE_SHIFT);
        assertTrue(suggestions().toString(), suggestions().contains("Demain"));
        pick("Demain");
        assertEquals("a Demain ", text());
    }

    @Test
    public void shiftAfterASwipeKeepsItsSuggestionsOnShow() {
        engine.nextWords("demain");
        type("a ");
        swipe("monde", "monte");
        key(QwertyLayoutModel.KEYCODE_SHIFT);
        assertFalse(suggestions().toString(), suggestions().contains("Demain"));
        assertTrue(suggestions().toString(), suggestions().contains("monte"));
    }

    // Arabic

    @Test
    public void swipesAfterArabicPunctuationGetTheirSpace() {
        prefs.setLanguageEnabled(io.github.dizi0.gliss.prefs.Language.AR_SA, true);
        prefs.setActiveId("ar-SA");
        swipe("نعم");
        key('،');
        swipe("شكرا");
        key('؟');
        swipe("مرحبا");
        assertEquals("نعم، شكرا؟ مرحبا", text());
    }

    // Gestures on Backspace and Space

    private void set(String text) {
        field.text.replace(0, field.text.length(), text);
        moveCursor(text.length(), text.length());
    }

    private String selected() {
        return field.text.subSequence(cursor(), Selection.getSelectionEnd(field.text)).toString();
    }

    private void touch(int action, float x, float y, long ms) {
        ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms));
        long now = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent e = android.view.MotionEvent.obtain(now, now, action, x, y, 0);
        keyboard.onTouchEvent(e);
        e.recycle();
        settle();
    }

    private QwertyLayoutModel.KeySpec laidOut(int code) {
        keyboard.setKeyActionListener(typing);
        keyboard.layout(0, 0, 1080, 720);
        for (QwertyLayoutModel.KeySpec k : keyboard.getLayoutModel().getKeys()) {
            if (k.code == code) return k;
        }
        throw new AssertionError("no key " + code);
    }

    @Test
    public void pullingBackspaceSelectsWordsThenErasesThem() {
        set("je t'envoie l'adresse demain");
        typing.onErasePull(1);
        settle();
        assertEquals("demain", selected());
        typing.onErasePull(3);
        settle();
        assertEquals("t'envoie l'adresse demain", selected());
        typing.onErasePull(2);
        settle();
        String gone = selected();
        assertEquals("l'adresse demain", gone);
        typing.onErasePullEnd(true);
        settle();
        assertEquals("je t'envoie l'adresse demain", field.text + gone);
        assertTrue(suggestions().toString(), !suggestions().isEmpty());  // the Restore chip
        typing.onCandidateSelected(0, suggestions().get(0));
        settle();
        assertEquals("je t'envoie l'adresse demain", field.text.toString());
    }

    @Test
    public void pullingBackspaceBackOrCancellingErasesNothing() {
        set("un deux trois");
        typing.onErasePull(2);
        typing.onErasePull(0);
        typing.onErasePullEnd(true);
        settle();
        assertEquals("un deux trois", field.text.toString());
        assertEquals(13, cursor());
        typing.onErasePull(2);
        typing.onErasePullEnd(false);
        settle();
        assertEquals("un deux trois", field.text.toString());
        assertEquals(13, Selection.getSelectionEnd(field.text));
    }

    @Test
    public void pullingBackspaceTakesTheSelectionTooAndStopsAtTheStart() {
        set("un deux trois");
        moveCursor(8, 13);
        typing.onErasePull(1);
        typing.onErasePullEnd(true);
        settle();
        assertEquals("un ", field.text.toString());
        typing.onErasePull(9);
        typing.onErasePullEnd(true);
        settle();
        assertEquals("", field.text.toString());
    }

    @Test
    public void backspacePulledWithTheFinger() {
        QwertyLayoutModel.KeySpec k = laidOut(QwertyLayoutModel.KEYCODE_BACKSPACE);
        float d = context.getResources().getDisplayMetrics().density;
        set("un deux trois");
        touch(android.view.MotionEvent.ACTION_DOWN, k.centerX(), k.centerY(), 0);
        touch(android.view.MotionEvent.ACTION_MOVE, k.centerX() - 20 * d, k.centerY(), 40);
        assertEquals("trois", selected());
        touch(android.view.MotionEvent.ACTION_MOVE, k.centerX() - 45 * d, k.centerY(), 40);
        assertEquals("deux trois", selected());
        touch(android.view.MotionEvent.ACTION_UP, k.centerX() - 45 * d, k.centerY(), 40);
        assertEquals("un ", field.text.toString());
        // A plain tap still erases one letter.
        touch(android.view.MotionEvent.ACTION_DOWN, k.centerX(), k.centerY(), 2000);
        touch(android.view.MotionEvent.ACTION_UP, k.centerX(), k.centerY(), 40);
        assertEquals("un", field.text.toString());
    }

    @Test
    public void spaceSlidUpOrDownChangesLine() {
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0);
        QwertyLayoutModel.KeySpec k = laidOut(QwertyLayoutModel.KEYCODE_SPACE);
        float d = context.getResources().getDisplayMetrics().density;
        set("un\ndeux\ntrois");
        moveCursor(5, 5);
        touch(android.view.MotionEvent.ACTION_DOWN, k.centerX(), k.centerY(), 0);
        touch(android.view.MotionEvent.ACTION_MOVE, k.centerX(), k.centerY() - 60 * d, 60);
        assertEquals(Arrays.asList(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP), field.keys);
        touch(android.view.MotionEvent.ACTION_MOVE, k.centerX(), k.centerY() - 27 * d, 60);
        assertEquals(KeyEvent.KEYCODE_DPAD_DOWN, (int) field.keys.get(2));
        touch(android.view.MotionEvent.ACTION_UP, k.centerX(), k.centerY() - 27 * d, 60);
        assertEquals("un\ndeux\ntrois", field.text.toString());  // no space typed
        // A sideways slide along the thumb's arc stays on its line.
        field.keys.clear();
        touch(android.view.MotionEvent.ACTION_DOWN, k.centerX(), k.centerY(), 2000);
        for (int i = 1; i <= 5; i++) {
            touch(android.view.MotionEvent.ACTION_MOVE, k.centerX() - i * 14 * d, k.centerY() - i * 8 * d, 30);
        }
        touch(android.view.MotionEvent.ACTION_UP, k.centerX() - 70 * d, k.centerY() - 40 * d, 30);
        assertTrue(field.keys.toString(), field.keys.isEmpty());
        assertTrue(cursor() < 5);
    }

    @Test
    public void lineMovesNeverLeaveTheField() {
        set("une ligne");
        typing.onCursorLine(-1);  // a single-line field
        open(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0);
        moveCursor(9, 9);
        typing.onCursorLine(1);   // already at the end
        moveCursor(0, 0);
        typing.onCursorLine(-1);  // already at the start
        assertTrue(field.keys.toString(), field.keys.isEmpty());
    }

    // E-mail addresses

    private static final int EMAIL = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;

    @Test
    public void theBarOffersTheRestOfAnAddress() {
        open(EMAIL, 0);
        assertFalse(keyboard.isShifted());
        type("jean@");
        assertEquals("@gmail.com", suggestions().get(0));
        type("o");
        assertEquals("@outlook.fr", suggestions().get(1));  // the best of three is in the middle
        pick("@orange.fr");
        assertEquals("jean@orange.fr", text());
        assertFalse(suggestions().toString(), suggestions().contains("@orange.fr"));
        key(QwertyLayoutModel.KEYCODE_ENTER);
        assertFalse(bonuses.toString(), bonuses.contains("fr+"));
    }

    @Test
    public void erasingInAnAddressBringsTheOffersBack() {
        open(EMAIL, 0);
        type("jean@gx");
        assertTrue(suggestions().toString(), suggestions().isEmpty());
        backspace();
        assertEquals("@gmail.com", suggestions().get(0));
        backspace();
        assertTrue(suggestions().contains("@icloud.com"));
        backspace();
        assertFalse(suggestions().contains("@gmail.com"));
    }

    @Test
    public void anAddressInAMessageIsNotCorrected() {
        engine.accents.put("andre", "André");
        engine.unknown.add("gmial");
        engine.corrections.put("gmial", "génial");
        type("andre@gmial.com ");
        assertEquals("andre@gmial.com ", text());
        type("andre ");
        assertTrue(text(), text().endsWith("André "));
    }

    @Test
    public void aMentionIsNotAnAddress() {
        type("@");
        assertFalse(suggestions().contains("@gmail.com"));
    }

    @Test
    public void loginsStayOverTheWordsUntilTheyAreTakenBack() {
        engine.completions("jeune");
        TextView login = new TextView(context);
        bar.setAutofill(java.util.Collections.singletonList(login), null);
        type("je");
        View row = (View) login.getParent().getParent();
        assertEquals(View.VISIBLE, row.getVisibility());
        bar.setLivePreviewText("mot");
        assertEquals(View.GONE, row.getVisibility());
        bar.setLivePreviewText(null);
        assertEquals(View.VISIBLE, row.getVisibility());
        bar.setAutofill(new ArrayList<>(), null);
        assertEquals(View.GONE, row.getVisibility());
        assertTrue(suggestions().contains("jeune"));
    }
}
