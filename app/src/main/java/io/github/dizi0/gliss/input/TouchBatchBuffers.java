package io.github.dizi0.gliss.input;

/**
 * Reusable primitive buffers for touch coordinate batches and per-pointer trace history.
 * Eliminates per-ACTION_MOVE allocations of ResizableFloatArray/ResizableIntArray.
 */
public final class TouchBatchBuffers {
    private static final int MAX_POOLED_BATCH = 32;

    private final float[][] xPool = new float[MAX_POOLED_BATCH + 1][];
    private final float[][] yPool = new float[MAX_POOLED_BATCH + 1][];
    private final int[][] timePool = new int[MAX_POOLED_BATCH + 1][];

    private float[] overflowX = new float[0];
    private float[] overflowY = new float[0];
    private int[] overflowTime = new int[0];

    public float[] borrowX(int size) {
        if (size <= MAX_POOLED_BATCH) {
            float[] arr = xPool[size];
            if (arr == null) {
                arr = new float[size];
                xPool[size] = arr;
            }
            return arr;
        }
        if (overflowX.length != size) {
            overflowX = new float[size];
        }
        return overflowX;
    }

    public float[] borrowY(int size) {
        if (size <= MAX_POOLED_BATCH) {
            float[] arr = yPool[size];
            if (arr == null) {
                arr = new float[size];
                yPool[size] = arr;
            }
            return arr;
        }
        if (overflowY.length != size) {
            overflowY = new float[size];
        }
        return overflowY;
    }

    public int[] borrowTimes(int size) {
        if (size <= MAX_POOLED_BATCH) {
            int[] arr = timePool[size];
            if (arr == null) {
                arr = new int[size];
                timePool[size] = arr;
            }
            return arr;
        }
        if (overflowTime.length != size) {
            overflowTime = new int[size];
        }
        return overflowTime;
    }

    /**
     * Growable primitive trace history for a single pointer, resettable without re-allocating.
     */
    public static final class PointerHistory {
        private float[] xs;
        private float[] ys;
        private int[] times;
        private int size;

        public PointerHistory(int initialCapacity) {
            int cap = Math.max(16, initialCapacity);
            this.xs = new float[cap];
            this.ys = new float[cap];
            this.times = new int[cap];
        }

        public void reset() {
            this.size = 0;
        }

        public void add(float x, float y, int timeMs) {
            ensureCapacity(size + 1);
            xs[size] = x;
            ys[size] = y;
            times[size] = timeMs;
            size++;
        }

        public int size() {
            return size;
        }

        public float lastX() {
            return size > 0 ? xs[size - 1] : 0f;
        }

        public float lastY() {
            return size > 0 ? ys[size - 1] : 0f;
        }

        public int lastTime() {
            return size > 0 ? times[size - 1] : 0;
        }

        private void ensureCapacity(int needed) {
            if (needed <= xs.length) {
                return;
            }
            int nextCap = Math.max(needed, xs.length * 2);
            float[] nextX = new float[nextCap];
            float[] nextY = new float[nextCap];
            int[] nextT = new int[nextCap];
            System.arraycopy(xs, 0, nextX, 0, size);
            System.arraycopy(ys, 0, nextY, 0, size);
            System.arraycopy(times, 0, nextT, 0, size);
            xs = nextX;
            ys = nextY;
            times = nextT;
        }
    }
}
