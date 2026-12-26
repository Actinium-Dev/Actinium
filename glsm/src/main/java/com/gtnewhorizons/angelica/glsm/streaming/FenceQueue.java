package com.gtnewhorizons.angelica.glsm.streaming;

import org.lwjgl.opengl.GL32;

import java.util.NoSuchElementException;

final class FenceQueue {
    private long[] ids = new long[8];
    private int[] bytes = new int[8];
    private int head;
    private int size;

    boolean enqueue(long id, int byteCount) {
        if (id == 0L) return false;
        if (size == ids.length) grow();
        final int tail = (head + size) & (ids.length - 1);
        ids[tail] = id;
        bytes[tail] = byteCount;
        size++;
        return true;
    }

    boolean isEmpty() { return size == 0; }

    int size() { return size; }

    long firstId() {
        if (size == 0) throw new NoSuchElementException();
        return ids[head];
    }

    int firstBytes() {
        if (size == 0) throw new NoSuchElementException();
        return bytes[head];
    }

    boolean dequeueIfSignaled(int status) {
        if (status != GL32.GL_ALREADY_SIGNALED && status != GL32.GL_CONDITION_SATISFIED) return false;
        dequeue();
        return true;
    }

    void dequeue() {
        if (size == 0) throw new NoSuchElementException();
        head = (head + 1) & (ids.length - 1);
        size--;
    }

    private void grow() {
        final int len = ids.length;
        final long[] newIds = new long[len * 2];
        final int[] newBytes = new int[len * 2];
        for (int i = 0; i < size; i++) {
            final int src = (head + i) & (len - 1);
            newIds[i] = ids[src];
            newBytes[i] = bytes[src];
        }
        ids = newIds;
        bytes = newBytes;
        head = 0;
    }
}
