package io.github.dizi0.gliss.engine;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;
import io.github.dizi0.gliss.prefs.UserHistory;
import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * The native decoder and what it learned: one per process, shared by the keyboard and the preview
 * of the settings (a loaded dictionary weighs tens of megabytes).
 *
 * The UI thread asks it short questions at each key; it must never wait for a decode or a load:
 * - {@link #work} is held by decodes and by every change: one at a time;
 * - {@link #state} is held for writing during the changes only, so {@link #query} runs alongside a
 *   decode. A change takes work first, then state: it then waits for short queries only, and
 *   holds the UI up only for its own (short) duration;
 * - what is learned goes through {@link #updates}, in order, off the calling thread;
 * - a dictionary is prepared in a decoder of its own, then swapped in.
 */
final class SharedDecoder implements UserHistory.Listener {

    interface Job<T> {
        T run(NativeDtwBridge bridge);
    }

    private static final String CACHE_PREFIX = "dictionary_";
    private static final int CACHED_DICTIONARIES = 2;

    private static SharedDecoder instance;

    private final Object work = new Object();
    private final ReentrantReadWriteLock state = new ReentrantReadWriteLock();
    private final Object loadLock = new Object();
    private final ExecutorService updates = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GlissLearning");
        t.setDaemon(true);
        return t;
    });
    private final NativeDtwBridge bridge = new NativeDtwBridge();
    private final Context app;
    private final UserHistory history;
    private final TraceMemoryStore traceMemory;
    private int users;

    // Guarded by loadLock.
    private boolean learnedLoaded;
    private List<String> loadedWords;
    private volatile KeyboardPreferences.LanguageMode loadedLanguage;

    /** Quick; {@link #load} does the work. Each call is matched by a {@link #release}. */
    static synchronized SharedDecoder acquire(Context context) {
        if (instance == null) instance = new SharedDecoder(context.getApplicationContext());
        instance.users++;
        return instance;
    }

    /** What was learned was replaced on disk (profile import): the live decoder takes it over. */
    static void reloadLearned() {
        SharedDecoder d;
        synchronized (SharedDecoder.class) {
            d = instance;
        }
        if (d == null) return;
        synchronized (d.loadLock) {
            if (d.learnedLoaded) d.loadLearned();
        }
    }

    private SharedDecoder(Context app) {
        this.app = app;
        this.history = UserHistory.get(app);
        this.traceMemory = new TraceMemoryStore(app);
    }

    void release() {
        synchronized (SharedDecoder.class) {
            if (--users > 0) return;
            if (instance == this) instance = null;
            history.removeListener(this);
            updates.shutdown();
            try {
                //noinspection ResultOfMethodCallIgnored
                updates.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            traceMemory.flush(bridge, work);
            change(bridge::destroy);
        }
    }

    // ---- Access -------------------------------------------------------------------------------

    /** Slow work, off the UI thread; {@code layout}: the keys it is about (null: as they are). */
    <T> T decode(float[] layout, Job<T> job) {
        synchronized (work) {
            if (layout != null && layout != bridge.layoutSnapshot()) change(() -> bridge.applyLayout(layout));
            return job.run(bridge);
        }
    }

    /** A short question, also from the UI thread: does not wait for a decode. */
    <T> T query(Job<T> job) {
        state.readLock().lock();
        try {
            return job.run(bridge);
        } finally {
            state.readLock().unlock();
        }
    }

    private void change(Runnable job) {
        synchronized (work) {
            state.writeLock().lock();
            try {
                job.run();
            } finally {
                state.writeLock().unlock();
            }
        }
    }

    private void changeLater(Runnable job) {
        try {
            updates.execute(() -> change(job));
        } catch (RejectedExecutionException ignored) {
            // released meanwhile
        }
    }

    /** A question asked ahead, on the background thread. */
    void queryLater(Runnable job) {
        try {
            updates.execute(job);
        } catch (RejectedExecutionException ignored) {
            // released meanwhile
        }
    }

    void applyLayoutLater(float[] layout) {
        changeLater(() -> bridge.applyLayout(layout));
    }

    // ---- Dictionary ---------------------------------------------------------------------------

    KeyboardPreferences.LanguageMode loadedLanguage() {
        return loadedLanguage;
    }

    /**
     * Loads what the settings ask for: the dictionary of the current language, the personal words.
     * Only what changed is loaded (cheap to call on every prefs change). Off the UI thread.
     */
    void load() {
        synchronized (loadLock) {
            KeyboardPreferences.LanguageMode mode = new KeyboardPreferences(app).getLanguageMode();
            List<String> words = new UserDictionaryStore(app).getWords();
            if (mode != loadedLanguage) {
                NativeDtwBridge next = new NativeDtwBridge();
                if (prepare(next, mode)) {
                    next.setCustomWords(words);
                    change(() -> bridge.swapDictionary(next));
                    loadedLanguage = mode;
                    loadedWords = words;
                }
                next.destroy();
            } else if (!words.equals(loadedWords)) {
                change(() -> bridge.setCustomWords(words));
                loadedWords = words;
            }
            if (!learnedLoaded) {
                learnedLoaded = true;
                history.addListener(this);
                loadLearned();
            }
        }
    }

    /** From the file kept by a previous start, else from the texts of the APK (then kept). */
    private boolean prepare(NativeDtwBridge next, KeyboardPreferences.LanguageMode mode) {
        File dir = app.getCodeCacheDir();  // emptied by the system when the app is updated
        File file = new File(dir, CACHE_PREFIX + mode.name() + ".bin");
        long stamp = apkStamp();
        if (stamp != 0 && next.loadDictionary(file.getPath(), stamp)) {
            //noinspection ResultOfMethodCallIgnored
            file.setLastModified(System.currentTimeMillis());
            return true;
        }
        byte[] raw = AssetLexiconLoader.readLanguageBytes(app, mode);
        if (raw == null) return false;
        next.loadTsvUtf8(raw);
        if (stamp != 0 && next.saveDictionary(file.getPath(), stamp)) dropOldCaches(dir);
        return true;
    }

    private long apkStamp() {
        try {
            PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            return info.lastUpdateTime * 31 + info.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private static void dropOldCaches(File dir) {
        File[] files = dir.listFiles((d, name) -> name.startsWith(CACHE_PREFIX) && name.endsWith(".bin"));
        if (files == null) return;
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = CACHED_DICTIONARIES; i < files.length; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    // ---- Learning -----------------------------------------------------------------------------

    private void loadLearned() {
        change(bridge::clearUserBonuses);
        history.replayTo(new UserHistory.Listener() {
            @Override
            public void onUserBonus(String prev, String word, float bonus) {
                change(() -> bridge.setUserBonus(prev, word, bonus));
            }

            @Override
            public void onUserHistoryCleared() {
            }
        });
        change(() -> {
            applyBlockedWords();
            traceMemory.load(bridge, work);
        });
    }

    private void applyBlockedWords() {
        for (String w : new UserDictionaryStore(app).getBlockedWords()) {
            bridge.setUserBonus("", w, -100f);
        }
    }

    @Override
    public void onUserBonus(String prev, String word, float bonus) {
        changeLater(() -> bridge.setUserBonus(prev, word, bonus));
    }

    @Override
    public void onUserHistoryCleared() {
        changeLater(() -> {
            bridge.clearUserBonuses();
            applyBlockedWords();  // a choice of the user, not something learned
            traceMemory.clear(bridge);
        });
    }

    void learnTrace(float[] layout, float[] xs, float[] ys, String word, boolean corrected) {
        changeLater(() -> {
            bridge.learnTrace(layout, xs, ys, word, corrected);
            traceMemory.scheduleSave(bridge, work);
        });
    }
}
