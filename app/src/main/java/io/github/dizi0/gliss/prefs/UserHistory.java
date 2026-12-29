package io.github.dizi0.gliss.prefs;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * What the user actually writes, learned on the phone only (never sent anywhere):
 * - words kept after a swipe or picked in the bar get a bonus, words the user corrected away
 *   from (picked another suggestion, or erased right after the swipe) get a malus;
 * - pairs "previous word -> word" the user writes get their own bonus.
 * The decoder adds these bonuses to the dictionary weights, so "je" typed a hundred times beats
 * "hé" or "herr" for the same sloppy gesture. Stored in files/user_history.tsv.
 */
public final class UserHistory {

    public interface Listener {
        /** prev == "" for a word bonus. bonus == 0 removes it. */
        void onUserBonus(String prev, String word, float bonus);

        void onUserHistoryCleared();
    }

    private static final String FILE = "user_history.tsv";
    private static final String SEP = "\u0001";
    private static final int MAX_WORDS = 6000;
    private static final int MAX_PAIRS = 12000;
    private static final int MAX_TRIGRAMS = 15000;

    private static UserHistory instance;

    private final File file;
    private final Map<String, int[]> words = new HashMap<>();      // word -> {kept, rejected}
    private final Map<String, Integer> pairs = new HashMap<>();     // prev SEP word -> kept
    private final Map<String, Integer> trigrams = new HashMap<>();  // prev2 SEP prev1 SEP word -> kept
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "GlissUserHistory");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pendingSave;
    private final CountDownLatch loaded = new CountDownLatch(1);

    public static synchronized UserHistory get(Context context) {
        if (instance == null) {
            instance = new UserHistory(new File(context.getApplicationContext().getFilesDir(), FILE));
        }
        return instance;
    }

    private UserHistory(File file) {
        this.file = file;
        io.execute(() -> {
            try {
                load();
            } finally {
                loaded.countDown();
            }
        });
    }

    /** Weights of {@link #accept}: a swipe nobody corrected says less than a deliberate choice. */
    public static final int KEPT_SWIPE = 1;
    public static final int TYPED = 2;
    public static final int PICKED = 4;

    /**
     * kept is in {@link #KEPT_SWIPE} units. 10 uncorrected swipes ~ +0.12, 10 picks ~ +0.30
     * (dictionary weights run 0..1); each rejection weighs more than a kept swipe.
     */
    public static float wordBonus(int kept, int rejected) {
        float b = 0.08f * log2(1 + kept / 2f) - 0.15f * log2(1 + rejected);
        return Math.max(-0.40f, Math.min(0.35f, b));
    }

    public static float pairBonus(int kept) {
        return Math.min(0.35f, 0.10f * log2(1 + kept / 2f));
    }

    public static float trigramBonus(int kept) {
        return Math.min(0.40f, 0.12f * log2(1 + kept / 2f));
    }

    private static float log2(float v) {
        return (float) (Math.log(v) / Math.log(2));
    }

    private static String norm(String w) {
        if (w == null) return "";
        return w.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
                .trim().replace('’', '\'').toLowerCase(Locale.ROOT);
    }

    public void addListener(Listener l) {
        listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Pushes every learned bonus to `l` (a freshly created engine). Waits for the file: off the UI thread. */
    public void replayTo(Listener l) {
        try {
            loaded.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        List<Object[]> all = new ArrayList<>();
        synchronized (this) {
            for (Map.Entry<String, int[]> e : words.entrySet()) {
                all.add(new Object[]{"", e.getKey(), wordBonus(e.getValue()[0], e.getValue()[1])});
            }
            for (Map.Entry<String, Integer> e : pairs.entrySet()) {
                String[] p = e.getKey().split(SEP, 2);
                all.add(new Object[]{p[0], p[1], pairBonus(e.getValue())});
            }
            for (Map.Entry<String, Integer> e : trigrams.entrySet()) {
                String[] p = e.getKey().split(SEP, 3);
                if (p.length == 3) {
                    all.add(new Object[]{p[0] + "\t" + p[1], p[2], trigramBonus(e.getValue())});
                }
            }
        }
        for (Object[] o : all) {
            l.onUserBonus((String) o[0], (String) o[1], (Float) o[2]);
        }
    }

    /** The user kept `word` after `prev` ("" when sentence start); weight: KEPT_SWIPE, TYPED or PICKED. */
    public void accept(String prev, String word, int weight) {
        accept("", prev, word, weight);
    }

    /** The user kept `word` after `(prev2, prev1)`; learns unigram, bigram (including `<s>`), and trigram. */
    public void accept(String prev2, String prev1, String word, int weight) {
        String w = norm(word);
        if (w.isEmpty() || !Character.isLetter(w.charAt(0))) return;
        String p1 = norm(prev1);
        String p2 = norm(prev2);
        String eff1 = p1.isEmpty() ? "<s>" : p1;
        float wb;
        float pb;
        float tb = 0f;
        synchronized (this) {
            int[] c = words.computeIfAbsent(w, k -> new int[2]);
            c[0] += weight;
            wb = wordBonus(c[0], c[1]);
            int pn = pairs.merge(eff1 + SEP + w, weight, Integer::sum);
            pb = pairBonus(pn);
            if (!p2.isEmpty() && !p1.isEmpty()) {
                int tn = trigrams.merge(p2 + SEP + p1 + SEP + w, weight, Integer::sum);
                tb = trigramBonus(tn);
            }
            trim();
        }
        notifyBonus("", w, wb);
        notifyBonus(eff1, w, pb);
        if (!p2.isEmpty() && !p1.isEmpty()) notifyBonus(p2 + "\t" + p1, w, tb);
        scheduleSave();
    }

    /** The user corrected `word` away (picked another suggestion, or erased it right away). */
    public void reject(String word) {
        String w = norm(word);
        if (w.isEmpty()) return;
        float wb;
        synchronized (this) {
            int[] c = words.computeIfAbsent(w, k -> new int[2]);
            c[1]++;
            wb = wordBonus(c[0], c[1]);
        }
        notifyBonus("", w, wb);
        scheduleSave();
    }

    /** Undoes one {@link #accept} (the word was then corrected). */
    public void unaccept(String prev, String word, int weight) {
        unaccept("", prev, word, weight);
    }

    /** Undoes one {@link #accept(String, String, String, int)}. */
    public void unaccept(String prev2, String prev1, String word, int weight) {
        String w = norm(word);
        String p1 = norm(prev1);
        String p2 = norm(prev2);
        String eff1 = p1.isEmpty() ? "<s>" : p1;
        float wb;
        float pb = 0f;
        float tb = 0f;
        boolean hadPair = false;
        boolean hadTri = false;
        synchronized (this) {
            int[] c = words.get(w);
            if (c == null) return;
            c[0] = Math.max(0, c[0] - weight);
            wb = wordBonus(c[0], c[1]);
            String k = eff1 + SEP + w;
            Integer n = pairs.get(k);
            if (n != null) {
                hadPair = true;
                int left = Math.max(0, n - weight);
                if (left == 0) pairs.remove(k); else pairs.put(k, left);
                pb = pairBonus(left);
            }
            if (!p2.isEmpty() && !p1.isEmpty()) {
                String tk = p2 + SEP + p1 + SEP + w;
                Integer tn = trigrams.get(tk);
                if (tn != null) {
                    hadTri = true;
                    int left = Math.max(0, tn - weight);
                    if (left == 0) trigrams.remove(tk); else trigrams.put(tk, left);
                    tb = trigramBonus(left);
                }
            }
        }
        notifyBonus("", w, wb);
        if (hadPair) notifyBonus(eff1, w, pb);
        if (hadTri) notifyBonus(p2 + "\t" + p1, w, tb);
        scheduleSave();
    }

    public void clear() {
        synchronized (this) {
            words.clear();
            pairs.clear();
            trigrams.clear();
        }
        for (Listener l : listeners) l.onUserHistoryCleared();
        io.execute(() -> {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        });
    }

    public synchronized int size() {
        return words.size();
    }

    private void notifyBonus(String prev, String word, float bonus) {
        for (Listener l : listeners) l.onUserBonus(prev, word, bonus);
    }

    private void trim() {
        if (words.size() > MAX_WORDS) {
            List<Map.Entry<String, int[]>> list = new ArrayList<>(words.entrySet());
            list.sort((a, b) -> Integer.compare(a.getValue()[0] + a.getValue()[1], b.getValue()[0] + b.getValue()[1]));
            for (int i = 0; i < list.size() - MAX_WORDS * 9 / 10; i++) words.remove(list.get(i).getKey());
        }
        if (pairs.size() > MAX_PAIRS) {
            List<Map.Entry<String, Integer>> list = new ArrayList<>(pairs.entrySet());
            list.sort(Map.Entry.comparingByValue());
            for (int i = 0; i < list.size() - MAX_PAIRS * 9 / 10; i++) pairs.remove(list.get(i).getKey());
        }
        if (trigrams.size() > MAX_TRIGRAMS) {
            List<Map.Entry<String, Integer>> list = new ArrayList<>(trigrams.entrySet());
            list.sort(Map.Entry.comparingByValue());
            for (int i = 0; i < list.size() - MAX_TRIGRAMS * 9 / 10; i++) trigrams.remove(list.get(i).getKey());
        }
    }

    private synchronized void scheduleSave() {
        if (pendingSave != null && !pendingSave.isDone()) return;
        pendingSave = io.schedule(this::save, 3, TimeUnit.SECONDS);
    }

    /** Writes any pending changes immediately (e.g. when the IME service is destroyed). */
    public void flush() {
        ScheduledFuture<?> pending;
        synchronized (this) {
            pending = pendingSave;
            pendingSave = null;
        }
        if (pending != null && !pending.isDone()) {
            pending.cancel(false);
            save();
        }
    }

    /** Discards any pending save and reloads learned history from disk (e.g. after profile import). */
    public synchronized void reload() {
        if (pendingSave != null) {
            pendingSave.cancel(false);
            pendingSave = null;
        }
        words.clear();
        pairs.clear();
        trigrams.clear();
        load();
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        synchronized (this) {
            for (Map.Entry<String, int[]> e : words.entrySet()) {
                sb.append("w\t").append(e.getKey()).append('\t').append(e.getValue()[0])
                        .append('\t').append(e.getValue()[1]).append('\n');
            }
            for (Map.Entry<String, Integer> e : pairs.entrySet()) {
                String[] p = e.getKey().split(SEP, 2);
                sb.append("p\t").append(p[0]).append('\t').append(p[1]).append('\t').append(e.getValue()).append('\n');
            }
            for (Map.Entry<String, Integer> e : trigrams.entrySet()) {
                String[] p = e.getKey().split(SEP, 3);
                if (p.length == 3) {
                    sb.append("t\t").append(p[0]).append('\t').append(p[1]).append('\t').append(p[2])
                            .append('\t').append(e.getValue()).append('\n');
                }
            }
        }
        File tmp = new File(file.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(sb.toString());
        } catch (Exception e) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(file);
    }

    private synchronized void load() {
        if (!file.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t");
                try {
                    if (f.length == 4 && f[0].equals("w")) {
                        words.merge(f[1], new int[]{Integer.parseInt(f[2]), Integer.parseInt(f[3])},
                                (a, b) -> new int[]{a[0] + b[0], a[1] + b[1]});
                    } else if (f.length == 4 && f[0].equals("p")) {
                        pairs.merge(f[1] + SEP + f[2], Integer.parseInt(f[3]), Integer::sum);
                    } else if (f.length == 5 && f[0].equals("t")) {
                        trigrams.merge(f[1] + SEP + f[2] + SEP + f[3], Integer.parseInt(f[4]), Integer::sum);
                    }
                } catch (NumberFormatException ignored) {
                    // skip a damaged line
                }
            }
        } catch (Exception ignored) {
            // start from scratch
        }
    }
}
