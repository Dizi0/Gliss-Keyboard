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

    private static boolean hasHarakat(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '\u064B' && c <= '\u065F') || c == '\u0670') return true;
        }
        return false;
    }

    private static String stripHarakat(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '\u064B' && c <= '\u065F') || c == '\u0670') continue;
            sb.append(c);
        }
        return sb.toString();
    }
}
