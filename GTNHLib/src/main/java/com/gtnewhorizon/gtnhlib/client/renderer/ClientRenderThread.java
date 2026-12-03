package com.gtnewhorizon.gtnhlib.client.renderer;

/** Identifies the client render owner without loading Minecraft or graphics classes. */
public final class ClientRenderThread {
    /** Publishes the owner selected by the client's display initialization. */
    private static volatile Thread owner;

    private ClientRenderThread() {}

    /** Returns the registered owner, or null before display initialization. */
    public static Thread get() {
        return owner;
    }

    /** Selects the render thread's direct state without consulting thread-local storage. */
    public static boolean isCurrent() {
        return Thread.currentThread() == owner;
    }

    /** Registers an explicit client lifecycle owner; null clears a completed lifecycle. */
    public static void bind(Thread thread) {
        owner = thread;
    }
}
