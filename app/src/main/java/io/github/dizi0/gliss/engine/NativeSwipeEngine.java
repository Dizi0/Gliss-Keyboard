package io.github.dizi0.gliss.engine;

import android.content.Context;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.ime.ArabicTashkeel;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Thread-safe SwipeEngine backed by libgliss_native.so (C++17): gesture decoding with French
 * elisions and bigram context, live mid-swipe preview, tap prefix completions, next-word
 * suggestions.
 *
 * One per keyboard on screen, with its own gesture, context and keys; the dictionary and what was
 * learned are in the {@link SharedDecoder}, which says how a slow decode never blocks the UI.
 * {@code this} guards the touch buffers (taken by the UI thread on every move event, so it is
 * only held for copies).
 */
public final class NativeSwipeEngine implements SwipeEngine {

    private static final int MAX_TRACE_POINTS = 2048;
    private static final int MAX_CANDIDATES = 6;
    /** Points closer than this to the previous one add nothing but cost (120-240 Hz panels). */
    private static final float MIN_POINT_DIST_PX = 2.5f;

    private final SharedDecoder decoder;
    private volatile float[] layout;  // KeyAlphabet snapshot, null before any
    private final float[] traceX = new float[MAX_TRACE_POINTS];
    private final float[] traceY = new float[MAX_TRACE_POINTS];
    private int traceCount;
    private float minDist = MIN_POINT_DIST_PX;

    private float[] completedX = new float[0];
    private float[] completedY = new float[0];
    private int completedCount;
    private volatile String currentTapPrefix = "";
    private volatile String context = "";
    private volatile Correction prepared;
    private boolean released;

    /** An answer of autoCorrect worked out ahead. */
    private static final class Correction {
        final String typed;
        final String previousWord;
        final KeyboardPreferences.LanguageMode language;
        final String word;  // null: nothing better

        Correction(String typed, String previousWord, KeyboardPreferences.LanguageMode language, String word) {
            this.typed = typed;
            this.previousWord = previousWord;
            this.language = language;
            this.word = word;
        }
    }

    private NativeSwipeEngine(SharedDecoder decoder) {
        this.decoder = decoder;
    }

    /** Slow the first time (loads the dictionary): off the UI thread. */
    public static NativeSwipeEngine createFromAssets(Context context) {
        NativeSwipeEngine engine = new NativeSwipeEngine(SharedDecoder.acquire(context));
        engine.decoder.load();
        return engine;
    }

    /**
     * Loads the dictionary of the user's current writing language and the personal words, if they
     * changed (cheap to call on every prefs change). Off the UI thread.
     */
    public void reloadFromAssets(Context context) {
        decoder.load();
    }

    /** The learned data was replaced on disk (profile import). Off the UI thread. */
    public static void reloadLearnedData() {
        SharedDecoder.reloadLearned();
    }

    public KeyboardPreferences.LanguageMode getLoadedLanguage() {
        return decoder.loadedLanguage();
    }

    @Override
    public float[] layoutSnapshot() {
        return layout;
    }

    @Override
    public String languageTag() {
        KeyboardPreferences.LanguageMode m = decoder.loadedLanguage();
        return m != null ? m.name() : "";
    }

    @Override
    public synchronized void startSession() {
        traceCount = 0;
        completedCount = 0;
        currentTapPrefix = "";
    }

    @Override
    public synchronized void finishSession() {
        traceCount = 0;
        currentTapPrefix = "";
    }

    @Override
    public void updateKeyboardLayout(QwertyLayoutModel layoutModel) {
        float[] keys = NativeDtwBridge.snapshot(layoutModel);
        if (keys == null || Arrays.equals(keys, layout)) return;  // no letters: symbols page
        layout = keys;
        decoder.applyLayoutLater(keys);
    }

    @Override
    public void setContext(String previousWord) {
        this.context = previousWord != null ? previousWord : "";
    }

    @Override
    public synchronized boolean onTouchStart(int pointerId, float[] xs, float[] ys, int[] times) {
        traceCount = 0;
        minDist = MIN_POINT_DIST_PX;
        append(xs, ys, false);
        return true;
    }

    @Override
    public synchronized boolean onTouchMove(int pointerId, float[] xs, float[] ys, int[] times) {
        append(xs, ys, false);
        return true;
    }

    @Override
    public synchronized boolean onTouchEnd(int pointerId, float[] xs, float[] ys, int[] times) {
        append(xs, ys, true);
        if (traceCount >= 2) {
            completedX = Arrays.copyOf(traceX, traceCount);
            completedY = Arrays.copyOf(traceY, traceCount);
            completedCount = traceCount;
        } else {
            completedCount = 0;
        }
        return true;
    }

    /** The last finished gesture (for the gesture log), or null. */
    @Override
    public synchronized float[][] lastGesture() {
        return completedCount >= 2 ? new float[][]{completedX.clone(), completedY.clone()} : null;
    }

    @Override
    public String decodeLivePreview() {
        final float[] snapX;
        final float[] snapY;
        synchronized (this) {
            if (traceCount < 4) {
                return null;
            }
            snapX = Arrays.copyOf(traceX, traceCount);
            snapY = Arrays.copyOf(traceY, traceCount);
        }
        List<CandidateItem> top = decoder.decode(layout, b -> b.decode(snapX, snapY, snapX.length, 1, context));
        return top.isEmpty() ? null : top.get(0).word;
    }

