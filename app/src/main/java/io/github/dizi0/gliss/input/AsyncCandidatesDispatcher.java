package io.github.dizi0.gliss.input;

import android.os.Handler;
import android.os.Looper;
import io.github.dizi0.gliss.engine.SwipeEngine;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runs engine decoding off the main thread on one dedicated worker, keeps requests ordered and
 * drops stale ones (only the latest gesture/tap result is ever delivered).
 */
public final class AsyncCandidatesDispatcher {

    public interface ItemsListener {
        void onItemsResult(List<SwipeEngine.CandidateItem> items, Object parameter);
    }

    public interface PreviewListener {
        void onPreviewWord(String word);
    }

    public static AsyncCandidatesDispatcher forSwipeEngine() {
        return new AsyncCandidatesDispatcher(15L, new Handler(Looper.getMainLooper())::post);
    }

    private final ScheduledExecutorService worker;
    private final Executor deliveryExecutor;
    private final long tapDebounceMs;
    private final AtomicLong generation = new AtomicLong(0L);
    private ScheduledFuture<?> pendingTask;

    public AsyncCandidatesDispatcher(long tapDebounceMs, Executor deliveryExecutor) {
        this.tapDebounceMs = Math.max(0L, tapDebounceMs);
        this.deliveryExecutor = deliveryExecutor;
        this.worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "GlissCandidatesWorker");
            t.setDaemon(true);
            return t;
        });
    }

    /** Full candidate list: immediately for a swipe, debounced for tap-typing predictions. */
    public synchronized void buildItems(SwipeEngine engine, boolean isTrace, ItemsListener itemsListener) {
        final long reqGen = generation.incrementAndGet();
        if (pendingTask != null) {
            pendingTask.cancel(false);
        }
        Runnable job = () -> {
            if (generation.get() != reqGen) {
                return;
            }
            List<SwipeEngine.CandidateItem> result = engine.decodeCandidates(isTrace);
            if (generation.get() != reqGen) {
                return;
            }
            deliveryExecutor.execute(() -> {
                if (generation.get() == reqGen) {
                    itemsListener.onItemsResult(result, null);
                }
            });
        };
        pendingTask = worker.schedule(job, isTrace ? 0L : tapDebounceMs, TimeUnit.MILLISECONDS);
    }

    /** Next-word suggestions after the current context (nothing being typed). */
    public synchronized void buildNextWords(SwipeEngine engine, int maxResults, ItemsListener itemsListener) {
        final long reqGen = generation.incrementAndGet();
        if (pendingTask != null) {
            pendingTask.cancel(false);
        }
        pendingTask = worker.schedule(() -> {
            if (generation.get() != reqGen) {
                return;
            }
            List<SwipeEngine.CandidateItem> result = engine.predictNext(maxResults);
            deliveryExecutor.execute(() -> {
                if (generation.get() == reqGen) {
                    itemsListener.onItemsResult(result, null);
                }
            });
        }, 0L, TimeUnit.MILLISECONDS);
    }

    /** Best guess while the finger is still moving; skipped if the previous one is still running. */
    public synchronized void buildLivePreview(SwipeEngine engine, PreviewListener previewListener) {
        if (pendingTask != null && !pendingTask.isDone()) {
            return;
        }
        final long reqGen = generation.get();
        Runnable job = () -> {
            if (generation.get() != reqGen) {
                return;
            }
            String preview = engine.decodeLivePreview();
            if (preview != null && !preview.isEmpty() && generation.get() == reqGen) {
                deliveryExecutor.execute(() -> {
                    if (generation.get() == reqGen) {
                        previewListener.onPreviewWord(preview);
                    }
                });
            }
        };
        pendingTask = worker.schedule(job, 0L, TimeUnit.MILLISECONDS);
    }

    public synchronized void removePendingBuild() {
        generation.incrementAndGet();
        if (pendingTask != null) {
            pendingTask.cancel(false);
            pendingTask = null;
        }
    }

    public synchronized boolean hasPendingBuild() {
        return pendingTask != null && !pendingTask.isDone() && !pendingTask.isCancelled();
    }

    public void shutdown() {
        removePendingBuild();
        worker.shutdownNow();
    }
}
