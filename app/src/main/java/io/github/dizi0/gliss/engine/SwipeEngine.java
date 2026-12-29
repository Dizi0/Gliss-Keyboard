package io.github.dizi0.gliss.engine;

import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import java.util.List;

/**
 * Gesture & prediction engine facade used by the IME and the settings preview.
 * The only implementation is {@link NativeSwipeEngine} (libgliss_native.so, arm64-v8a / x86_64).
 */
public interface SwipeEngine {

    final class CandidateItem {
        public final String word;
        public final float score;

        public CandidateItem(String word, float score) {
            this.word = word;
            this.score = score;
        }
    }

    void startSession();

    void finishSession();

    void updateKeyboardLayout(QwertyLayoutModel layoutModel);

    boolean onTouchStart(int pointerId, float[] xs, float[] ys, int[] times);

    boolean onTouchMove(int pointerId, float[] xs, float[] ys, int[] times);

    boolean onTouchEnd(int pointerId, float[] xs, float[] ys, int[] times);

    List<CandidateItem> decodeCandidates(boolean isTrace);

    default String decodeLivePreview() {
        return null;
    }

    default void updateTapPrefix(String prefix) {}

    /** Previous word before the cursor ("" at the start of a sentence): drives the bigram context. */
    default void setContext(String previousWord) {}

    /**
     * A word typed key by key that only lacks its accents ("deja", "ca", "tres"): the dictionary's
     * accented form, most frequent first; null if the word is fine as typed or has no such form.
     */
    default String accentedForm(String typed) {
        return null;
    }

    /**
     * Auto-correction of an unknown word typed key by key: the word it was clearly meant to be,
     * or null (keep it as typed). {@code previousWord} as {@link #setContext}.
     */
    default String autoCorrect(String typed, String previousWord) {
        return null;
    }

    /** The word being typed may need {@link #autoCorrect} at the next space: works it out ahead, in the background. */
    default void prepareAutoCorrect(String typed, String previousWord) {}

    /** Likely next words after the current context (shown when nothing is being typed). */
    default List<CandidateItem> predictNext(int maxResults) {
        return java.util.Collections.emptyList();
    }

    void onCandidateAccepted(int index, String word);

    /**
     * A gesture whose word is now known: {@code corrected} when the first suggestion was not it.
     * Feeds the memory of the user's traces. {@code layout} as {@link #layoutSnapshot()}.
     */
    /** Bitmask of 'a'..'z' (bits 0..25) that can follow {@code prefix} in the dictionary. */
    default int nextCharMask(String prefix) {
        return 0;
    }

    /** Whether the dictionary knows {@code word} (true when it cannot tell). */
    default boolean isKnownWord(String word) {
        return true;
    }

    /** The personal dictionary changed: reload (slow, call off the UI thread). */
    default void reloadUserWords(android.content.Context context) {}

    /** Suppresses a word from suggestions (personal or built-in dictionary). */
    default void blockWord(String word) {}

    /** Restores a previously blocked word in the active decoder. */
    default void unblockWord(String word) {}

    default void learnTrace(float[] layout, float[] xs, float[] ys, String word, boolean corrected) {}

    /** The last finished gesture {xs, ys} as decoded (gesture log), or null. */
    default float[][] lastGesture() {
        return null;
    }

    /** Key centres x[26], y[26] (NaN when absent) + key width (gesture log), or null. */
    default float[] layoutSnapshot() {
        return null;
    }

    /** Dictionary language ("FR", "EN", "FR_EN"...), for the gesture log. */
    default String languageTag() {
        return "";
    }

    void shutdown();
}
