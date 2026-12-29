package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.engine.SwipeEngine;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** An engine that answers what the test tells it to, and remembers what it was taught. */
final class FakeEngine implements SwipeEngine {

    final Map<String, String> accents = new HashMap<>();
    final Map<String, String> corrections = new HashMap<>();
    final Set<String> unknown = new HashSet<>();
    /** "word corrected|kept" for each learned gesture. */
    final List<String> learned = new ArrayList<>();
    final List<String> blocked = new ArrayList<>();
    final List<String> prepared = new ArrayList<>();
    String corrected;
    private volatile List<CandidateItem> swipe = new ArrayList<>();
    private volatile List<CandidateItem> completions = new ArrayList<>();
    private volatile List<CandidateItem> nextWords = new ArrayList<>();

    void nextSwipe(String... words) {
        swipe = items(words);
    }

    void completions(String... words) {
        completions = items(words);
    }

    void nextWords(String... words) {
        nextWords = items(words);
    }

    @Override public List<CandidateItem> predictNext(int max) { return new ArrayList<>(nextWords); }

    private static List<CandidateItem> items(String... words) {
        List<CandidateItem> out = new ArrayList<>();
        for (String w : words) out.add(new CandidateItem(w, 1f));
        return out;
    }

    @Override public List<CandidateItem> decodeCandidates(boolean isTrace) {
        return new ArrayList<>(isTrace ? swipe : completions);
    }

    @Override public String accentedForm(String typed) { return accents.get(typed); }
    @Override public String autoCorrect(String typed, String prev) {
        corrected = typed + " after " + prev;
        return corrections.get(typed);
    }

    @Override public void prepareAutoCorrect(String typed, String prev) { prepared.add(typed + " after " + prev); }
    @Override public boolean isKnownWord(String word) { return !unknown.contains(word); }
    @Override public void blockWord(String word) { blocked.add(word); }

    @Override public void learnTrace(float[] layout, float[] xs, float[] ys, String word, boolean corrected) {
        learned.add(word + (corrected ? " corrected" : " kept"));
    }

    @Override public float[][] lastGesture() {
        return new float[][] {{0f, 10f, 20f}, {0f, 0f, 0f}};
    }

    @Override public float[] layoutSnapshot() {
        float[] layout = new float[2 * 26 + 1];
        Arrays.fill(layout, 10f);
        return layout;
    }

    @Override public void startSession() {}
    @Override public void finishSession() {}
    @Override public void updateKeyboardLayout(QwertyLayoutModel layoutModel) {}
    @Override public boolean onTouchStart(int p, float[] x, float[] y, int[] t) { return true; }
    @Override public boolean onTouchMove(int p, float[] x, float[] y, int[] t) { return true; }
    @Override public boolean onTouchEnd(int p, float[] x, float[] y, int[] t) { return true; }
    @Override public void onCandidateAccepted(int index, String word) {}
    @Override public void shutdown() {}
}