    @Override
    public void updateTapPrefix(String prefix) {
        this.currentTapPrefix = prefix != null ? prefix : "";
    }

    @Override
    public List<CandidateItem> decodeCandidates(boolean isTrace) {
        if (!isTrace) {
            String p = currentTapPrefix;
            if (p.isEmpty()) return Collections.emptyList();
            return decoder.decode(layout, b -> b.predictPrefix(p, MAX_CANDIDATES, context));
        }
        final float[] x;
        final float[] y;
        final int n;
        synchronized (this) {
            if (completedCount < 2) {
                return Collections.emptyList();
            }
            x = completedX;
            y = completedY;
            n = completedCount;
        }
        return decoder.decode(layout, b -> b.decode(x, y, n, MAX_CANDIDATES, context));
    }

    @Override
    public String accentedForm(String typed) {
        if (typed == null || typed.length() < 2) return null;
        // Arabic: no hamza added behind the user's back (ان stays ان), and harakat typed on
        // purpose are kept.
        for (int i = 0; i < typed.length(); i++) {
            if (typed.charAt(i) >= 0x0600 && typed.charAt(i) <= 0x06FF) return null;
        }
        String key = fold(typed);
        List<CandidateItem> words = decoder.query(b -> b.spelledAs(typed, context));
        String best = null;
        for (CandidateItem it : words) {
            if (it.word.equalsIgnoreCase(typed)) return null;  // a word as typed: leave it
            if (best == null && fold(it.word).equals(key)) best = it.word;
        }
        return best;
    }

    private static String fold(String s) {
        String n = Normalizer.normalize(s.toLowerCase(java.util.Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) sb.append(c);
        }
        return sb.toString();
    }

    @Override
    public List<CandidateItem> predictNext(int maxResults) {
        return decoder.decode(null, b -> b.predictNext(context, maxResults));
    }

    @Override
    public void blockWord(String word) {
        if (word == null || word.isEmpty()) return;
        decoder.onUserBonus("", word.toLowerCase(java.util.Locale.ROOT), -100f);
    }

    @Override
    public void unblockWord(String word) {
        if (word == null || word.isEmpty()) return;
        decoder.onUserBonus("", word.toLowerCase(java.util.Locale.ROOT), 0f);
    }

    @Override
    public String autoCorrect(String typed, String previousWord) {
        Correction c = prepared;
        if (c != null && c.typed.equals(typed) && c.previousWord.equals(previousWord)
                && c.language == decoder.loadedLanguage()) {
            return c.word;
        }
        return decoder.query(b -> b.autoCorrect(typed, previousWord));
    }

    @Override
    public void prepareAutoCorrect(String typed, String previousWord) {
        decoder.queryLater(() -> {
            if (!typed.equals(currentTapPrefix)) return;  // already typed further
            KeyboardPreferences.LanguageMode language = decoder.loadedLanguage();
            String word = decoder.query(b -> b.autoCorrect(typed, previousWord));
            prepared = new Correction(typed, previousWord, language, word);
        });
    }

    @Override
    public int nextCharMask(String prefix) {
        return decoder.query(b -> b.nextCharMask(prefix));
    }

    @Override
    public boolean isKnownWord(String word) {
        String bare = ArabicTashkeel.stripHarakat(word);  // the dictionary has no vowel marks
        return decoder.query(b -> b.hasWord(bare));
    }

    @Override
    public void reloadUserWords(Context context) {
        reloadFromAssets(context);
    }

    @Override
    public void learnTrace(float[] layout, float[] xs, float[] ys, String word, boolean corrected) {
        if (word == null || word.isEmpty()) return;
        decoder.learnTrace(layout, xs, ys, word, corrected);
    }

    @Override
    public void onCandidateAccepted(int index, String word) {
        currentTapPrefix = "";
    }

    @Override
    public void shutdown() {
        synchronized (this) {
            traceCount = 0;
            completedCount = 0;
            if (released) return;
            released = true;
        }
        decoder.release();
    }

    private void append(float[] xs, float[] ys, boolean last) {
        if (xs == null || ys == null) return;
        int n = Math.min(xs.length, ys.length);
        for (int i = 0; i < n; i++) {
            float x = xs[i];
            float y = ys[i];
            if (traceCount > 0) {
                float dx = x - traceX[traceCount - 1];
                float dy = y - traceY[traceCount - 1];
                if (dx * dx + dy * dy < minDist * minDist) {
                    if (last && i == n - 1 && traceCount > 1) {
                        traceX[traceCount - 1] = x;  // keep the real lift-off point
                        traceY[traceCount - 1] = y;
                    }
                    continue;
                }
            }
            if (traceCount == MAX_TRACE_POINTS) {
                // Very long gesture: halve the resolution instead of dropping its end.
                int w = 0;
                for (int r = 0; r < traceCount; r += 2) {
                    traceX[w] = traceX[r];
                    traceY[w] = traceY[r];
                    w++;
                }
                traceCount = w;
                minDist *= 2f;
            }
            traceX[traceCount] = x;
            traceY[traceCount] = y;
            traceCount++;
        }
    }
}
