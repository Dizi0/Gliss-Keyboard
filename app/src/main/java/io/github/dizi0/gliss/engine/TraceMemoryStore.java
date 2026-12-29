package io.github.dizi0.gliss.engine;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the decoder's memory of the user's traces (DtwDecoder::learnTrace) in
 * files/trace_memory.tsv, finger offset included. The first time, it is rebuilt from the gesture journal if there is one.
 */
final class TraceMemoryStore {

    private static final String FILE = "trace_memory.tsv";
    private static final String JOURNAL = "gesture_log.tsv";
    private static final long SAVE_DELAY_MS = 4000;

    private final File file;
    private final File journal;
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "trace-memory");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pendingSave;

    TraceMemoryStore(Context context) {
        File dir = context.getApplicationContext().getFilesDir();
        file = new File(dir, FILE);
        journal = new File(dir, JOURNAL);
    }

    /** Loads the saved memory into the bridge (caller holds {@code lock}, the native lock). */
    void load(NativeDtwBridge bridge, Object lock) {
        cancelSave();  // of what is being replaced
        if (file.exists()) {
            try {
                bridge.importTraceMemory(Files.readAllBytes(file.toPath()));
            } catch (IOException ignored) {
                // start empty
            }
            return;
        }
        if (journal.exists() && bootstrapFromJournal(bridge)) {
            scheduleSave(bridge, lock);
        }
    }

    private synchronized void cancelSave() {
        if (pendingSave != null) pendingSave.cancel(false);
        pendingSave = null;
    }

    /** Replays the resolved gestures of the journal, oldest first. */
    private boolean bootstrapFromJournal(NativeDtwBridge bridge) {
        boolean any = false;
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(new FileInputStream(journal), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (!line.startsWith("v1\t")) continue;
                String[] f = line.split("\t", -1);
                if (f.length < 13) continue;
                String outcome = f[3], word = f[4], auto = f[5];
                if (word.isEmpty() || !(outcome.equals("kept") || outcome.equals("picked") || outcome.equals("retry"))) {
                    continue;
                }
                String[] kx = f[9].split(",", -1), ky = f[10].split(",", -1);
                int n = kx.length;
                if (n != ky.length || (n != KeyAlphabet.LATIN && n != KeyAlphabet.SIZE)) continue;
                float[] layout = new float[2 * n + 1];
                for (int i = 0; i < n; i++) {
                    layout[i] = kx[i].isEmpty() ? Float.NaN : Float.parseFloat(kx[i]);
                    layout[n + i] = ky[i].isEmpty() ? Float.NaN : Float.parseFloat(ky[i]);
                }
                layout[2 * n] = Float.parseFloat(f[8]);
                float[] xs = floats(f[11]), ys = floats(f[12]);
                if (xs.length < 2 || xs.length != ys.length) continue;
                bridge.learnTrace(layout, xs, ys, word, !word.equalsIgnoreCase(auto));
                any = true;
            }
        } catch (IOException | RuntimeException ignored) {
            // whatever was read is kept
        }
        return any;
    }

    private static float[] floats(String s) {
        String[] p = s.split(",");
        float[] out = new float[p.length];
        for (int i = 0; i < p.length; i++) out[i] = Float.parseFloat(p[i]);
        return out;
    }

    /** Saves a few seconds after the last change (gestures come in bursts); {@code lock}: the native lock. */
    synchronized void scheduleSave(NativeDtwBridge bridge, Object lock) {
        if (pendingSave != null) pendingSave.cancel(false);
        pendingSave = io.schedule(() -> {
            byte[] data;
            synchronized (lock) {
                data = bridge.exportTraceMemory();
            }
            write(data);
        }, SAVE_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    synchronized void flush(NativeDtwBridge bridge, Object lock) {
        if (pendingSave != null && !pendingSave.isDone()) {
            pendingSave.cancel(false);
            pendingSave = null;
            byte[] data;
            synchronized (lock) {
                data = bridge.exportTraceMemory();
            }
            write(data);
        }
    }

    void clear(NativeDtwBridge bridge) {
        cancelSave();
        bridge.importTraceMemory(new byte[0]);
        io.execute(() -> write(new byte[0]));
    }

    private void write(byte[] data) {
        File tmp = new File(file.getPath() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        } catch (IOException e) {
            return;
        }
        if (!tmp.renameTo(file)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
