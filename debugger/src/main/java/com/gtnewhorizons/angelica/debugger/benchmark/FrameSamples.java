package com.gtnewhorizons.angelica.debugger.benchmark;

import java.util.Arrays;

final class FrameSamples {
    private static final int INITIAL_CAPACITY = 512;

    private long[] frameTimesNanos = new long[INITIAL_CAPACITY];
    private int size;

    void add(long frameTimeNanos) {
        if (size == frameTimesNanos.length) {
            grow();
        }
        frameTimesNanos[size++] = frameTimeNanos;
    }

    long size() {
        return size;
    }

    long get(long frameIndex) {
        if (frameIndex < 0 || frameIndex >= size) {
            throw new IndexOutOfBoundsException("Frame sample index out of bounds: " + frameIndex);
        }
        return frameTimesNanos[(int) frameIndex];
    }

    private void grow() {
        if (frameTimesNanos.length > Integer.MAX_VALUE / 2) {
            throw new IllegalStateException("Frame sample storage reached the maximum array size");
        }
        frameTimesNanos = Arrays.copyOf(frameTimesNanos, frameTimesNanos.length * 2);
    }
}
