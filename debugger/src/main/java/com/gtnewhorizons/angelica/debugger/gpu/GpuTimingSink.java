package com.gtnewhorizons.angelica.debugger.gpu;

import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;

/** Receives every resolved interval, including loss evidence, for independent diagnostic consumers. */
public interface GpuTimingSink {
    /** Consumes an immutable result with its original frame and view identifiers. */
    void accept(GpuTiming timing);
}
