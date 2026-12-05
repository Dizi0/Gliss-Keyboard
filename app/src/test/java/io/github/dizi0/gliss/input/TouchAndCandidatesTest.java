package io.github.dizi0.gliss.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class TouchAndCandidatesTest {

    @Test
    public void touchBatchBuffersReuseSameArraysWithoutReallocation() {
        TouchBatchBuffers buffers = new TouchBatchBuffers();
        float[] x1 = buffers.borrowX(1);
        float[] y1 = buffers.borrowY(1);
        int[] t1 = buffers.borrowTimes(1);

        assertSame(x1, buffers.borrowX(1));
        assertSame(y1, buffers.borrowY(1));
        assertSame(t1, buffers.borrowTimes(1));

        float[] x4 = buffers.borrowX(4);
        assertSame(x4, buffers.borrowX(4));
        assertEquals(4, x4.length);
    }

    @Test
    public void pointerHistoryAccumulatesAndResetsCleanly() {
        TouchBatchBuffers.PointerHistory history = new TouchBatchBuffers.PointerHistory(16);
        for (int i = 0; i < 40; i++) {
            history.add(i * 10f, i * 5f, i * 16);
        }
        assertEquals(40, history.size());
        assertEquals(390f, history.lastX(), 0.001f);
        assertEquals(195f, history.lastY(), 0.001f);
        assertEquals(39 * 16, history.lastTime());

        history.reset();
        assertEquals(0, history.size());
        history.add(1f, 2f, 3);
        assertEquals(1, history.size());
    }

    /** Minimal engine stub: counts decode calls and records the decoding thread. */
    private static final class CountingEngine implements SwipeEngine {
        final AtomicInteger decodes = new AtomicInteger();
        final AtomicReference<Thread> decodeThread = new AtomicReference<>();

        @Override public void startSession() {}
        @Override public void finishSession() {}
        @Override public void updateKeyboardLayout(QwertyLayoutModel layoutModel) {}
        @Override public boolean onTouchStart(int p, float[] x, float[] y, int[] t) { return true; }
        @Override public boolean onTouchMove(int p, float[] x, float[] y, int[] t) { return true; }
        @Override public boolean onTouchEnd(int p, float[] x, float[] y, int[] t) { return true; }
        @Override public void onCandidateAccepted(int index, String word) {}
        @Override public void shutdown() {}

        @Override
        public List<CandidateItem> decodeCandidates(boolean isTrace) {
            decodeThread.set(Thread.currentThread());
            int n = decodes.incrementAndGet();
            List<CandidateItem> out = new ArrayList<>();
            out.add(new CandidateItem("call" + n, 1f));
            return out;
        }
    }

    @Test
    public void asyncCandidatesDispatcherRunsOffCallerThreadAndCoalescesBursts() throws Exception {
        CountingEngine engine = new CountingEngine();
        List<String> delivered = new ArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        AsyncCandidatesDispatcher dispatcher = new AsyncCandidatesDispatcher(30L, Runnable::run);
        try {
            AsyncCandidatesDispatcher.ItemsListener listener = (items, p) -> {
                synchronized (delivered) {
                    delivered.add(items.get(0).word);
                }
                latch.countDown();
            };
            // Tap predictions are debounced: a burst of three requests decodes once.
            dispatcher.buildItems(engine, false, listener);
            dispatcher.buildItems(engine, false, listener);
            dispatcher.buildItems(engine, false, listener);

            assertTrue(latch.await(2, TimeUnit.SECONDS));
            Thread.sleep(60L);
            assertNotEquals(Thread.currentThread(), engine.decodeThread.get());
            assertEquals(1, engine.decodes.get());
            assertEquals(1, delivered.size());
        } finally {
            dispatcher.shutdown();
        }
    }

    @Test
    public void asyncCandidatesDispatcherCancelsPendingBuild() throws Exception {
        CountingEngine engine = new CountingEngine();
        AsyncCandidatesDispatcher dispatcher = new AsyncCandidatesDispatcher(50L, Runnable::run);
        try {
            dispatcher.buildItems(engine, false, (items, p) -> {});
            assertTrue(dispatcher.hasPendingBuild());
            dispatcher.removePendingBuild();
            assertFalse(dispatcher.hasPendingBuild());
            Thread.sleep(90L);
            assertEquals(0, engine.decodes.get());
        } finally {
            dispatcher.shutdown();
        }
    }
}
