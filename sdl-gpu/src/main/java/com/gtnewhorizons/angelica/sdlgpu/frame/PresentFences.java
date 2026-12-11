package com.gtnewhorizons.angelica.sdlgpu.frame;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;

import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** Keeps old Metal's present fences alive until SDL can retire the corresponding swapchain slot. */
final class PresentFences {
    private final LongArrayFIFOQueue fences = new LongArrayFIFOQueue();
    private final BooleanSupplier flushCompletedCommands;
    private final LongConsumer releaseFence;

    PresentFences(BooleanSupplier flushCompletedCommands, LongConsumer releaseFence) {
        this.flushCompletedCommands = flushCompletedCommands;
        this.releaseFence = releaseFence;
    }

    boolean prepareAcquire(int framesInFlight) {
        // SDL must remove completed presents from its submit list before acquire releases the slot's fence.
        return fences.size() < framesInFlight || flushCompletedCommands.getAsBoolean();
    }

    void acquired(int framesInFlight) {
        if (fences.size() >= framesInFlight) releaseFence.accept(fences.dequeueLong());
    }

    void submitted(long fence) {
        fences.enqueue(fence);
    }

    void releaseAll() {
        while (!fences.isEmpty()) releaseFence.accept(fences.dequeueLong());
    }
}
