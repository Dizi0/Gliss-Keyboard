package io.github.dizi0.gliss.ime;

import android.content.Context;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Offline Arabic auto-diacritizer (Tashkeel / التشكيل التلقائي) backed by assets/tashkeel_ar.tsv:
 * - standalone vocalized forms for frequent MSA words
 * - bigram contextual overrides (prev<TAB>word -> vocalized)
 * - lightweight i'rab inflection after common prepositions
 */
public final class ArabicTashkeel {

    private static final Set<String> PREPOSITIONS = new HashSet<>(Arrays.asList(
            "في", "من", "على", "إلى", "عن", "حتى", "منذ", "مع", "عند", "بين", "بعد", "قبل"
    ));

    private static ArabicTashkeel instance;

    private final Context appContext;
    private volatile boolean loaded;
    private volatile boolean loading;
    private final Map<String, String> words = new HashMap<>();
    private final Map<String, String> ctxOverrides = new HashMap<>();

    public static synchronized ArabicTashkeel get(Context context) {
        if (instance == null) {
            instance = new ArabicTashkeel(context.getApplicationContext());
        }
        return instance;
    }

    private ArabicTashkeel(Context appContext) {
        this.appContext = appContext;
    }

    public void preload() {
        if (loaded || loading) return;
        loading = true;
        new Thread(this::loadSync, "GlissTashkeel").start();
    }

    private void loadSync() {
        Map<String, String> wMap = new HashMap<>(48000);
        Map<String, String> cMap = new HashMap<>(8000);
        boolean inCtx = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                appContext.getAssets().open("tashkeel_ar.tsv"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                if (line.equals("#ctx")) {
                    inCtx = true;
                    continue;
                }
                String[] cols = line.split("\t");
                if (!inCtx && cols.length >= 2) {
                    wMap.put(cols[0], cols[1]);
                } else if (inCtx && cols.length >= 3) {
                    cMap.put(cols[0] + "\t" + cols[1], cols[2]);
                }
            }
        } catch (Exception ignored) {
        }
        synchronized (this) {
            words.clear();
            words.putAll(wMap);
            ctxOverrides.clear();
            ctxOverrides.putAll(cMap);
            loaded = true;
            loading = false;
        }
    }

    public String diacritize(String prevWord, String word) {
        if (word == null || word.isEmpty() || hasHarakat(word)) {
            return word;
        }
        if (!loaded) {
            preload();
            return word;
        }
        String prevBare = stripHarakat(prevWord);
        String hit;
        synchronized (this) {
            if (!prevBare.isEmpty()) {
                hit = ctxOverrides.get(prevBare + "\t" + word);
                if (hit != null) return hit;
            }
            hit = words.get(word);
        }
        if (hit == null) return word;
        if (!prevBare.isEmpty() && PREPOSITIONS.contains(prevBare) && hit.length() >= 2) {
            char last = hit.charAt(hit.length() - 1);
            if (last == '\u064F') {
                return hit.substring(0, hit.length() - 1) + '\u0650';  // damma -> kasra
            } else if (last == '\u064C') {
                return hit.substring(0, hit.length() - 1) + '\u064D';  // dammatan -> kasratan
            }
        }
        return hit;
    }

    /** Diacritizes every Arabic word in a sentence/phrase sequentially using the preceding word as context. */
    public String diacritizeSentence(String initialPrev, String text) {
        if (text == null || text.isEmpty()) return text;
        if (!loaded) {
            preload();
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        String prev = stripHarakat(initialPrev);
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (isArabicLetterOrMark(c)) {
                int j = i + 1;
                while (j < n && isArabicLetterOrMark(text.charAt(j))) j++;
                String tok = text.substring(i, j);
                String voc = diacritize(prev, tok);
                out.append(voc);
                prev = stripHarakat(tok);
                i = j;
            } else {
                out.append(c);
                if (c == '.' || c == '!' || c == '?' || c == '\u061F' || c == '\n') {
                    prev = "";
                }
                i++;
            }
        }
        return out.toString();
    }

    private static boolean isArabicLetterOrMark(char c) {
        return (c >= '\u0621' && c <= '\u064A') || (c >= '\u064B' && c <= '\u065F')
                || c == '\u0670' || c == '\u0671' || c == '\u06A9' || c == '\u06CC';
    }

    private static boolean hasHarakat(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '\u064B' && c <= '\u065F') || c == '\u0670') return true;
        }
        return false;
    }

    /** Arabic letters in it: read from right to left. */
    static boolean isArabic(CharSequence s) {
        for (int i = 0; s != null && i < s.length(); i++) {
            if (isArabicLetterOrMark(s.charAt(i))) return true;
        }
        return false;
    }

    /** Without vowel marks, as the dictionary and what the keyboard learns have it. */
    public static String stripHarakat(String s) {
        if (s == null || s.isEmpty()) return "";
        if (!hasHarakat(s)) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '\u064B' && c <= '\u065F') || c == '\u0670') continue;
            sb.append(c);
        }
        return sb.toString();
    }
}
