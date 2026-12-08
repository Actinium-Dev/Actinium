package com.gtnewhorizons.angelica.debugger.gpu;

import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Records every unresolved or rejected query so incomplete GPU evidence remains visible. */
public final class GpuTimingErrorsImpl implements GpuTimingSink {
    private static final Logger LOGGER = LogManager.getLogger("Actinium GPU timings");

    @Override
    public void accept(GpuTiming timing) {
        if (timing.outcome() == GpuTiming.Outcome.COMPLETED) return;
        LOGGER.warn("GPU timing outcome={} frame={} view={}/{} stage={} detail={} context={} thread={}",
            timing.outcome(), timing.frameId(), timing.viewKind(), timing.viewId(), timing.stage(),
            timing.detail(), timing.contextGeneration(), timing.threadId());
    }
}
