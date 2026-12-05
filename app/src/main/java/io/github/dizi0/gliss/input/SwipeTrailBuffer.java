package io.github.dizi0.gliss.input;

/**
 * Fixed-capacity primitive ring buffer for swipe trail points.
 * Replaces KeyboardViewEx's per-frame Point/List/Rect allocations with O(1) incremental appends
 * and in-place dirty-region tracking.
 */
public final class SwipeTrailBuffer {
    private final float[] xs;
    private final float[] ys;
    private final int capacity;
    private int head;
    private int count;

    private float dirtyLeft;
    private float dirtyTop;
    private float dirtyRight;
    private float dirtyBottom;
    private boolean hasDirty;

    public SwipeTrailBuffer(int maxPoints) {
        if (maxPoints < 2) {
            throw new IllegalArgumentException("maxPoints must be >= 2");
        }
        this.capacity = maxPoints;
        this.xs = new float[maxPoints];
        this.ys = new float[maxPoints];
    }

    public void reset() {
        head = 0;
        count = 0;
        hasDirty = false;
    }

    public int size() {
        return count;
    }

    public int capacity() {
        return capacity;
    }

    /**
     * Appends a point in O(1) with zero allocations and expands the in-place dirty bounds.
     */
    public void addPoint(float x, float y, float strokePadding) {
        float prevX = count > 0 ? getX(count - 1) : x;
        float prevY = count > 0 ? getY(count - 1) : y;

        // If the ring is full, include the evicted tail segment in dirty bounds so it erases cleanly.
        if (count == capacity) {
            float dropX = getX(0);
            float dropY = getY(0);
            float nextX = getX(1);
            float nextY = getY(1);
            expandDirty(
                    Math.min(dropX, nextX) - strokePadding,
                    Math.min(dropY, nextY) - strokePadding,
                    Math.max(dropX, nextX) + strokePadding,
                    Math.max(dropY, nextY) + strokePadding);
            head = (head + 1) % capacity;
            count--;
        }

        int writeIdx = (head + count) % capacity;
        xs[writeIdx] = x;
        ys[writeIdx] = y;
        count++;

        expandDirty(
                Math.min(prevX, x) - strokePadding,
                Math.min(prevY, y) - strokePadding,
                Math.max(prevX, x) + strokePadding,
                Math.max(prevY, y) + strokePadding);
    }

    public float getX(int index) {
        return xs[(head + index) % capacity];
    }

    public float getY(int index) {
        return ys[(head + index) % capacity];
    }

    public boolean hasDirtyBounds() {
        return hasDirty;
    }

    public float dirtyLeft() { return dirtyLeft; }
    public float dirtyTop() { return dirtyTop; }
    public float dirtyRight() { return dirtyRight; }
    public float dirtyBottom() { return dirtyBottom; }

    public void clearDirty() {
        hasDirty = false;
    }

    private void expandDirty(float l, float t, float r, float b) {
        if (!hasDirty) {
            dirtyLeft = l;
            dirtyTop = t;
            dirtyRight = r;
            dirtyBottom = b;
            hasDirty = true;
        } else {
            if (l < dirtyLeft) dirtyLeft = l;
            if (t < dirtyTop) dirtyTop = t;
            if (r > dirtyRight) dirtyRight = r;
            if (b > dirtyBottom) dirtyBottom = b;
        }
    }
}
