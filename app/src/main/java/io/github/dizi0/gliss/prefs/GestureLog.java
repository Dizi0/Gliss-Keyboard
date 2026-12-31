package io.github.dizi0.gliss.prefs;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Opt-in journal of real swipes, to tune the decoder on the user's own gestures
 * (tools/native_harness/replay.cpp). Stays in the app's private files until the user exports it.
 *
 * One line per swipe, tab-separated (format "v1"):
 *   v1 ts lang outcome final auto ctx candidates kw kx ky xs ys src
 * outcome: kept (the swiped word stayed), picked (another suggestion was chosen: final),
 * retry (erased right away, then the user swiped or typed final instead), erased (erased, intent
 * unknown: final empty). candidates are '|'-separated; kx/ky are the 26 key centres a..z (empty
 * when absent), xs/ys the gesture as decoded; numbers are comma-separated pixels. src: "ime" (the
 * keyboard in another app) or "preview" (the test area of the settings app).
 */
public final class GestureLog {

    public static final String HEADER =
            "#v1\tts\tlang\toutcome\tfinal\tauto\tctx\tcandidates\tkw\tkx\tky\txs\tys\tsrc\n";
    private static final String FILE = "gesture_log.tsv";
    private static final long MAX_BYTES = 6L * 1024 * 1024;

    private static GestureLog instance;

    private final File file;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GlissGestureLog");
        t.setDaemon(true);
        return t;
    });
    private volatile int count = -1;

    public static synchronized GestureLog get(Context context) {
        if (instance == null) {
            instance = new GestureLog(new File(context.getApplicationContext().getFilesDir(), FILE));
        }
        return instance;
    }

    private GestureLog(File file) {
        this.file = file;
        io.execute(this::countLines);
    }

    /** One swipe and what the user did with it. */
    public static final class Record {
        public long ts;
        public String lang = "";
        public String outcome = "kept";
        public String finalWord = "";
        public String autoWord = "";
        public String context = "";
        public String[] candidates = new String[0];
        public float[] layout;  // x[n], y[n], key width (n = 26, or 58 with Arabic keys)
        public float[] xs;
        public float[] ys;
        public String source = "ime";
        public float millimetres;  // for the statistics only, not written

        String toLine() {
            StringBuilder sb = new StringBuilder(64 + xs.length * 14);
            sb.append("v1\t").append(ts).append('\t').append(clean(lang)).append('\t').append(outcome)
                    .append('\t').append(clean(finalWord)).append('\t').append(clean(autoWord))
                    .append('\t').append(clean(context)).append('\t');
            for (int i = 0; i < candidates.length; i++) {
                if (i > 0) sb.append('|');
                sb.append(clean(candidates[i]).replace('|', ' '));
            }
            final int n = (layout.length - 1) / 2;
            sb.append('\t').append(num(layout[2 * n])).append('\t');
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(',');
                if (!Float.isNaN(layout[i])) sb.append(num(layout[i]));
            }
            sb.append('\t');
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(',');
                if (!Float.isNaN(layout[n + i])) sb.append(num(layout[n + i]));
            }
            sb.append('\t');
            join(sb, xs);
            sb.append('\t');
            join(sb, ys);
            sb.append('\t').append(clean(source));
            return sb.append('\n').toString();
        }

        private static void join(StringBuilder sb, float[] v) {
            for (int i = 0; i < v.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(num(v[i]));
            }
        }

        private static String num(float f) {
            return String.format(Locale.ROOT, "%.1f", f);
        }

        private static String clean(String s) {
            return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
        }
    }

    public void append(Record r) {
        if (r == null || r.xs == null || r.ys == null || r.layout == null || r.xs.length < 2) return;
        final String line = r.toLine();
        io.execute(() -> {
            try {
                boolean fresh = !file.exists() || file.length() == 0;
                if (!fresh && file.length() > MAX_BYTES) {
                    dropOldestHalf();
                    fresh = !file.exists() || file.length() == 0;
                }
                try (OutputStream out = new FileOutputStream(file, true)) {
                    if (fresh) out.write(HEADER.getBytes(StandardCharsets.UTF_8));
                    out.write(line.getBytes(StandardCharsets.UTF_8));
                }
                if (count >= 0) count++;
            } catch (IOException ignored) {
                // the journal is best effort
            }
        });
    }

    /** Number of gestures recorded (-1 while counting). */
    public int count() {
        return count;
    }

    public void clear() {
        io.execute(() -> {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            count = 0;
        });
    }

    /** Copies the journal to `out` (export), on the caller's thread once pending writes are done. */
    public void exportTo(OutputStream out) throws IOException {
        try {
            io.submit(() -> { }).get();  // flush pending appends
        } catch (Exception ignored) {
            // export what is there
        }
        if (!file.exists()) {
            out.write(HEADER.getBytes(StandardCharsets.UTF_8));
            return;
        }
        try (InputStream in = new java.io.FileInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private void countLines() {
        int n = 0;
        if (file.exists()) {
            try (InputStream in = new java.io.FileInputStream(file)) {
                byte[] buf = new byte[64 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) {
                    for (int i = 0; i < r; i++) if (buf[i] == '\n') n++;
                }
                n = Math.max(0, n - 1);  // header
            } catch (IOException ignored) {
                n = 0;
            }
        }
        count = n;
    }

    private void dropOldestHalf() throws IOException {
        byte[] all;
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long start = raf.length() / 2;
            raf.seek(start);
            raf.readLine();  // skip to the next full line
            long from = raf.getFilePointer();
            all = new byte[(int) (raf.length() - from)];
            raf.readFully(all);
        }
        try (OutputStream out = new FileOutputStream(file, false)) {
            out.write(HEADER.getBytes(StandardCharsets.UTF_8));
            out.write(all);
        }
        countLines();
    }
}
