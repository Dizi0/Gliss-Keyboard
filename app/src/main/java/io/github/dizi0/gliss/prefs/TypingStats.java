package io.github.dizi0.gliss.prefs;

import android.content.SharedPreferences;
import java.util.Calendar;

/**
 * A few numbers about the user's swipes, for fun: how many words, how far the finger went, the
 * longest word. Kept with the settings, on the phone only, so they are in the profile backup too.
 */
public final class TypingStats {

    private static final String WORDS = "stats_words";
    private static final String DISTANCE = "stats_distance";  // tenths of a millimetre
    private static final String MONTH = "stats_month";        // 202612
    private static final String MONTH_WORDS = "stats_month_words";
    private static final String MONTH_DISTANCE = "stats_month_distance";
    private static final String LONGEST = "stats_longest";

    public final long words;
    public final double metres;
    public final long monthWords;
    public final double monthMetres;
    public final String longest;

    private TypingStats(SharedPreferences p, int month) {
        boolean current = p.getInt(MONTH, 0) == month;
        words = p.getLong(WORDS, 0);
        metres = p.getLong(DISTANCE, 0) / 10000.0;
        monthWords = current ? p.getLong(MONTH_WORDS, 0) : 0;
        monthMetres = current ? p.getLong(MONTH_DISTANCE, 0) / 10000.0 : 0;
        longest = p.getString(LONGEST, "");
    }

    public static TypingStats read(KeyboardPreferences prefs) {
        return new TypingStats(prefs.raw(), thisMonth());
    }

    /** A word was swiped, the finger covering {@code mm} millimetres. */
    public static void add(KeyboardPreferences prefs, String word, float mm) {
        add(prefs, word, mm, thisMonth());
    }

    static void add(KeyboardPreferences prefs, String word, float mm, int month) {
        SharedPreferences p = prefs.raw();
        boolean current = p.getInt(MONTH, 0) == month;
        long d = Math.max(0, Math.round(mm * 10.0));
        SharedPreferences.Editor ed = p.edit()
                .putLong(WORDS, p.getLong(WORDS, 0) + 1)
                .putLong(DISTANCE, p.getLong(DISTANCE, 0) + d)
                .putInt(MONTH, month)
                .putLong(MONTH_WORDS, (current ? p.getLong(MONTH_WORDS, 0) : 0) + 1)
                .putLong(MONTH_DISTANCE, (current ? p.getLong(MONTH_DISTANCE, 0) : 0) + d);
        if (word.length() > p.getString(LONGEST, "").length()) ed.putString(LONGEST, word);
        ed.apply();
    }

    public static void clear(KeyboardPreferences prefs) {
        prefs.raw().edit().remove(WORDS).remove(DISTANCE).remove(MONTH).remove(MONTH_WORDS)
                .remove(MONTH_DISTANCE).remove(LONGEST).apply();
    }

    private static int thisMonth() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) * 100 + c.get(Calendar.MONTH) + 1;
    }
}
