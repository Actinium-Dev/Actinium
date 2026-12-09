package com.gtnewhorizons.angelica.debugger.gpu;

import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import java.util.function.LongSupplier;

/** Publishes the collector's existing timestamp pairs to an external GPU timeline. */
public interface GpuTimeline {
    /** Returns a zone when selected, using the supplied clock only to initialize a new context. */
    Zone begin(long generation, GpuStage stage, LongSupplier timestamp);
    /** Removes host bookkeeping after the graphics context has been destroyed. */
    void retire(long generation);

    /** Holds external query identities until both original timestamp queries complete. */
    interface Zone {
        /** Emits the command submission boundary on its issuing thread. */
        void end();
        /** Publishes completed timestamps and releases the external query identities. */
        void complete(long start, long end);
        /** Records cancellation; unfinished query identities remain reserved until context retirement. */
        void cancel();
    }
}
