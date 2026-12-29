package io.github.dizi0.gliss.engine;

import android.util.Log;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import java.util.ArrayList;
import java.util.List;

/**
 * JNI bridge to libgliss_native.so (C++17 DtwDecoder, arm64-v8a / x86_64).
 * The dictionary is handed over as raw UTF-8 TSV (no per-word Java objects).
 */
public final class NativeDtwBridge {
    private static final String TAG = "GlissNative";
    private static final boolean LOADED;

    static {
        boolean ok;
        try {
            System.loadLibrary("gliss_native");
            ok = true;
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "libgliss_native.so missing for this ABI", e);
            ok = false;
        }
        LOADED = ok;
    }

    public static boolean isNativeLoaded() {
        return LOADED;
    }

    private long handle;

    public NativeDtwBridge() {
        if (LOADED) {
            this.handle = nativeCreate();
        }
    }

    /**
     * @param tsvBytes "word\tweight[\tclitics]" lines; "#lang\tfr" directive lines switch the language
     *                 of the following words (French enables elisions: cest → c'est, lami → l'ami);
     *                 "#bigrams" starts "prev\tword\tweight" context lines.
     */
    private volatile float[] layoutSnapshot;

    /** Key centres as decoded: x[n], y[n] (NaN when absent), key width (see KeyAlphabet); null before any layout. */
    public float[] layoutSnapshot() {
        return layoutSnapshot;
    }

    public void loadTsvUtf8(byte[] tsvBytes) {
        if (handle == 0L || tsvBytes == null) return;
        nativeLoadTsvUtf8(handle, tsvBytes, new String[0]);
    }

    /** Replaces the personal words, leaving the dictionary itself as it is. */
    public void setCustomWords(List<String> words) {
        if (handle != 0L) nativeSetCustomWords(handle, words.toArray(new String[0]));
    }

    /** The parsed dictionary as a file, quick to read back; {@code stamp} identifies its source. */
    public boolean saveDictionary(String path, long stamp) {
        return handle != 0L && nativeSaveDictionary(handle, path, stamp);
    }

    /** False when there is no such file, or it is damaged or has another stamp. */
    public boolean loadDictionary(String path, long stamp) {
        return handle != 0L && nativeLoadDictionary(handle, path, stamp);
    }

    /** Takes the dictionary and personal words of {@code other}, which gets the current ones. */
    public void swapDictionary(NativeDtwBridge other) {
        if (handle != 0L && other.handle != 0L) nativeSwapDictionary(handle, other.handle);
    }

    /** The keys as {@link #applyLayout} takes them; null without letters (symbols page). */
    public static float[] snapshot(QwertyLayoutModel layout) {
        if (layout == null) return null;
        float[] kx = new float[KeyAlphabet.SIZE];
        float[] ky = new float[KeyAlphabet.SIZE];
        boolean[] hk = new boolean[KeyAlphabet.SIZE];
        float widthSum = 0f;
        int letterCount = 0;
        int n = KeyAlphabet.LATIN;
        List<QwertyLayoutModel.KeySpec> keys = layout.getKeys();
        for (int i = 0; i < keys.size(); i++) {
            QwertyLayoutModel.KeySpec k = keys.get(i);
            int idx = KeyAlphabet.index(k.code);
            if (idx >= 0 && !hk[idx] && (k.code < 'A' || k.code > 'Z')) {
                if (idx >= KeyAlphabet.LATIN) n = KeyAlphabet.SIZE;
                kx[idx] = k.centerX();
                ky[idx] = k.centerY();
                hk[idx] = true;
                widthSum += (k.right - k.left);
                letterCount++;
            }
        }
        if (letterCount == 0) return null;
        float kw = widthSum / letterCount;
        float[] snap = new float[2 * n + 1];
        for (int i = 0; i < n; i++) {
            snap[i] = hk[i] ? kx[i] : Float.NaN;
            snap[n + i] = hk[i] ? ky[i] : Float.NaN;
        }
        snap[2 * n] = kw;
        return snap;
    }

    public void applyLayout(float[] snapshot) {
        if (handle == 0L || KeyAlphabet.snapshotKeys(snapshot) == 0) return;
        applySnapshot(snapshot);
        layoutSnapshot = snapshot;
    }

    /** @param context previous word, "" at the start of a sentence */
    public List<SwipeEngine.CandidateItem> decode(float[] rawX, float[] rawY, int pointCount, int maxResults,
                                                  String context) {
        if (handle == 0L) return new ArrayList<>(0);
        float[] scores = new float[maxResults];
        String[] words = nativeDecode(handle, rawX, rawY, pointCount, maxResults, nn(context), scores);
        return toItems(words, scores);
    }

    public List<SwipeEngine.CandidateItem> predictPrefix(String prefix, int maxResults, String context) {
        if (handle == 0L || prefix == null || prefix.isEmpty()) return new ArrayList<>(0);
        float[] scores = new float[maxResults];
        String[] words = nativePredictPrefix(handle, prefix, maxResults, nn(context), scores);
        return toItems(words, scores);
    }

    /** The words written with exactly the letters of {@code typed}, accents aside, best first. */
    public List<SwipeEngine.CandidateItem> spelledAs(String typed, String context) {
        if (handle == 0L || typed == null || typed.isEmpty()) return new ArrayList<>(0);
        float[] scores = new float[40];
        String[] words = nativeSpelledAs(handle, typed, nn(context), scores);
        return toItems(words, scores);
    }

    /** The word an unknown typed word was meant to be, or null when none stands out. */
    public String autoCorrect(String typed, String context) {
        if (handle == 0L || typed == null || typed.isEmpty()) return null;
        String w = nativeAutoCorrect(handle, typed, nn(context));
        return w == null || w.isEmpty() ? null : w;
    }

    public List<SwipeEngine.CandidateItem> predictNext(String context, int maxResults) {
        if (handle == 0L) return new ArrayList<>(0);
        float[] scores = new float[maxResults];
        String[] words = nativePredictNext(handle, nn(context), maxResults, scores);
        return toItems(words, scores);
    }

    private static String nn(String s) {
        return s != null ? s : "";
    }

    private static List<SwipeEngine.CandidateItem> toItems(String[] words, float[] scores) {
        List<SwipeEngine.CandidateItem> out = new ArrayList<>(words.length);
        for (int i = 0; i < words.length; i++) {
            out.add(new SwipeEngine.CandidateItem(words[i], scores[i]));
        }
        return out;
    }

    public void setUserBonus(String prev, String word, float bonus) {
        if (handle == 0L || word == null) return;
        nativeSetUserBonus(handle, nn(prev), word, bonus);
    }

    /**
     * Remembers a resolved gesture (see DtwDecoder::learnTrace), measured on the layout it was
     * drawn on ({@link #layoutSnapshot()} format); the current layout is restored afterwards.
     */
    public void learnTrace(float[] layout, float[] xs, float[] ys, String word, boolean corrected) {
        if (handle == 0L || KeyAlphabet.snapshotKeys(layout) == 0 || xs == null || ys == null || word == null) return;
        applySnapshot(layout);
        nativeLearnTrace(handle, xs, ys, word, corrected);
        float[] current = layoutSnapshot;
        if (current != null) applySnapshot(current);
    }

    private void applySnapshot(float[] snap) {
        int n = KeyAlphabet.snapshotKeys(snap);
        float[] kx = new float[n];
        float[] ky = new float[n];
        boolean[] hk = new boolean[n];
        for (int i = 0; i < n; i++) {
            hk[i] = !Float.isNaN(snap[i]) && !Float.isNaN(snap[n + i]);
            kx[i] = hk[i] ? snap[i] : 0f;
            ky[i] = hk[i] ? snap[n + i] : 0f;
        }
        nativeUpdateLayout(handle, kx, ky, hk, snap[2 * n]);
    }

    public int nextCharMask(String prefix) {
        if (handle == 0L || prefix == null || prefix.isEmpty()) return 0;
        return nativeNextCharMask(handle, prefix);
    }

    public boolean hasWord(String word) {
        return handle == 0L || word == null || nativeHasWord(handle, word);
    }

    public byte[] exportTraceMemory() {
        return handle != 0L ? nativeExportTraceMemory(handle) : new byte[0];
    }

    public void importTraceMemory(byte[] utf8) {
        if (handle != 0L && utf8 != null) nativeImportTraceMemory(handle, utf8);
    }

    public void clearUserBonuses() {
        if (handle != 0L) nativeClearUserBonuses(handle);
    }

    public void destroy() {
        if (handle != 0L) {
            nativeDestroy(handle);
            handle = 0L;
        }
    }

    private static native long nativeCreate();
    private static native void nativeDestroy(long handle);
    private static native void nativeLoadTsvUtf8(long handle, byte[] tsvBytes, String[] customWords);
    private static native void nativeSetCustomWords(long handle, String[] words);
    private static native boolean nativeSaveDictionary(long handle, String path, long stamp);
    private static native boolean nativeLoadDictionary(long handle, String path, long stamp);
    private static native void nativeSwapDictionary(long handle, long other);
    private static native String[] nativeSpelledAs(long handle, String typed, String context, float[] outScores);
    private static native void nativeUpdateLayout(long handle, float[] keyX, float[] keyY, boolean[] hasKey, float keyWidthPx);
    private static native String[] nativeDecode(long handle, float[] rawX, float[] rawY, int pointCount, int maxResults,
                                                String context, float[] outScores);
    private static native String[] nativePredictPrefix(long handle, String prefix, int maxResults, String context,
                                                       float[] outScores);
    private static native String nativeAutoCorrect(long handle, String typed, String context);
    private static native String[] nativePredictNext(long handle, String context, int maxResults, float[] outScores);
    private static native void nativeSetUserBonus(long handle, String prev, String word, float bonus);
    private static native void nativeClearUserBonuses(long handle);
    private static native void nativeLearnTrace(long handle, float[] rawX, float[] rawY, String word, boolean corrected);
    private static native byte[] nativeExportTraceMemory(long handle);
    private static native int nativeNextCharMask(long handle, String prefix);

    private static native boolean nativeHasWord(long handle, String word);
    private static native void nativeImportTraceMemory(long handle, byte[] utf8);
}
