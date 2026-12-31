package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.TypingStats;
import java.util.ArrayList;
import java.util.List;

/**
 * Follows each swipe until its outcome is known (kept, replaced, erased then rewritten). The engine
 * then learns from the trace, and the gesture log gets a line if the user turned it on.
 *
 * The last swipe waits for its outcome; swipes erased right away wait for what the user writes
 * instead (their real intent).
 */
final class GestureJournal {

    private static final int MAX_ERASED = 4;

    private final TypingController.Host host;
    private final KeyboardPreferences prefs;
    private final GestureLog log;
    private final List<GestureLog.Record> erased = new ArrayList<>();
    private GestureLog.Record pending;
    private String source = "ime";
    private boolean privateSession;

    GestureJournal(TypingController.Host host, KeyboardPreferences prefs, GestureLog log) {
        this.host = host;
        this.prefs = prefs;
        this.log = log;
    }

    /** Tags the lines written ("ime" or "preview"). */
    void setSource(String source) {
        this.source = source;
    }

    /** Password or incognito field: nothing is learned nor written. */
    void setPrivateSession(boolean privateSession) {
        // Gestures still waiting belong to the field being left: settle them under its own rule.
        if (privateSession != this.privateSession) flush();
        this.privateSession = privateSession;
    }

    /** Writes everything pending now (the screen is going away). */
    void flush() {
        finishPending();
        flushErased();
    }

    /** {@code mm}: how far the finger went. */
    void start(SwipeEngine engine, List<SwipeEngine.CandidateItem> items, String context, float mm) {
        finishPending();
        // Captured even with the journal off: the memory of traces learns from it (emit).
        float[][] g = engine.lastGesture();
        float[] layout = engine.layoutSnapshot();
        if (g == null || layout == null) return;
        GestureLog.Record r = new GestureLog.Record();
        r.ts = System.currentTimeMillis();
        r.lang = engine.languageTag();
        r.source = source;
        r.context = context;
        r.millimetres = mm;
        r.autoWord = items.get(0).word;
        r.finalWord = r.autoWord;
        r.candidates = new String[items.size()];
        for (int i = 0; i < items.size(); i++) r.candidates[i] = items.get(i).word;
        r.layout = layout;
        r.xs = g[0];
        r.ys = g[1];
        pending = r;
    }

    /** The last swipe was erased at once: what is written next tells what it was meant to be. */
    void onSwipeErased() {
        if (pending == null) return;
        pending.outcome = "erased";
        pending.finalWord = "";
        if (erased.size() >= MAX_ERASED) emit(erased.remove(0));
        erased.add(pending);
        pending = null;
    }

    /** Another suggestion (or the same one) was picked for the last swipe. */
    void onSuggestionPicked(String word) {
        if (pending == null) return;
        pending.finalWord = word;
        pending.outcome = word.equalsIgnoreCase(pending.autoWord) ? "kept" : "picked";
    }

    /** The last swipe's word stands (kept, or replaced by a picked suggestion): write it. */
    void finishPending() {
        GestureLog.Record r = pending;
        if (r == null) return;
        pending = null;
        resolveErased(r.context, r.finalWord);
        emit(r);
    }

    void resolveErased(String context, String word) {
        if (erased.isEmpty()) return;
        for (GestureLog.Record e : erased) {
            if (e.context.equals(context)) {
                e.outcome = "retry";
                e.finalWord = word;
            }
            emit(e);
        }
        erased.clear();
    }

    void flushErased() {
        for (GestureLog.Record e : erased) emit(e);
        erased.clear();
    }

    /** A gesture's fate is known: learned from, and written to the journal if it is on. */
    private void emit(GestureLog.Record r) {
        if (r == null || privateSession) return;
        boolean known = "kept".equals(r.outcome) || "picked".equals(r.outcome) || "retry".equals(r.outcome);
        SwipeEngine engine = host.engine();
        if (known && engine != null && r.finalWord != null && !r.finalWord.isEmpty()) {
            engine.learnTrace(r.layout, r.xs, r.ys, r.finalWord, !r.finalWord.equalsIgnoreCase(r.autoWord));
        }
        // Trying the keyboard in the app is not writing; an erased swipe is counted when redone.
        if (("kept".equals(r.outcome) || "picked".equals(r.outcome)) && "ime".equals(r.source)) {
            TypingStats.add(prefs, r.finalWord, r.millimetres);
        }
        if (prefs.isGestureLog()) log.append(r);
    }
}
