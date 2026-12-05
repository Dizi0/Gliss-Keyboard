package io.github.dizi0.gliss.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SwipeTrailTest {

    @Test
    public void ringBufferWrapsAndKeepsLatestPointsInOrder() {
        SwipeTrailBuffer buffer = new SwipeTrailBuffer(4);
        for (int i = 0; i < 6; i++) {
            buffer.addPoint(i * 10f, i * 20f, 8f);
        }
        assertEquals(4, buffer.size());
        assertEquals(20f, buffer.getX(0), 0.001f);
        assertEquals(40f, buffer.getY(0), 0.001f);
        assertEquals(50f, buffer.getX(3), 0.001f);
        assertEquals(100f, buffer.getY(3), 0.001f);
    }

    @Test
    public void dirtyBoundsIncludeNewAndEvictedSegmentsAndClearCleanly() {
        SwipeTrailBuffer buffer = new SwipeTrailBuffer(3);
        buffer.addPoint(10f, 10f, 5f);
        buffer.addPoint(50f, 60f, 5f);
        assertTrue(buffer.hasDirtyBounds());
        assertEquals(5f, buffer.dirtyLeft(), 0.001f);
        assertEquals(5f, buffer.dirtyTop(), 0.001f);
        assertEquals(55f, buffer.dirtyRight(), 0.001f);
        assertEquals(65f, buffer.dirtyBottom(), 0.001f);

        buffer.clearDirty();
        assertFalse(buffer.hasDirtyBounds());

        // Fill to capacity (3), clear dirty, then add 4th point to trigger tail eviction (10,10)-(50,60).
        buffer.addPoint(70f, 80f, 5f);
        buffer.clearDirty();
        buffer.addPoint(90f, 100f, 5f);

        assertTrue(buffer.hasDirtyBounds());
        assertEquals(5f, buffer.dirtyLeft(), 0.001f);
        assertEquals(95f, buffer.dirtyRight(), 0.001f);

        buffer.reset();
        assertEquals(0, buffer.size());
        assertFalse(buffer.hasDirtyBounds());
    }
}
