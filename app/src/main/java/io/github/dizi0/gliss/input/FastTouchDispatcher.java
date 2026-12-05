package io.github.dizi0.gliss.input;

import android.util.SparseArray;
import android.view.MotionEvent;
import io.github.dizi0.gliss.engine.SwipeEngine;

/**
 * Allocation-free touch-to-engine dispatcher replacing KeyboardTouchEventDispatcher's
 * hot path (onDown / onMove / onUp).
 */
public final class FastTouchDispatcher {

    /**
     * Abstraction over the engine touch methods so the dispatcher can be unit-tested
     * on the JVM without loading native libraries.
     */
    public interface EngineTouchSink {
        boolean touchStart(int pointerId, float[] xCoords, float[] yCoords, int[] times);
        boolean touchMove(int pointerId, float[] xCoords, float[] yCoords, int[] times);
        boolean touchEnd(int pointerId, float[] xCoords, float[] yCoords, int[] times);

        static EngineTouchSink from(SwipeEngine engine) {
            return new EngineTouchSink() {
                @Override
                public boolean touchStart(int pointerId, float[] xCoords, float[] yCoords, int[] times) {
                    return engine.onTouchStart(pointerId, xCoords, yCoords, times);
                }

                @Override
                public boolean touchMove(int pointerId, float[] xCoords, float[] yCoords, int[] times) {
                    return engine.onTouchMove(pointerId, xCoords, yCoords, times);
                }

                @Override
                public boolean touchEnd(int pointerId, float[] xCoords, float[] yCoords, int[] times) {
                    return engine.onTouchEnd(pointerId, xCoords, yCoords, times);
                }
            };
        }
    }

    private final EngineTouchSink sink;
    private final TouchBatchBuffers buffers = new TouchBatchBuffers();
    private final SparseArray<TouchBatchBuffers.PointerHistory> histories = new SparseArray<>(4);
    private long startTimeMs;
    private float shiftGestureOffset;

    public FastTouchDispatcher(EngineTouchSink sink, long startTimeMs) {
        this.sink = sink;
        this.startTimeMs = startTimeMs;
    }

    public void setShiftGestureOffset(float offset) {
        this.shiftGestureOffset = offset;
    }

    public void onDown(MotionEvent me) {
        int index = me.getActionIndex();
        int pointerId = me.getPointerId(index);
        TouchBatchBuffers.PointerHistory history = getOrCreateHistory(pointerId);
        history.reset();

        float x = me.getX(index);
        float y = me.getY(index);
        int t = normalizeTime(me.getEventTime());
        history.add(x, y, t);

        float[] xs = buffers.borrowX(1);
        float[] ys = buffers.borrowY(1);
        int[] ts = buffers.borrowTimes(1);
        xs[0] = x;
        ys[0] = adjustY(y);
        ts[0] = t;
        sink.touchStart(pointerId, xs, ys, ts);
    }

    public void onMove(MotionEvent me) {
        int historySize = me.getHistorySize();
        int pointerCount = me.getPointerCount();
        int batchSize = historySize + 1;

        for (int p = 0; p < pointerCount; p++) {
            int pointerId = me.getPointerId(p);
            TouchBatchBuffers.PointerHistory history = getOrCreateHistory(pointerId);
            float[] xs = buffers.borrowX(batchSize);
            float[] ys = buffers.borrowY(batchSize);
            int[] ts = buffers.borrowTimes(batchSize);

            for (int h = 0; h < historySize; h++) {
                float hx = me.getHistoricalX(p, h);
                float hy = me.getHistoricalY(p, h);
                int ht = normalizeTime(me.getHistoricalEventTime(h));
                xs[h] = hx;
                ys[h] = adjustY(hy);
                ts[h] = ht;
                history.add(hx, hy, ht);
            }

            float cx = me.getX(p);
            float cy = me.getY(p);
            int ct = normalizeTime(me.getEventTime());
            xs[historySize] = cx;
            ys[historySize] = adjustY(cy);
            ts[historySize] = ct;
            history.add(cx, cy, ct);

            sink.touchMove(pointerId, xs, ys, ts);
        }
    }

    public boolean onUp(MotionEvent me) {
        int index = me.getActionIndex();
        int pointerId = me.getPointerId(index);
        TouchBatchBuffers.PointerHistory history = getOrCreateHistory(pointerId);

        float x = me.getX(index);
        float y = me.getY(index);
        int t = normalizeTime(me.getEventTime());
        history.add(x, y, t);

        float[] xs = buffers.borrowX(1);
        float[] ys = buffers.borrowY(1);
        int[] ts = buffers.borrowTimes(1);
        xs[0] = x;
        ys[0] = adjustY(y);
        ts[0] = t;
        return sink.touchEnd(pointerId, xs, ys, ts);
    }

    /**
     * Pure-coordinate variant usable in JVM tests or non-MotionEvent pipelines.
     */
    public void dispatchPointBatch(int pointerId, float[] xCoords, float[] yCoords, int[] times, int count) {
        TouchBatchBuffers.PointerHistory history = getOrCreateHistory(pointerId);
        float[] xs = buffers.borrowX(count);
        float[] ys = buffers.borrowY(count);
        int[] ts = buffers.borrowTimes(count);
        for (int i = 0; i < count; i++) {
            xs[i] = xCoords[i];
            ys[i] = adjustY(yCoords[i]);
            ts[i] = times[i];
            history.add(xCoords[i], yCoords[i], times[i]);
        }
        sink.touchMove(pointerId, xs, ys, ts);
    }

    public TouchBatchBuffers.PointerHistory getHistory(int pointerId) {
        return histories.get(pointerId);
    }

    private TouchBatchBuffers.PointerHistory getOrCreateHistory(int pointerId) {
        TouchBatchBuffers.PointerHistory h = histories.get(pointerId);
        if (h == null) {
            h = new TouchBatchBuffers.PointerHistory(64);
            histories.put(pointerId, h);
        }
        return h;
    }

    private float adjustY(float y) {
        return shiftGestureOffset != 0f ? y - shiftGestureOffset : y;
    }

    private int normalizeTime(long eventTimeMs) {
        long delta = eventTimeMs - startTimeMs;
        return delta < 0 ? 0 : (int) delta;
    }
}
