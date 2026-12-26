package com.gtnewhorizons.angelica.glsm.streaming;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL32;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FenceQueueTest {

    @Test
    void fifoOrderAcrossWrapAndGrowth() {
        final FenceQueue q = new FenceQueue();
        for (int i = 1; i <= 5; i++) q.enqueue(i, i * 10);
        for (int i = 1; i <= 3; i++) {
            assertEquals(i, q.firstId());
            assertEquals(i * 10, q.firstBytes());
            q.dequeue();
        }
        for (int i = 6; i <= 15; i++) q.enqueue(i, i * 10);

        for (int i = 4; i <= 15; i++) {
            assertFalse(q.isEmpty());
            assertEquals(i, q.firstId());
            assertEquals(i * 10, q.firstBytes());
            q.dequeue();
        }
        assertTrue(q.isEmpty());
    }

    @Test
    void failedCreationAndUnsignaledWaitsKeepOutstandingRangesInOrder() {
        final FenceQueue queue = new FenceQueue();
        assertTrue(queue.enqueue(11L, 48));
        assertFalse(queue.enqueue(0L, 80));
        assertTrue(queue.enqueue(12L, 80));
        for (int status : new int[]{GL32.GL_TIMEOUT_EXPIRED, GL32.GL_WAIT_FAILED}) {
            assertFalse(queue.dequeueIfSignaled(status));
            assertEquals(2, queue.size());
            assertEquals(11L, queue.firstId());
            assertEquals(48, queue.firstBytes());
        }
        assertTrue(queue.dequeueIfSignaled(GL32.GL_CONDITION_SATISFIED));
        assertEquals(12L, queue.firstId());
        assertEquals(80, queue.firstBytes());
        assertTrue(queue.dequeueIfSignaled(GL32.GL_ALREADY_SIGNALED));
        assertTrue(queue.isEmpty());
    }

    @Test
    void firstBytesTracksFirstId() {
        final FenceQueue q = new FenceQueue();
        q.enqueue(100L, 7);
        q.enqueue(200L, 9);
        assertEquals(100L, q.firstId());
        assertEquals(7, q.firstBytes());
        q.dequeue();
        assertEquals(200L, q.firstId());
        assertEquals(9, q.firstBytes());
    }

    @Test
    void sizeFollowsEnqueueAndDequeue() {
        final FenceQueue q = new FenceQueue();
        assertEquals(0, q.size());
        q.enqueue(1L, 4);
        q.enqueue(2L, 8);
        assertEquals(2, q.size());
        q.dequeue();
        assertEquals(1, q.size());
    }
}
