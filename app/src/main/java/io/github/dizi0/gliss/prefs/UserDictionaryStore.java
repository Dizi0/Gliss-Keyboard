package io.github.dizi0.gliss.prefs;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Persistent store for user-defined custom dictionary words (injected with high weight into swipe/tap decoding).
 */
public final class UserDictionaryStore {
    private static final String PREFS_NAME = "gliss_user_dict";
    private static final String KEY_WORDS = "custom_words";
    private static final String KEY_BLOCKED = "blocked_words";

    private final SharedPreferences prefs;

    public UserDictionaryStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public List<String> getWords() {
        Set<String> set = prefs.getStringSet(KEY_WORDS, Collections.emptySet());
        List<String> list = new ArrayList<>(set);
        Collections.sort(list, String.CASE_INSENSITIVE_ORDER);
        return list;
    }

    public boolean addWord(String rawWord) {
        if (rawWord == null) return false;
        String clean = rawWord.trim();
        if (clean.length() < 2 || clean.length() > 32) {
            return false;
        }
        Set<String> next = new LinkedHashSet<>(prefs.getStringSet(KEY_WORDS, Collections.emptySet()));
        boolean added = next.add(clean);
        if (added) {
            prefs.edit().putStringSet(KEY_WORDS, next).apply();
        }
        unblockWord(clean);
        return added;
    }

    public void removeWord(String word) {
        if (word == null) return;
        Set<String> next = new LinkedHashSet<>(prefs.getStringSet(KEY_WORDS, Collections.emptySet()));
        if (next.remove(word)) {
            prefs.edit().putStringSet(KEY_WORDS, next).apply();
        }
    }

    public List<String> getBlockedWords() {
        Set<String> set = prefs.getStringSet(KEY_BLOCKED, Collections.emptySet());
        return new ArrayList<>(set);
    }

    public void blockWord(String rawWord) {
        if (rawWord == null) return;
        String clean = rawWord.trim().toLowerCase(java.util.Locale.ROOT);
        if (clean.isEmpty()) return;
        Set<String> next = new LinkedHashSet<>(prefs.getStringSet(KEY_BLOCKED, Collections.emptySet()));
        if (next.add(clean)) {
            prefs.edit().putStringSet(KEY_BLOCKED, next).apply();
        }
    }

    public void unblockWord(String rawWord) {
        if (rawWord == null) return;
        String clean = rawWord.trim().toLowerCase(java.util.Locale.ROOT);
        Set<String> next = new LinkedHashSet<>(prefs.getStringSet(KEY_BLOCKED, Collections.emptySet()));
        if (next.remove(clean)) {
            prefs.edit().putStringSet(KEY_BLOCKED, next).apply();
        }
    }
}
