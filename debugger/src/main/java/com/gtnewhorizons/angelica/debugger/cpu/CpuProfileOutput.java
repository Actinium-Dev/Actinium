package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;

/** Receives timing evidence and cumulative snapshots for diagnostic outputs. */
public interface CpuProfileOutput {
    /** Selects local timing evidence for new intervals. */
    boolean capturesTimings();
    /** Receives each sampled interval on its issuing thread. Implementations must support concurrent calls. */
    void timing(CpuTiming timing);
    /** Receives every tracked task transition, including late results after disabling collection. */
    void task(TaskEvent event);
    /** Receives a periodic immutable snapshot on the polling thread. */
    void snapshot(ProfileSnapshot snapshot);
}
