package com.gtnewhorizons.angelica.glsm.backend;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.MSG;
import org.lwjgl.system.windows.User32;

/** Win32 only. Peek on the window thread without removing or filtering any queued event. */
final class WindowEventQueue {
    // Ignore waits and slow swaps. A normal uncapped present can still take more than one millisecond.
    private static final long MAX_POLL_GAP_NANOS = 2_000_000L;
    private Thread owner;
    private long window;
    private int width;
    private int height;
    private long polledAt;

    void record(long window, int width, int height, long now) {
        this.owner = Thread.currentThread();
        this.window = window;
        this.width = width;
        this.height = height;
        this.polledAt = now;
    }

    void clear() {
        owner = null;
    }

    /** Consume a pre-swap poll once, even when the next poll must process the full queue. */
    boolean take(long now) {
        final Thread previous = owner;
        clear();
        return previous == Thread.currentThread() && withinGap(now);
    }

    boolean withinGap(long now) {
        final long elapsed = now - polledAt;
        return elapsed >= 0 && elapsed < MAX_POLL_GAP_NANOS;
    }

    boolean matches(long window, int width, int height) {
        return this.window == window && this.width == width && this.height == height;
    }

    static boolean empty() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return !User32.PeekMessage(MSG.malloc(stack), 0L, 0, 0, User32.PM_NOREMOVE);
        }
    }
}
