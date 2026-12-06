package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;

/** Receives timing evidence and cumulative snapshots for diagnostic outputs. */
public interface CpuProfileOutput {
    /** Receives each sampled interval on its issuing thread. Implementations must support concurrent calls. */
    void timing(CpuTiming timing);
    /** Receives a periodic immutable snapshot on the polling thread. */
    void snapshot(ProfileSnapshot snapshot);
}
