package io.github.dizi0.gliss.engine;

import android.content.Context;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;
import io.github.dizi0.gliss.prefs.UserHistory;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Thread-safe SwipeEngine backed by libgliss_native.so (C++17): gesture decoding with French
 * elisions and bigram context, live mid-swipe preview, tap prefix completions, next-word
 * suggestions.
 *
 * Two locks: {@code this} guards the touch buffers (taken by the UI thread on every move event,
 * so it is only held for copies), {@link #nativeLock} guards the native decoder (decode, reload,
 * layout), so a slow decode never blocks the finger.
 */
public final class NativeSwipeEngine implements SwipeEngine, UserHistory.Listener {

    private static final int MAX_TRACE_POINTS = 2048;
    private static final int MAX_CANDIDATES = 6;
    /** Points closer than this to the previous one add nothing but cost (120-240 Hz panels). */
    private static final float MIN_POINT_DIST_PX = 2.5f;

    private final Object nativeLock = new Object();
    private final NativeDtwBridge nativeBridge = new NativeDtwBridge();
    private final float[] traceX = new float[MAX_TRACE_POINTS];
    private final float[] traceY = new float[MAX_TRACE_POINTS];
    private int traceCount;
    private float minDist = MIN_POINT_DIST_PX;

    private float[] completedX = new float[0];
    private float[] completedY = new float[0];
    private int completedCount;
    private volatile String currentTapPrefix = "";
    private volatile String context = "";
    private String loadedKey;
    private volatile KeyboardPreferences.LanguageMode loadedLanguage;
    private UserHistory history;
    private TraceMemoryStore traceMemory;

    public static NativeSwipeEngine createFromAssets(Context context) {
        NativeSwipeEngine engine = new NativeSwipeEngine();
        engine.reloadFromAssets(context);
        engine.history = UserHistory.get(context);
        engine.history.addListener(engine);
        engine.history.replayTo(engine);
        for (String bw : new UserDictionaryStore(context).getBlockedWords()) {
            engine.onUserBonus("", bw, -100f);
        }
        engine.traceMemory = new TraceMemoryStore(context);
        synchronized (engine.nativeLock) {
            engine.traceMemory.load(engine.nativeBridge, engine.nativeLock);
        }
        return engine;
    }

    public void reloadFromAssets(Context context) {
        reloadFromAssets(context, false);
    }

    /**
     * (Re)loads the dictionary for the user's current writing language. Skips the reload when
     * neither the language nor the personal dictionary changed (cheap to call on every prefs change).
     */
    public void reloadFromAssets(Context context, boolean force) {
        KeyboardPreferences.LanguageMode mode = new KeyboardPreferences(context).getLanguageMode();
        List<String> custom = new UserDictionaryStore(context).getWords();
        String key = mode.name() + "|" + custom.hashCode() + "|" + custom.size();
        synchronized (nativeLock) {
            if (!force && key.equals(loadedKey)) {
                return;
            }
        }
        // Read asset bytes outside nativeLock so active gesture decodes aren't blocked by I/O.
        byte[] raw = AssetLexiconLoader.readLanguageBytes(context, mode);
        if (raw == null) return;
        synchronized (nativeLock) {
            if (!force && key.equals(loadedKey)) {
                return;
            }
            nativeBridge.loadTsvUtf8(raw, custom);
            loadedKey = key;
            loadedLanguage = mode;
        }
    }

    public KeyboardPreferences.LanguageMode getLoadedLanguage() {
        return loadedLanguage;
    }

    @Override
    public float[] layoutSnapshot() {
        return nativeBridge.layoutSnapshot();
    }

    @Override
    public String languageTag() {
        KeyboardPreferences.LanguageMode m = loadedLanguage;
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
        synchronized (nativeLock) {
            nativeBridge.updateLayout(layoutModel);
        }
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
        float[] snapX;
        float[] snapY;
        synchronized (this) {
            if (traceCount < 4) {
                return null;
            }
            snapX = Arrays.copyOf(traceX, traceCount);
            snapY = Arrays.copyOf(traceY, traceCount);
        }
        List<CandidateItem> top;
        synchronized (nativeLock) {
            top = nativeBridge.decode(snapX, snapY, snapX.length, 1, context);
        }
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
            synchronized (nativeLock) {
                return nativeBridge.predictPrefix(p, MAX_CANDIDATES, context);
            }
        }
        float[] x;
        float[] y;
        int n;
        synchronized (this) {
            if (completedCount < 2) {
                return Collections.emptyList();
            }
            x = completedX;
            y = completedY;
            n = completedCount;
        }
        synchronized (nativeLock) {
            return nativeBridge.decode(x, y, n, MAX_CANDIDATES, context);
        }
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
        List<CandidateItem> words;
        synchronized (nativeLock) {
            words = nativeBridge.predictPrefix(typed, 40, context);
        }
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
        synchronized (nativeLock) {
            return nativeBridge.predictNext(context, maxResults);
        }
    }

    @Override
    public void blockWord(String word) {
        if (word == null || word.isEmpty()) return;
        onUserBonus("", word.toLowerCase(java.util.Locale.ROOT), -100f);
    }

    @Override
    public void unblockWord(String word) {
        if (word == null || word.isEmpty()) return;
        onUserBonus("", word.toLowerCase(java.util.Locale.ROOT), 0f);
    }

    @Override
    public void onUserBonus(String prev, String word, float bonus) {
        synchronized (nativeLock) {
            nativeBridge.setUserBonus(prev, word, bonus);
        }
    }

    @Override
    public void onUserHistoryCleared() {
        synchronized (nativeLock) {
            nativeBridge.clearUserBonuses();
            if (traceMemory != null) traceMemory.clear(nativeBridge);
        }
    }

    @Override
    public String autoCorrect(String typed, String previousWord) {
        synchronized (nativeLock) {
            return nativeBridge.autoCorrect(typed, previousWord);
        }
    }

    @Override
    public int nextCharMask(String prefix) {
        synchronized (nativeLock) {
            return nativeBridge.nextCharMask(prefix);
        }
    }

    @Override
    public boolean isKnownWord(String word) {
        synchronized (nativeLock) {
            return nativeBridge.hasWord(word);
        }
    }

    @Override
    public void reloadUserWords(Context context) {
        reloadFromAssets(context);
    }

    @Override
    public void learnTrace(float[] layout, float[] xs, float[] ys, String word, boolean corrected) {
        if (traceMemory == null || word == null || word.isEmpty()) return;
        synchronized (nativeLock) {
            nativeBridge.learnTrace(layout, xs, ys, word, corrected);
        }
        traceMemory.scheduleSave(nativeBridge, nativeLock);
    }

    @Override
    public void onCandidateAccepted(int index, String word) {
        currentTapPrefix = "";
    }

    @Override
    public void shutdown() {
        if (history != null) {
            history.removeListener(this);
        }
        synchronized (this) {
            traceCount = 0;
            completedCount = 0;
        }
        if (traceMemory != null) {
            traceMemory.flush(nativeBridge, nativeLock);
        }
        synchronized (nativeLock) {
            nativeBridge.destroy();
        }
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
